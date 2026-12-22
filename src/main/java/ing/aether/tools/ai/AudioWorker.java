package ing.aether.tools.ai;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

import ing.aether.web.WebSession;

import ing.aether.tools.JSON;

import ing.aether.Aether;
import ing.aether.data.FileProvider;
import ing.aether.data.PathMap;
import ing.aether.socket.AetherWebSocket;

/**
 * Speech on the model server (hemera): text to speech, the voice library speech is cloned from, and speech
 * recognition, which is how the chat model learns what a recording says. hemera's speech endpoint takes no
 * language: a voice-over is spoken in the language its text is written in, so a chosen language means the
 * text is written, or translated, in that language first. Results are saved into the project.
 */
public class AudioWorker
{
  public static final String AUDIO = "audio";
  // The languages a voice-over can be asked for, by ISO 639-1 code: the code speech recognition takes too
  public static final Map<String, String> LANGUAGES = languages();

  private static final Set<String> FORMATS = Set.of("mp3", "wav", "opus", "aac", "flac");
  private static final Pattern VOICE_NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
  // Past these sizes the work is bulk: it waits while someone is in a live call or dictation on the server
  private static final int BACKGROUND_CHARS = 2000;
  private static final long BACKGROUND_BYTES = 10L * 1024 * 1024;
  private static final long MAX_SAMPLE_BYTES = 50L * 1024 * 1024;
  private static final long MAX_RECORDING_BYTES = 200L * 1024 * 1024;
  private static final int MAX_TRANSCRIPT_CHARS = 20000;

  private static final JSON json = new JSON();
  private static final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  // httpSessionId -> the request that session waits for; a stop cancels it
  private static final Map<String, CompletableFuture<?>> activeRequests = new ConcurrentHashMap<>();

  private static Map<String, String> languages()
  {
    String[] pairs = { "id", "Indonesian", "en", "English", "jv", "Javanese", "su", "Sundanese", "ms", "Malay", "zh", "Chinese (Mandarin)", "ja", "Japanese", "ko", "Korean", "th", "Thai", "vi", "Vietnamese", "tl", "Filipino", "hi", "Hindi", "ar", "Arabic", "es", "Spanish", "pt", "Portuguese", "fr", "French", "de", "German", "it", "Italian", "nl", "Dutch", "ru", "Russian" };
    Map<String, String> m = new LinkedHashMap<>();
    for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
    return Collections.unmodifiableMap(m);
  }

  // Audio settings from the chat pane, sent with every chat message (see RunManager)
  @SuppressWarnings("unchecked")
  public static Map<String, Object> params(WebSession session)
  {
    Object p = session.getAttribute("audioParams");
    return p instanceof Map ? (Map<String, Object>) p : new HashMap<>();
  }

  // The speech model the voices dialog works with: the pane's choice, else the last one used, else the first
  // one this user may use (the dialog can open before any message was sent). The choice comes from the browser,
  // so it only counts when it is a model this user may use
  public static String speechModel(WebSession session, String chosen)
  {
    List<String> all = LlmProviders.filterKind(LlmProviders.listModels(isAdmin(session)), LlmProviders.KindSpeech);
    if (chosen != null && all.contains(chosen)) return chosen;
    Object last = session.getAttribute("audioModel");
    if (last instanceof String && all.contains(last)) return (String) last;
    return all.isEmpty() ? null : all.get(0);
  }

  // A voice of the shared library may be deleted by the user who added it (kept in their settings file) and by
  // an administrator
  public static boolean mayDeleteVoice(WebSession session, String voice)
  {
    if (voice == null) return false;
    if (isAdmin(session)) return true;
    Object issSubId = session.getAttribute(Aether.SessionAccountID);
    return issSubId instanceof String && ing.aether.data.UserSettings.getVoices((String) issSubId).contains(voice);
  }

  // Remembers who added a voice. Null when it worked, else what the user should know
  public static String rememberVoice(WebSession session, Object voice)
  {
    Object issSubId = session.getAttribute(Aether.SessionAccountID);
    try
    {
      if (!(issSubId instanceof String) || voice == null) throw new Exception("no user");
      ing.aether.data.UserSettings.addVoice((String) issSubId, voice.toString());
      return null;
    }
    catch (Exception e)
    {
      System.out.println("WARN: voice " + voice + " not recorded in the user's settings: " + e.getMessage());
      return "It could not be noted in your settings file as yours, so only an administrator can delete it.";
    }
  }

  private static LlmProviders.Target speechTarget(String model) throws Exception
  {
    LlmProviders.Target target = LlmProviders.resolve(model);
    if (model == null || model.isEmpty() || target == null || !LlmProviders.KindSpeech.equals(LlmProviders.modelKind(model))) throw new Exception("No speech model selected. Choose one in the 🔊 speech model selector.");
    return target;
  }

  // A speech recogniser on the speech model's server, the turbo one when there is one: several times faster
  // and nearly as accurate. Any server's recogniser when no speech model is chosen
  private static String transcriptionModel(WebSession session, String speechModel)
  {
    int sep = speechModel == null ? -1 : speechModel.indexOf(LlmProviders.SEPARATOR);
    String provider = sep > 0 ? speechModel.substring(0, sep + LlmProviders.SEPARATOR.length()) : "";
    String best = null;
    for (String m : LlmProviders.filterKind(LlmProviders.listModels(isAdmin(session)), LlmProviders.KindTranscription))
    {
      if (!m.startsWith(provider)) continue;
      if (best == null || (m.contains("turbo") && !best.contains("turbo"))) best = m;
    }
    return best;
  }

  // ---------- text to speech ----------

  // One voice-over from text to saved file. params: text, voice (a library voice), instructions (a voice
  // described in words, used without a library voice), format, speed, name (file-name hint)
  public static Map<String, Object> speak(WebSession session, String httpSessionId, String model, Map<String, Object> params) throws Exception
  {
    LlmProviders.Target target = speechTarget(model);
    String text = str(params.get("text")).trim();
    if (text.isEmpty()) throw new Exception("Nothing to speak: the text is empty.");
    String workingDir = (String) session.getAttribute("workingDirectory");
    if (workingDir == null) throw new Exception("Set a working directory first: the voice-over needs a folder to be saved in.");
    String format = str(params.get("format")).trim().toLowerCase();
    if (!FORMATS.contains(format)) format = "mp3";
    String voice = str(params.get("voice")).trim();
    String instructions = str(params.get("instructions")).trim();

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", target.model);
    body.put("input", text);
    // A library voice speaks as that person; without one, a description makes a voice up
    if (!voice.isEmpty()) body.put("voice", voice);
    else if (!instructions.isEmpty()) body.put("instructions", instructions);
    body.put("response_format", format);
    double speed = ImageWorker.asDouble(params.get("speed"), 1);
    if (speed > 0 && speed != 1) body.put("speed", speed);

    long est = estimateSeconds(text);
    Map<String, Object> startStatus = new HashMap<>();
    startStatus.put("estimateSec", est);
    AgentWorker.sendStatus(httpSessionId, "audio", "Speaking " + text.split("\\s+").length + " words" + (voice.isEmpty() ? "" : " as " + voice) + " on " + target.model + " · est. ~" + ImageWorker.formatDuration(est), startStatus);

    long start = System.currentTimeMillis();
    HttpRequest.Builder b = request(target, "/v1/audio/speech", Duration.ofMinutes(30)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.toJSON(body), StandardCharsets.UTF_8));
    if (text.length() > BACKGROUND_CHARS) b.header("X-Hemera-Priority", "background");
    byte[] data = send(httpSessionId, b.build(), "voice-over");
    if (data.length == 0) throw new Exception("The speech model returned no audio.");

    AgentWorker.sendStatus(httpSessionId, "saving", "Saving the voice-over…");
    String hint = ImageWorker.slug(str(params.get("name")).trim().isEmpty() ? text : str(params.get("name")));
    String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
    // slug falls back to "image" when no Latin letters are left (a Japanese script): the name then goes without it
    String path = workingDir + "/ai-voice" + ("image".equals(hint) ? "" : "-" + hint) + "-" + ts + "." + format;
    ImageWorker.writeBytes(session, path, data);

    Map<String, Object> out = new HashMap<>();
    out.put("kind", AUDIO);
    out.put("path", path);
    out.put("bytes", data.length);
    out.put("seconds", Math.round((System.currentTimeMillis() - start) / 1000.0));
    out.put("model", model);
    out.put("text", text);
    if (!voice.isEmpty()) out.put("voice", voice);

    // Buffered on purpose: a client that was asleep replays it on reconnect and opens the result
    Map<String, Object> done = new HashMap<>(out);
    done.put("type", "media_done");
    AetherWebSocket.sendToSession(httpSessionId, done);
    return out;
  }

  // Roughly: speech runs at 2.5 words a second and is made in about 40% of its length (hemera's figures)
  private static long estimateSeconds(String text)
  {
    double spoken = Math.max(text.split("\\s+").length / 2.5, text.length() / 15.0);
    return Math.max(3, Math.round(spoken * 0.4));
  }

  // The direct Voice Over command speaks what was typed: with a language chosen, the chat model translates it first
  @SuppressWarnings("unchecked")
  public static String translate(String httpSessionId, String chatModel, String text, String language) throws Exception
  {
    LlmProviders.Target target = LlmProviders.resolve(chatModel);
    if (chatModel == null || chatModel.isEmpty() || target == null || !LlmProviders.KindText.equals(LlmProviders.modelKind(chatModel))) throw new Exception("Translating into " + language + " needs a chat model: choose one, or set the language to \"as written\".");
    List<Map<String, String>> messages = new ArrayList<>();
    messages.add(Map.of("role", "system", "content", "You translate voice-over scripts. Translate the user's text into " + language + ", faithfully and naturally, the way it is spoken aloud. Keep the names, the meaning and the paragraph breaks. If the text is already in " + language + ", return it unchanged. Answer with the text to speak and nothing else: no title, no notes, no quotation marks."));
    messages.add(Map.of("role", "user", "content", text));
    Map<String, Object> body = new HashMap<>();
    body.put("model", target.model);
    body.put("stream", false);
    body.put("messages", messages);
    // As for the internal queries: a translation needs no reasoning tokens
    LlmProviders.applyThinking(body, chatModel, "off");
    HttpRequest request = request(target, "/v1/chat/completions", Duration.ofMinutes(5)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.toJSON(body), StandardCharsets.UTF_8)).build();
    Map<String, Object> resp = parse(send(httpSessionId, request, "translation"));
    String content = null;
    Object[] choices = resp.get("choices") instanceof Object[] ? (Object[]) resp.get("choices") : null;
    if (choices != null && choices.length > 0 && choices[0] instanceof Map)
    {
      Object msg = ((Map<String, Object>) choices[0]).get("message");
      if (msg instanceof Map && ((Map<String, Object>) msg).get("content") != null) content = ((Map<String, Object>) msg).get("content").toString();
    }
    if (content != null) content = content.replaceAll("(?s)<think>.*?</think>", "").trim();
    if (content == null || content.isEmpty()) throw new Exception("The chat model returned no translation.");
    return content;
  }

  // ---------- the voice library ----------

  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> voices(String model) throws Exception
  {
    LlmProviders.Target target = speechTarget(model);
    HttpResponse<byte[]> r = httpClient.send(request(target, "/v1/audio/voices", Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    if (r.statusCode() >= 400) throw new Exception(errorOf(r.body(), r.statusCode()));
    Object data = parse(r.body()).get("data");
    List<Map<String, Object>> out = new ArrayList<>();
    if (data instanceof Object[]) for (Object o : (Object[]) data) if (o instanceof Map) out.add((Map<String, Object>) o);
    return out;
  }

  // A new library voice from a recording. hemera keeps at most 30 s of it and writes the transcript itself
  // when none is given; it would silently replace a voice of the same name, so that is refused here
  public static Map<String, Object> cloneVoice(String model, String name, byte[] sample, String sampleName, String consent, String transcript, String language, String owner) throws Exception
  {
    LlmProviders.Target target = speechTarget(model);
    String id = name == null ? "" : name.trim().toLowerCase().replaceAll("\\s+", "-");
    if (!VOICE_NAME.matcher(id).matches()) throw new Exception("The voice name must be lowercase letters, digits, '-' or '_', e.g. \"maria\".");
    if (consent == null || consent.trim().isEmpty()) throw new Exception("Consent is required: say whose voice this is and that they agreed to it being cloned, e.g. \"my own voice\".");
    if (sample == null || sample.length == 0) throw new Exception("The recording is empty.");
    if (sample.length > MAX_SAMPLE_BYTES) throw new Exception("The recording is " + size(sample.length) + ": use 5 to 20 seconds of speech.");
    for (Map<String, Object> v : voices(model)) if (id.equals(v.get("id"))) throw new Exception("A voice named \"" + id + "\" already exists. Choose another name, or delete that voice first.");

    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("name", id);
    fields.put("consent", consent.trim());
    if (transcript != null && !transcript.trim().isEmpty()) fields.put("transcript", transcript.trim());
    if (owner != null && !owner.trim().isEmpty()) fields.put("owner", owner.trim());
    if (language != null && language.trim().matches("[a-z]{2,3}")) fields.put("language", language.trim());
    String boundary = boundary();
    HttpRequest request = request(target, "/v1/audio/voices", Duration.ofMinutes(5)).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(multipart(boundary, fields, sampleName, sample)).build();
    HttpResponse<byte[]> r = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
    if (r.statusCode() >= 400) throw new Exception(errorOf(r.body(), r.statusCode()));
    return parse(r.body());
  }

  public static void deleteVoice(String model, String name) throws Exception
  {
    LlmProviders.Target target = speechTarget(model);
    if (name == null || !VOICE_NAME.matcher(name).matches()) throw new Exception("No voice named \"" + name + "\".");
    HttpResponse<byte[]> r = httpClient.send(request(target, "/v1/audio/voices/" + name, Duration.ofSeconds(20)).DELETE().build(), HttpResponse.BodyHandlers.ofByteArray());
    if (r.statusCode() >= 400) throw new Exception(errorOf(r.body(), r.statusCode()));
  }

  // A library voice's recording (WAV), for the play buttons of the voices dialog
  public static byte[] voiceAudio(String model, String name) throws Exception
  {
    LlmProviders.Target target = speechTarget(model);
    if (name == null || !VOICE_NAME.matcher(name).matches()) throw new Exception("No voice named \"" + name + "\".");
    HttpResponse<byte[]> r = httpClient.send(request(target, "/v1/audio/voices/" + name + "/audio", Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    if (r.statusCode() >= 400) throw new Exception(errorOf(r.body(), r.statusCode()));
    return r.body();
  }

  // A project recording for a clone: audio, or a video whose sound track is used
  public static byte[] readSample(WebSession session, String fullPath) throws Exception
  {
    if (!isRecording(fullPath)) throw new Exception(ImageWorker.nameOf(fullPath) + " is not an audio or video file.");
    return readLimited(session, fullPath, MAX_SAMPLE_BYTES, ImageWorker.nameOf(fullPath) + " is larger than " + size(MAX_SAMPLE_BYTES) + ": use 5 to 20 seconds of speech.");
  }

  // ---------- speech recognition ----------

  public static Map<String, Object> transcribe(WebSession session, String httpSessionId, String speechModel, String path, String language, String prompt) throws Exception
  {
    String model = transcriptionModel(session, speechModel);
    LlmProviders.Target target = model != null ? LlmProviders.resolve(model) : null;
    if (target == null) throw new Exception("No speech recognition model is available on the model server.");
    byte[] audio = readLimited(session, path, MAX_RECORDING_BYTES, ImageWorker.nameOf(path) + " is larger than " + size(MAX_RECORDING_BYTES) + ": cut the part to transcribe into a file of its own.");
    AgentWorker.sendStatus(httpSessionId, "audio", "Listening to " + ImageWorker.nameOf(path) + " (" + size(audio.length) + ") on " + target.model + "…");

    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("model", target.model);
    if (language != null && language.trim().matches("[a-z]{2,3}")) fields.put("language", language.trim());
    if (prompt != null && !prompt.trim().isEmpty()) fields.put("prompt", prompt.trim());
    fields.put("response_format", "json");
    String boundary = boundary();
    HttpRequest.Builder b = request(target, "/v1/audio/transcriptions", Duration.ofMinutes(30)).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(multipart(boundary, fields, ImageWorker.nameOf(path), audio));
    if (audio.length > BACKGROUND_BYTES) b.header("X-Hemera-Priority", "background");
    Map<String, Object> answer = parse(send(httpSessionId, b.build(), "transcription"));
    Map<String, Object> out = new HashMap<>();
    out.put("text", str(answer.get("text")));
    out.put("model", target.model);
    return out;
  }

  // What the user said into the message box. The caller waits for it; hemera serves such a request first
  public static String dictate(WebSession session, byte[] wav) throws Exception
  {
    String model = transcriptionModel(session, null);
    LlmProviders.Target target = model != null ? LlmProviders.resolve(model) : null;
    if (target == null) throw new Exception("No speech recognition model is available on the model server.");
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("model", target.model);
    fields.put("response_format", "json");
    String boundary = boundary();
    HttpRequest.Builder b = request(target, "/v1/audio/transcriptions", Duration.ofMinutes(5)).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(multipart(boundary, fields, "dictation.wav", wav));
    return str(parse(send(session.getId(), b.build(), "transcription")).get("text"));
  }

  // ---------- the audio agent's tools ----------

  // generateSpeech, listVoices, cloneVoice, transcribeAudio: the model's arguments override the pane settings
  public static String tool(WebSession session, String httpSessionId, String name, Map<String, Object> args) throws Exception
  {
    String model = (String) session.getAttribute("audioModel");
    if ("listVoices".equals(name)) return describeVoices(model);
    if ("cloneVoice".equals(name)) return cloneTool(session, model, args);
    if ("transcribeAudio".equals(name)) return transcribeTool(session, httpSessionId, model, args);
    return speakTool(session, httpSessionId, model, args);
  }

  private static String speakTool(WebSession session, String httpSessionId, String model, Map<String, Object> args) throws Exception
  {
    Map<String, Object> params = new HashMap<>(params(session));
    for (String k : new String[] { "text", "voice", "instructions", "format", "speed", "name" }) if (args.get(k) != null) params.put(k, args.get(k));
    String voice = str(params.get("voice")).trim();
    // "default" is how the model asks for no library voice; a description it gives replaces the pane's library voice
    if ("default".equalsIgnoreCase(voice) || "none".equalsIgnoreCase(voice) || (args.get("instructions") != null && args.get("voice") == null)) params.put("voice", "");
    Map<String, Object> r = speak(session, httpSessionId, model, params);
    String rel = AITools.resolveRelativePath(session, String.valueOf(r.get("path")));
    return "Voice-over made in " + ImageWorker.formatDuration(((Number) r.get("seconds")).longValue()) + " and saved as " + rel + " (" + size(((Number) r.get("bytes")).longValue()) + "). It is open in the player for the user. You cannot hear it yourself: transcribeAudio tells you what it says.";
  }

  private static String cloneTool(WebSession session, String model, Map<String, Object> args) throws Exception
  {
    String samplePath = resolveRecording(session, str(args.get("sample")));
    if (samplePath == null) throw new Exception("No audio or video file named \"" + str(args.get("sample")) + "\" is open, ticked or in the project. Use listFiles to find recordings (mp3, wav, m4a, ogg, flac, mp4, ...).");
    byte[] sample = readSample(session, samplePath);
    Map<String, Object> v = cloneVoice(model, str(args.get("name")), sample, ImageWorker.nameOf(samplePath), str(args.get("consent")), str(args.get("transcript")), str(args.get("language")), str(args.get("owner")));
    rememberVoice(session, v.get("id"));
    return "Voice \"" + v.get("id") + "\" added to the library from " + AITools.resolveRelativePath(session, samplePath) + " (" + v.get("duration_sec") + " s used). Speak in it with generateSpeech voice \"" + v.get("id") + "\". What the sample says: \"" + str(v.get("transcript")) + "\"";
  }

  private static String transcribeTool(WebSession session, String httpSessionId, String model, Map<String, Object> args) throws Exception
  {
    String path = resolveRecording(session, str(args.get("path")));
    if (path == null) throw new Exception("No audio or video file at \"" + str(args.get("path")) + "\". Use listFiles to find recordings (mp3, wav, m4a, ogg, flac, mp4, ...).");
    Map<String, Object> r = transcribe(session, httpSessionId, model, path, str(args.get("language")), str(args.get("prompt")));
    String rel = AITools.resolveRelativePath(session, path);
    String text = str(r.get("text")).trim();
    if (text.isEmpty()) return "No speech was recognised in " + rel + ".";
    if (text.length() > MAX_TRANSCRIPT_CHARS) text = text.substring(0, MAX_TRANSCRIPT_CHARS) + " […the rest, " + (text.length() - MAX_TRANSCRIPT_CHARS) + " characters, is cut]";
    return "Transcript of " + rel + " (" + r.get("model") + "):\n" + text;
  }

  // A recording named by the chat model: an open or ticked one by its file name, else any project file by its path;
  // without a name the open recording, else the first ticked one. Null when there is none
  public static String resolveRecording(WebSession session, String name)
  {
    List<String> candidates = new ArrayList<>();
    String open = (String) session.getAttribute("lastFilePath");
    if (isRecording(open)) candidates.add(open);
    Object cf = session.getAttribute("turnContextFiles");
    if (cf instanceof List) for (Object o : (List<?>) cf) if (isRecording(String.valueOf(o)) && !candidates.contains(String.valueOf(o))) candidates.add(String.valueOf(o));
    String n = name == null ? "" : name.trim();
    if (n.isEmpty()) return candidates.isEmpty() ? null : candidates.get(0);
    for (String c : candidates) if (n.equals(c) || n.equals(ImageWorker.nameOf(c))) return c;
    String full = AITools.resolveFullPath(session, n);
    return isRecording(full) && AITools.exists(session, full) ? full : null;
  }

  private static boolean isRecording(String path)
  {
    return MediaWorker.isAudioPath(path) || MediaWorker.isVideoPath(path);
  }

  // ---------- what the chat model is told ----------

  // The user's audio settings and the voices the chat model can speak in, so it fills generateSpeech correctly
  public static String describeSettings(WebSession session)
  {
    Map<String, Object> p = params(session);
    String model = (String) session.getAttribute("audioModel");
    String voice = str(p.get("voice")).trim();
    String instructions = str(p.get("instructions")).trim();
    String language = LANGUAGES.get(str(p.get("language")));
    StringBuilder sb = new StringBuilder("Audio settings chosen by the user (defaults for generateSpeech): speech model ").append(model != null ? model : "none selected");
    sb.append(", voice ").append(!voice.isEmpty() ? "\"" + voice + "\"" : instructions.isEmpty() ? "the model's default" : "described as \"" + instructions + "\"");
    sb.append(", format ").append(FORMATS.contains(str(p.get("format"))) ? p.get("format") : "mp3");
    if (!str(p.get("speed")).trim().isEmpty()) sb.append(", speed ").append(p.get("speed"));
    sb.append(".\nVoice-over language: ").append(language != null ? language + ". Write every script in " + language + "; when the user gives the text in another language, translate it faithfully first." : "as written. Speak each script in the language it is written in.");
    sb.append("\n").append(describeVoices(model));
    return sb.toString();
  }

  public static String describeVoices(String model)
  {
    try
    {
      List<Map<String, Object>> voices = voices(model);
      if (voices.isEmpty()) return "Voice library: empty. cloneVoice adds a voice from a recording.";
      StringBuilder sb = new StringBuilder("Voice library (give the name as generateSpeech voice):");
      for (Map<String, Object> v : voices)
      {
        String transcript = str(v.get("transcript")).trim();
        sb.append("\n- ").append(v.get("id"));
        if (!str(v.get("owner")).trim().isEmpty()) sb.append(", voice of ").append(v.get("owner"));
        if (v.get("duration_sec") != null) sb.append(", ").append(v.get("duration_sec")).append(" s sample");
        sb.append(", consent: \"").append(str(v.get("consent"))).append("\"");
        if (!transcript.isEmpty()) sb.append(", says: \"").append(transcript.length() > 100 ? transcript.substring(0, 100) + "…" : transcript).append("\"");
      }
      return sb.toString();
    }
    catch (Exception e)
    {
      return "Voice library unavailable: " + e.getMessage();
    }
  }

  // ---------- plumbing ----------

  // Stop for this session's request, if one is running. The waiting thread learns it from its own future
  public static void cancel(String httpSessionId)
  {
    CompletableFuture<?> f = activeRequests.remove(httpSessionId);
    if (f != null) f.cancel(true);
  }

  // One request this session waits for; a stop (see cancel) or an interrupt abandons it
  private static byte[] send(String httpSessionId, HttpRequest request, String what) throws Exception
  {
    CompletableFuture<HttpResponse<byte[]>> future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
    activeRequests.put(httpSessionId, future);
    HttpResponse<byte[]> response;
    try
    {
      response = future.get();
    }
    catch (InterruptedException e)
    {
      future.cancel(true);
      throw e;
    }
    catch (CancellationException e)
    {
      throw new InterruptedException(what + " cancelled");
    }
    catch (ExecutionException e)
    {
      // The client aborts a cancelled request with an IOException: no longer registered means cancel() did it
      if (activeRequests.get(httpSessionId) != future) throw new InterruptedException(what + " cancelled");
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      throw new Exception("The model server did not answer the " + what + ": " + cause.getMessage());
    }
    finally
    {
      activeRequests.remove(httpSessionId, future);
    }
    if (response.statusCode() >= 400) throw new Exception(errorOf(response.body(), response.statusCode()));
    return response.body();
  }

  private static HttpRequest.Builder request(LlmProviders.Target target, String path, Duration timeout)
  {
    HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create(target.url + path)).timeout(timeout);
    if (!target.apiKey.isEmpty()) b.header("Authorization", "Bearer " + target.apiKey);
    return b;
  }

  private static String boundary()
  {
    return "----aether" + UUID.randomUUID().toString().replace("-", "");
  }

  // multipart/form-data by hand: java.net.http has no builder for it. The file goes last, as "file"
  private static HttpRequest.BodyPublisher multipart(String boundary, Map<String, String> fields, String fileName, byte[] file)
  {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (Map.Entry<String, String> e : fields.entrySet()) out.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + e.getKey() + "\"\r\n\r\n" + e.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
    String safeName = fileName == null || fileName.isEmpty() ? "recording" : fileName.replaceAll("[^A-Za-z0-9._-]", "_");
    out.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
    out.writeBytes(file);
    out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    return HttpRequest.BodyPublishers.ofByteArray(out.toByteArray());
  }

  // A project file's bytes, refused past max so a long film cannot fill the memory. PathMap enforces ownership
  private static byte[] readLimited(WebSession session, String fullPath, long max, String tooLarge) throws Exception
  {
    PathMap pm = new PathMap("/read/" + fullPath, session);
    FileProvider provider = pm.getProvider();
    if (provider == null) throw new Exception("Provider not found for path: " + fullPath);
    try (InputStream is = provider.getInputStream(pm.getSuffix()))
    {
      byte[] data = is.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, max + 1));
      if (data.length > max) throw new Exception(tooLarge);
      return data;
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> parse(byte[] body) throws Exception
  {
    Object parsed = null;
    try { parsed = json.parse(new JSON.ReaderSource(new StringReader(new String(body, StandardCharsets.UTF_8)))); } catch (Exception ignore) {}
    if (!(parsed instanceof Map)) throw new Exception("Unreadable answer from the model server.");
    return (Map<String, Object>) parsed;
  }

  // hemera answers {"error": "message"}; OpenAI-style servers {"error": {"message": ...}}
  @SuppressWarnings("unchecked")
  private static String errorOf(byte[] body, int status)
  {
    String text = body == null ? "" : new String(body, StandardCharsets.UTF_8);
    try
    {
      Object parsed = json.parse(new JSON.ReaderSource(new StringReader(text)));
      Object err = parsed instanceof Map ? ((Map<String, Object>) parsed).get("error") : null;
      if (err instanceof Map && ((Map<String, Object>) err).get("message") != null) return String.valueOf(((Map<String, Object>) err).get("message"));
      if (err != null) return err.toString();
    }
    catch (Exception ignore) {}
    return "HTTP " + status + (text.isEmpty() ? "" : ": " + (text.length() > 300 ? text.substring(0, 300) : text));
  }

  private static boolean isAdmin(WebSession session)
  {
    return Boolean.TRUE.equals(session.getAttribute(Aether.SessionAdmin));
  }

  private static String size(long bytes)
  {
    return bytes >= 1024 * 1024 ? (Math.round(bytes / 104857.6) / 10.0) + " MB" : Math.max(1, bytes / 1024) + " KB";
  }

  private static String str(Object o)
  {
    return o == null ? "" : o.toString();
  }
}
