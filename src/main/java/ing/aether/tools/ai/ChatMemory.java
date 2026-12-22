package ing.aether.tools.ai;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ing.aether.tools.JSON;

/**
 * Keeps a long chat within what its model can read. When the conversation gets too long, its older part is summed up by
 * the same model and the summary goes into the chat as an entry of its own (role "summary"): from there on the model is
 * sent the summary and what follows it. The user still sees everything; nothing is deleted.
 */
public class ChatMemory
{
  public static final String ROLE = "summary";
  // Used when the model's server does not say how much the model can read: about 40,000 tokens
  private static final int DEFAULT_CHARS = 160000;
  private static final int CHARS_PER_TOKEN = 4;
  // Of what the model can read, the rest is for the tools' descriptions and the answer
  private static final double USABLE = 0.7;
  // What stays word for word
  private static final double RECENT = 0.3;
  private static final int MIN_ENTRIES = 6;
  private static final int TOOL_CHARS = 1500;
  private static final Pattern CONTEXT = Pattern.compile("(?:^|\\s)(?:-c|--ctx-size|num_ctx)\\s+(\\d{3,})");
  private static final String INSTRUCTION = "You condense a conversation between a user and an AI assistant that work on a project together. The assistant will go on from your summary alone, without the conversation. Keep: what the user wants and every rule or preference they stated, decisions and their reasons, which files were read, made or changed and what state they are in, facts that were found out, what failed, and what is still to be done. Leave out greetings, repetitions and file contents that can be read again. Write in the language of the conversation, as plain text with short headings, at most 600 words. Write only the summary.";
  private static final JSON json = new JSON();
  private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private static final Map<String, Integer> limits = new ConcurrentHashMap<>();

  // How many characters of conversation, file and instructions the model may be sent
  public static int limit(String model)
  {
    Integer known = limits.get(model);
    if (known != null) return known;
    int asked = askLimit(model);
    // A server that did not answer just now is asked again next time
    if (asked > 0) limits.put(model, asked);
    return asked > 0 ? asked : DEFAULT_CHARS;
  }

  // Ollama and hemera describe a model at /api/show; other servers do not know that address
  @SuppressWarnings("unchecked")
  private static int askLimit(String model)
  {
    LlmProviders.Target target = LlmProviders.resolve(model);
    if (target == null) return DEFAULT_CHARS;
    try
    {
      HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create(target.url + "/api/show")).timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.toJSON(Map.of("model", target.model))));
      if (!target.apiKey.isEmpty()) b.header("Authorization", "Bearer " + target.apiKey);
      HttpResponse<String> response = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) return DEFAULT_CHARS;
      Map<String, Object> about = (Map<String, Object>) json.parse(new JSON.ReaderSource(new java.io.StringReader(response.body())));
      Matcher m = CONTEXT.matcher(String.valueOf(about.get("parameters")));
      if (m.find()) return fit(Long.parseLong(m.group(1)));
    }
    catch (InterruptedException e)
    {
      Thread.currentThread().interrupt();
      return 0;
    }
    catch (Exception e) { return 0; }
    return DEFAULT_CHARS;
  }

  private static int fit(long tokens)
  {
    return (int) Math.max(12000, Math.min(4000000, tokens * CHARS_PER_TOKEN * USABLE));
  }

  // Where the part begins that the model is sent: the last summary, or the start
  public static int start(List<Map<String, Object>> history)
  {
    for (int i = history.size() - 1; i >= 0; i--) if (ROLE.equals(history.get(i).get("role"))) return i;
    return 0;
  }

  private static int size(Map<String, Object> entry)
  {
    int size = entry.get("content") == null ? 0 : String.valueOf(entry.get("content")).length();
    return entry.get("tool_calls") == null ? size : size + json.toJSON(entry.get("tool_calls")).length();
  }

  private static boolean forModel(Map<String, Object> entry)
  {
    String role = String.valueOf(entry.get("role"));
    return "user".equals(role) || "assistant".equals(role) || "tool".equals(role) || ROLE.equals(role);
  }

  // Sums the older part up when the chat has outgrown the model. True when the history was changed. around: characters
  // that are sent besides the conversation (instructions, the open file)
  public static boolean condense(String model, List<Map<String, Object>> history, int around, Runnable busy) throws InterruptedException
  {
    int from = start(history);
    long talk = 0;
    for (int i = from; i < history.size(); i++) if (forModel(history.get(i))) talk += size(history.get(i));
    int limit = limit(model);
    // A chat that is short beside a long open file gains nothing from being summed up
    if (talk + around <= limit || talk < limit * (RECENT + 0.1)) return false;
    int cut = cut(history, from, (int) (limit * RECENT));
    if (cut < 0) return false;
    busy.run();
    String summary = write(model, history, from, cut, (int) (limit * 0.8));
    if (summary == null) return false;
    Map<String, Object> entry = new HashMap<>();
    entry.put("role", ROLE);
    entry.put("content", summary);
    entry.put("time", System.currentTimeMillis());
    history.add(cut, entry);
    return true;
  }

  // The entry the word-for-word part starts with: never the answer of a tool whose call would be cut off
  private static int cut(List<Map<String, Object>> history, int from, int keep)
  {
    int at = history.size();
    long kept = 0;
    while (at > from + 1 && kept + size(history.get(at - 1)) <= keep) kept += size(history.get(--at));
    while (at < history.size() && !"user".equals(history.get(at).get("role")) && !"assistant".equals(history.get(at).get("role"))) at++;
    // Something always stays, or the model would be answering a summary
    if (at >= history.size())
    {
      at = history.size() - 1;
      while (at > from && !"user".equals(history.get(at).get("role")) && !"assistant".equals(history.get(at).get("role"))) at--;
    }
    return at - from < MIN_ENTRIES ? -1 : at;
  }

  private static String brief(Object text, int max)
  {
    String t = text == null ? "" : String.valueOf(text);
    return t.length() <= max ? t : t.substring(0, max * 2 / 3) + "\n[…]\n" + t.substring(t.length() - max / 3);
  }

  @SuppressWarnings("unchecked")
  private static String write(String model, List<Map<String, Object>> history, int from, int to, int max) throws InterruptedException
  {
    List<String> parts = new ArrayList<>();
    for (int i = from; i < to; i++)
    {
      Map<String, Object> e = history.get(i);
      String role = String.valueOf(e.get("role"));
      if (ROLE.equals(role)) parts.add("SUMMARY OF WHAT WAS BEFORE:\n" + e.get("content"));
      else if ("user".equals(role)) parts.add("USER:\n" + brief(e.get("content"), 6000));
      else if ("assistant".equals(role)) parts.add("ASSISTANT:\n" + brief(e.get("content"), 6000) + (e.get("tool_calls") == null ? "" : "\nTOOL CALLS: " + brief(json.toJSON(e.get("tool_calls")), TOOL_CHARS)));
      else if ("tool".equals(role)) parts.add("RESULT OF " + e.get("tool") + ":\n" + brief(e.get("content"), TOOL_CHARS));
      else if ("changes".equals(role) && Boolean.TRUE.equals(e.get("undone"))) parts.add("THE USER UNDID THE FILE CHANGES MADE SO FAR.");
    }
    long total = 0;
    for (String p : parts) total += p.length() + 2;
    // Still too much for one reading: the oldest goes first, a summary of before excepted
    while (total > max && parts.size() > 2) total -= parts.remove(parts.get(0).startsWith("SUMMARY") ? 1 : 0).length() + 2;
    LlmProviders.Target target = LlmProviders.resolve(model);
    if (target == null) return null;
    Map<String, Object> request = new HashMap<>();
    request.put("model", target.model);
    request.put("stream", false);
    request.put("messages", new Object[] { Map.of("role", "system", "content", INSTRUCTION), Map.of("role", "user", "content", String.join("\n\n", parts)) });
    LlmProviders.applyThinking(request, model, "off");
    try
    {
      HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create(target.url + "/v1/chat/completions")).timeout(Duration.ofMinutes(10)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.toJSON(request)));
      if (!target.apiKey.isEmpty()) b.header("Authorization", "Bearer " + target.apiKey);
      HttpResponse<String> response = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw new Exception("HTTP " + response.statusCode());
      Object[] choices = (Object[]) ((Map<String, Object>) json.parse(new JSON.ReaderSource(new java.io.StringReader(response.body())))).get("choices");
      Object content = ((Map<String, Object>) ((Map<String, Object>) choices[0]).get("message")).get("content");
      String text = content == null ? "" : content.toString().replaceAll("(?s)<think>.*?</think>", "").trim();
      if (text.length() < 40) throw new Exception("no summary came back");
      return text;
    }
    catch (InterruptedException e) { throw e; }
    catch (Exception e)
    {
      System.out.println("WARN: chat not summed up, older tool outputs are left out instead: " + e.getMessage());
      return null;
    }
  }
}
