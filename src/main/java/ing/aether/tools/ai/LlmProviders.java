package ing.aether.tools.ai;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.Pattern;

import ing.aether.tools.JSON;

import ing.aether.Aether;

/**
 * Registry of OpenAI-compatible LLM providers (Ollama, lemonade, OpenAI, OpenRouter, ...).
 * Providers are stored in aether.json as an array of {Name, Url, ApiKey} maps; when the
 * property is absent, a single provider named "Ollama" is derived from the legacy
 * OllamaUrl/ApiKey settings so existing deployments keep working without any migration.
 *
 * Models are addressed by a qualified id "Provider::model". "::" because bare model names
 * legally contain both ":" (ollama tags) and "/" (hf.co paths). Unqualified names resolve
 * against the first provider, which keeps legacy per-project configs valid.
 */
public class LlmProviders
{
  public static final String SEPARATOR="::";
  public static final String KeyName="Name";
  public static final String KeyUrl="Url";
  public static final String KeyApiKey="ApiKey";

  private static final JSON json = new JSON();
  private static final long CACHE_TTL_MS=60000L;

  // Model-list cache: page loads must not pay N live HTTP fetches per request
  private static volatile List<String> cachedModels=null;
  private static volatile long cacheExpires=0;
  // What the provider itself says about a model (hemera: kind, endpoint, parameters), by qualified id
  private static volatile Map<String, Map<String, Object>> cachedInfo=new HashMap<>();

  // Everything an HTTP request build site needs, resolved from a qualified model id
  public static class Target
  {
    public final String provider;
    public final String url;
    public final String apiKey;
    public final String model;

    Target(String provider,String url,String apiKey,String model)
    {
      this.provider=provider;
      this.url=url;
      this.apiKey=apiKey;
      this.model=model;
    }
  }

  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> getProviders()
  {
    List<Map<String, Object>> result=new ArrayList<>();
    Object[] arr=Aether.getProperties(Aether.PropLlmProviders);
    if (arr!=null) for (Object o:arr)
    {
      if (o instanceof Map) result.add((Map<String, Object>)o);
    }
    if (!result.isEmpty()) return result;

    // Legacy derivation: a deployment configured before multi-provider support behaves as
    // one provider named "Ollama"; nothing is written back until the admin edits providers
    Object[] urlArr=Aether.getProperties(Aether.PropOllamaUrl);
    if (urlArr!=null && urlArr.length>0)
    {
      Map<String, Object> legacy=new HashMap<>();
      legacy.put(KeyName,"Ollama");
      legacy.put(KeyUrl,urlArr[0]);
      Object[] keyArr=Aether.getProperties(Aether.PropApiKey);
      legacy.put(KeyApiKey,(keyArr!=null && keyArr.length>0)?keyArr[0]:"");
      result.add(legacy);
    }
    return result;
  }

  public static void invalidateCache()
  {
    cachedModels=null;
    cacheExpires=0;
  }

  // Qualified id -> concrete endpoint. Returns null when no provider is configured or the
  // named provider no longer exists - callers must surface that instead of misrouting.
  // Whether the server of this model is there at all: after the computer was started again it may come up later. A model
  // that nobody offers is no reason to wait
  public static boolean answers(String qualifiedModel)
  {
    Target target=resolve(qualifiedModel);
    if (target==null) return true;
    try
    {
      java.net.HttpURLConnection connection=(java.net.HttpURLConnection) java.net.URI.create(target.url+"/v1/models").toURL().openConnection();
      connection.setConnectTimeout(5000);
      connection.setReadTimeout(10000);
      if (!target.apiKey.isEmpty()) connection.setRequestProperty("Authorization", "Bearer "+target.apiKey);
      try { return connection.getResponseCode()<500; } finally { connection.disconnect(); }
    }catch (Exception e)
    {
      return false;
    }
  }

  public static Target resolve(String qualifiedModel)
  {
    List<Map<String, Object>> providers=getProviders();
    if (providers.isEmpty()) return null;
    String providerName=null;
    String bare=qualifiedModel==null?"":qualifiedModel;
    int idx=bare.indexOf(SEPARATOR);
    if (idx>0)
    {
      providerName=bare.substring(0,idx);
      bare=bare.substring(idx+SEPARATOR.length());
    }
    if (providerName==null) return toTarget(providers.get(0),bare);
    for (Map<String, Object> p:providers)
      if (providerName.equals(str(p.get(KeyName)))) return toTarget(p,bare);
    return null;
  }

  // Bare legacy model ids gain their provider prefix so saved configs keep matching the
  // dropdown options, which are always qualified
  public static String qualify(String model)
  {
    if (model==null || model.isEmpty() || model.contains(SEPARATOR)) return model;
    List<Map<String, Object>> providers=getProviders();
    if (providers.isEmpty()) return model;
    return str(providers.get(0).get(KeyName))+SEPARATOR+model;
  }

  // The model used for internal background queries (chat titles, personality analysis)
  public static String internalModel()
  {
    Object[] arr=Aether.getProperties(Aether.PropInternalModel);
    if (arr!=null && arr.length>0 && arr[0]!=null && !arr[0].toString().isEmpty()) return arr[0].toString();
    return qualify("gemma4:e4b-it-bf16");
  }

  // hemera states each model's kind in /v1/models; for every other provider the list carries no
  // capability flag and the kind is read from the model name. Image, video and 3D models can only
  // produce their medium and embedding models can only embed: none may appear in a chat selector
  private static final Pattern IMAGE_MODEL=Pattern.compile("image|flux|sdxl|sd3|sd-?\\d|stable-?diffusion|hidream|kolors|dall-?e",Pattern.CASE_INSENSITIVE);
  private static final Pattern EMBEDDING_MODEL=Pattern.compile("embed",Pattern.CASE_INSENSITIVE);

  public static final String KindText="text";
  public static final String KindImage="image";
  public static final String KindEmbedding="embedding";
  public static final String KindVideo="video";
  public static final String Kind3d="3d";
  public static final String KindSpeech="speech";
  public static final String KindTranscription="transcription";

  // The provider's own description of a model, or null: {kind, endpoint, title, description, parameters}
  public static Map<String, Object> modelInfo(String qualifiedModel)
  {
    if (qualifiedModel==null) return null;
    if (cachedModels==null || System.currentTimeMillis()>cacheExpires) listModels((Object[])null);
    return cachedInfo.get(qualifiedModel);
  }

  // What the provider says about a chat model's thinking (hemera, in /v1/models): {on, efforts, range, default,
  // switch}. Null when it says nothing: a provider that describes none of its models, or a model that does not think
  @SuppressWarnings("unchecked")
  public static Map<String, Object> thinkingInfo(String qualifiedModel)
  {
    Map<String, Object> info=modelInfo(qualifiedModel);
    return info!=null && info.get("thinking") instanceof Map ? (Map<String, Object>)info.get("thinking") : null;
  }

  // Puts the thinking choice into a chat request, in the form the model's provider asks for. mode is what the
  // selector offers: one of the model's efforts, "on" or "off"; null leaves the model to its own default.
  //  - A provider that describes its models (hemera): only what the model reports is sent. An effort goes as
  //    reasoning_effort; on and off go as the effort "off"/"none" where the model has it, else as the
  //    enable_thinking switch; a choice the model does not offer is left out, so the model's default applies
  //    (hemera refuses a value it does not know). A model that reports no thinking gets no field at all.
  //  - Any other provider: as before, reasoning_effort with "off" sent as "none".
  public static void applyThinking(Map<String, Object> request,String qualifiedModel,String mode)
  {
    if (modelInfo(qualifiedModel)==null)
    {
      if (mode!=null) request.put("reasoning_effort", "off".equals(mode) ? "none" : mode);
      return;
    }
    Map<String, Object> thinking=thinkingInfo(qualifiedModel);
    if (thinking==null || mode==null) return;
    List<String> efforts=new ArrayList<>();
    if (thinking.get("efforts") instanceof Object[]) for (Object effort:(Object[])thinking.get("efforts")) if (effort instanceof String) efforts.add((String)effort);
    boolean hasSwitch=Boolean.TRUE.equals(thinking.get("switch"));
    boolean on=Boolean.TRUE.equals(thinking.get("on"));
    if ("off".equals(mode) || "none".equals(mode))
    {
      if (efforts.contains(mode)) request.put("reasoning_effort", mode);
      else if (efforts.contains("off")) request.put("reasoning_effort", "off");
      else if (efforts.contains("none")) request.put("reasoning_effort", "none");
      else if (hasSwitch) request.put("chat_template_kwargs", Map.of("enable_thinking", false));
      return;
    }
    if ("on".equals(mode))
    {
      if (hasSwitch) request.put("chat_template_kwargs", Map.of("enable_thinking", true));
      return;
    }
    if (!efforts.contains(mode)) return;
    request.put("reasoning_effort", mode);
    // A model that does not think unless asked needs the switch as well as the effort
    if (!on && hasSwitch) request.put("chat_template_kwargs", Map.of("enable_thinking", true));
  }

  public static String modelKind(String qualifiedModel)
  {
    if (qualifiedModel==null) return KindText;
    // Right after a restart nothing has listed the models yet, and a video model's name alone reads as text
    if (cachedModels==null) listModels((Object[])null);
    Map<String, Object> info=cachedInfo.get(qualifiedModel);
    // The server's own word wins, whatever the kind: speech, transcription, diarization and voice-changer
    // models fell through to the name rules below and showed up as chat models
    if (info!=null && info.get("kind") instanceof String && !((String)info.get("kind")).isEmpty()) return (String)info.get("kind");
    int idx=qualifiedModel.indexOf(SEPARATOR);
    String bare=idx>0?qualifiedModel.substring(idx+SEPARATOR.length()):qualifiedModel;
    if (EMBEDDING_MODEL.matcher(bare).find()) return KindEmbedding;
    if (IMAGE_MODEL.matcher(bare).find()) return KindImage;
    return KindText;
  }

  public static List<String> filterKind(List<String> models,String kind)
  {
    List<String> result=new ArrayList<>();
    for (String m:models) if (kind.equals(modelKind(m))) result.add(m);
    return result;
  }

  // Whether somebody may use this model: the page offers no others, but a message can name any
  public static boolean isAllowed(String model,boolean isAdmin)
  {
    Object[] filters=isAdmin?null:Aether.getProperties(Aether.PropModelFilters);
    if (model==null || model.isEmpty() || filters==null || filters.length==0) return true;
    return !passing(java.util.Collections.singletonList(model),filters).isEmpty();
  }

  // Admins see everything; allowed users see only models passing the configured filters
  public static List<String> listModels(boolean isAdmin)
  {
    return listModels(isAdmin?null:Aether.getProperties(Aether.PropModelFilters));
  }

  // All models of all providers as qualified ids, cached for CACHE_TTL_MS. filters=null
  // returns everything (admin); otherwise a model passes when any regex matches its bare
  // OR qualified name, so existing filters keep working and "^Ollama::" targets a provider.
  public static List<String> listModels(Object[] filters)
  {
    List<String> all=cachedModels;
    if (all==null || System.currentTimeMillis()>cacheExpires)
    {
      Map<String, Map<String, Object>> info=new HashMap<>();
      all=fetchAllModels(info);
      cachedInfo=info;
      cachedModels=all;
      cacheExpires=System.currentTimeMillis()+CACHE_TTL_MS;
    }
    if (filters==null || filters.length==0) return new ArrayList<>(all);
    return passing(all,filters);
  }

  private static List<String> passing(List<String> all,Object[] filters)
  {
    List<Pattern> patterns=new ArrayList<>();
    for (Object f:filters)
    {
      try { patterns.add(Pattern.compile(f.toString())); } catch (Exception e) {}
    }
    List<String> result=new ArrayList<>();
    for (String qualified:all)
    {
      int idx=qualified.indexOf(SEPARATOR);
      String bare=idx>0?qualified.substring(idx+SEPARATOR.length()):qualified;
      for (Pattern p:patterns)
      {
        if (p.matcher(bare).find() || p.matcher(qualified).find())
        {
          result.add(qualified);
          break;
        }
      }
    }
    return result;
  }

  @SuppressWarnings("unchecked")
  private static List<String> fetchAllModels(Map<String, Map<String, Object>> info)
  {
    List<String> result=new ArrayList<>();
    for (Map<String, Object> provider:getProviders())
    {
      String name=str(provider.get(KeyName));
      String baseUrl=str(provider.get(KeyUrl));
      if (name.isEmpty() || baseUrl.isEmpty()) continue;
      try
      {
        HttpURLConnection conn=(HttpURLConnection)new URI(baseUrl+"/v1/models").toURL().openConnection();
        conn.setConnectTimeout(2000);
        conn.setReadTimeout(5000);
        String apiKey=str(provider.get(KeyApiKey));
        if (!apiKey.isEmpty()) conn.setRequestProperty("Authorization","Bearer "+apiKey);
        try (InputStream is=conn.getInputStream())
        {
          Map<String, Object> resp=(Map<String, Object>)json.parse(new JSON.ReaderSource(new StringReader(new String(is.readAllBytes(),"UTF-8"))));
          Object[] data=resp.get("data") instanceof Object[]?(Object[])resp.get("data"):null;
          List<String> models=new ArrayList<>();
          if (data!=null) for (Object o:data)
          {
            Object id=((Map<String, Object>)o).get("id");
            if (id!=null) models.add(id.toString());
            Object hemera=((Map<String, Object>)o).get("hemera");
            if (id!=null && hemera instanceof Map) info.put(name+SEPARATOR+id, (Map<String, Object>)hemera);
          }
          Collections.sort(models);
          for (String m:models) result.add(name+SEPARATOR+m);
        }
      } catch (Exception e)
      {
        // A provider being down must not empty the whole dropdown; its models just drop out
        System.out.println("WARN: model listing failed for provider '"+name+"': "+e.getMessage());
      }
    }
    return result;
  }

  private static Target toTarget(Map<String, Object> provider,String bareModel)
  {
    return new Target(str(provider.get(KeyName)),str(provider.get(KeyUrl)),str(provider.get(KeyApiKey)),bareModel);
  }

  private static String str(Object o)
  {
    return o==null?"":o.toString();
  }
}
