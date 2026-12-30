package ing.aether.tools.ai.run;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.SecretKey;

import ing.aether.tools.JSON;
import ing.aether.tools.VibedCrypto;
import ing.aether.tools.ai.AgentWorker;

/**
 * All that a run needs to go on after the server was restarted: what the user asked for, with the settings of that
 * moment, the chat up to the last finished step, what was allowed, how much of the budget is used, messages that wait.
 * It lies encrypted beside the run's event log (<user>.<run>.vibedrun), is written again at every step and is deleted
 * when the run ends. The chat in the project alone would not do: its storage may be slow or away.
 */
final class RunRecord
{
  static final String SUFFIX = ".vibedrun";
  // What a run takes over from the browser session it was started from, see RunSession
  private static final String[] ATTRIBUTES = { ing.aether.Aether.SessionAccountID, ing.aether.Aether.SessionEmail, ing.aether.Aether.SessionLoginProvider, "workingDirectory", "currentChatSessionId", "lastFilePath", "insertInto", "todoList", "imageModel", "imageParams", "videoModel", "videoParams", "model3dModel", "model3dParams", "audioModel", "audioParams", "turnCharacter", "turnPictures" };
  // These are lists where they are used; JSON gives arrays back
  private static final List<String> LISTS = Arrays.asList("todoList", "turnPictures");
  private static final JSON json = new JSON();

  private RunRecord()
  {
  }

  private static File file(AgentRun run) throws Exception
  {
    return new File(VibedCrypto.dataDir(), VibedCrypto.userFileBase(run.issSubId) + "." + run.runId + SUFFIX);
  }

  private static SecretKey key(AgentRun run) throws Exception
  {
    return VibedCrypto.subKey(VibedCrypto.userKey(run.issSubId), "runrecord-v1");
  }

  // forced: it must be on the disk now. Otherwise the system writes it when it can: that survives the end of the server,
  // only not a power cut, and the AI does not wait for a busy disk at every step
  private static void store(AgentRun run, Map<String, Object> data, boolean forced) throws Exception
  {
    String text = json.toJSON(data), aad = run.issSubId + "|" + run.runId + "|record";
    if (forced)
    {
      VibedCrypto.writeSealedFile(file(run), key(run), aad, text);
      return;
    }
    Path target = file(run).toPath(), next = target.resolveSibling(target.getFileName() + ".tmp");
    Files.write(next, VibedCrypto.seal(key(run), aad, text.getBytes(StandardCharsets.UTF_8)));
    Files.move(next, target, StandardCopyOption.REPLACE_EXISTING);
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> read(AgentRun run) throws Exception
  {
    String text = VibedCrypto.readSealedFile(file(run), key(run), run.issSubId + "|" + run.runId + "|record");
    return text == null ? null : (Map<String, Object>) json.parse(new JSON.ReaderSource(new java.io.StringReader(text)));
  }

  static boolean isThere(AgentRun run)
  {
    try { return VibedCrypto.isReady() && file(run).exists(); } catch (Exception e) { return false; }
  }

  static void delete(AgentRun run)
  {
    synchronized (run.record) { try { file(run).delete(); } catch (Exception e) {} }
  }

  static void write(AgentRun run, boolean forced)
  {
    if (!VibedCrypto.isReady() || run.request == null) return;
    synchronized (run.record)
    {
      RunSession session = run.session;
      // Not going on yet since the restart: what is on the disk is all there is of it. Over: its record is gone for good
      if (session == null || run.isTerminal()) return;
      Map<String, Object> data = new HashMap<>();
      data.put("request", run.request);
      Map<String, Object> attributes = new HashMap<>();
      for (String name : ATTRIBUTES) if (session.getAttribute(name) != null) attributes.put(name, plain(session.getAttribute(name)));
      data.put("attributes", attributes);
      data.put("begun", run.begun);
      data.put("history", plain(run.includeHistory ? session.getAttribute("chatHistory") : run.ownHistory));
      data.put("started", new HashMap<>(run.started));
      data.put("steers", steers(run.steers));
      data.put("pause", run.pauseRequested);
      data.put("alwaysAllow", run.alwaysAllow.toArray());
      data.put("roundLimit", run.roundLimit);
      data.put("continuations", run.continuations);
      data.put("maxContinuations", run.maxContinuations);
      data.put("finished", run.finished);
      data.put("definitionOfDone", run.definitionOfDone.toArray());
      data.put("changedFiles", run.changedFiles.toArray());
      data.put("errorCounts", new HashMap<>(run.errorCounts));
      data.put("undoSteps", run.undoSteps);
      if (run.gitBase != null) data.put("gitBase", run.gitBase);
      if (run.originClientId != null) data.put("origin", run.originClientId);
      Map<String, Object> asked = run.pendingRequest;
      if (asked != null && asked.get("requestId") != null) data.put("asked", Map.of("type", asked.get("type"), "requestId", asked.get("requestId")));
      data.put("turn", AgentWorker.turnState(run.runId));
      data.put("comebacks", run.comebacks.toArray());
      try { store(run, data, forced); }
      catch (Exception e) { System.out.println("WARN: run " + run.runId + " could not go on after a restart, its record was not written: " + e.getMessage()); }
    }
  }

  private static Object plain(Object value)
  {
    return value instanceof java.util.Collection ? ((java.util.Collection<?>) value).toArray() : value;
  }

  private static Object[] steers(Iterable<AgentRun.Steer> steers)
  {
    List<Object> list = new ArrayList<>();
    for (AgentRun.Steer s : steers) list.add(steer(s));
    return list.toArray();
  }

  private static Map<String, Object> steer(AgentRun.Steer s)
  {
    Map<String, Object> m = new HashMap<>();
    m.put("text", s.text);
    m.put("mode", s.mode);
    if (s.clientId != null) m.put("client", s.clientId);
    return m;
  }

  // A message for a run that does not go on yet
  static void addSteer(AgentRun run, AgentRun.Steer steer)
  {
    try
    {
      Map<String, Object> data = read(run);
      if (data == null) return;
      List<Object> all = new ArrayList<>(Arrays.asList(array(data.get("steers"))));
      all.add(steer(steer));
      data.put("steers", all.toArray());
      store(run, data, true);
    }
    catch (Exception e) { System.out.println("WARN: a message for run " + run.runId + " is kept in memory only: " + e.getMessage()); }
  }

  static Object[] array(Object value)
  {
    return value instanceof Object[] ? (Object[]) value : new Object[0];
  }

  private static int number(Object value)
  {
    return value instanceof Number ? ((Number) value).intValue() : 0;
  }

  // Puts the run back to where it was, all but the chat and the session
  @SuppressWarnings("unchecked")
  static void restore(AgentRun run, Map<String, Object> data)
  {
    run.request = (Map<String, Object>) data.get("request");
    run.begun = Boolean.TRUE.equals(data.get("begun"));
    run.started.clear();
    if (data.get("started") instanceof Map) for (Map.Entry<String, Object> e : ((Map<String, Object>) data.get("started")).entrySet()) if (e.getValue() instanceof Map) run.started.put(e.getKey(), (Map<String, Object>) e.getValue());
    // Those that came since the restart are in the record as well, or could not be written
    if (array(data.get("steers")).length >= run.steers.size())
    {
      run.steers.clear();
      for (Object o : array(data.get("steers"))) run.steers.add(new AgentRun.Steer((String) ((Map<String, Object>) o).get("text"), (String) ((Map<String, Object>) o).get("mode"), (String) ((Map<String, Object>) o).get("client")));
    }
    run.pauseRequested = Boolean.TRUE.equals(data.get("pause"));
    for (Object o : array(data.get("alwaysAllow"))) run.alwaysAllow.add(String.valueOf(o));
    run.roundLimit = number(data.get("roundLimit"));
    run.continuations = number(data.get("continuations"));
    run.maxContinuations = number(data.get("maxContinuations"));
    run.finished = Boolean.TRUE.equals(data.get("finished"));
    List<String> done = new ArrayList<>();
    for (Object o : array(data.get("definitionOfDone"))) done.add(String.valueOf(o));
    run.definitionOfDone = done;
    for (Object o : array(data.get("changedFiles"))) run.changedFiles.add(String.valueOf(o));
    if (data.get("errorCounts") instanceof Map) for (Map.Entry<String, Object> e : ((Map<String, Object>) data.get("errorCounts")).entrySet()) run.errorCounts.put(e.getKey(), number(e.getValue()));
    run.undoSteps = number(data.get("undoSteps"));
    run.gitBase = (String) data.get("gitBase");
    run.originClientId = (String) data.get("origin");
    run.comebacks.clear();
    for (Object o : array(data.get("comebacks"))) if (o instanceof Number) run.comebacks.add(((Number) o).longValue());
    AgentWorker.restoreTurn(run.runId, data.get("turn") instanceof Map ? (Map<String, Object>) data.get("turn") : new HashMap<>());
  }

  static List<Map<String, Object>> history(Map<String, Object> data)
  {
    return maps(data.get("history"));
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> maps(Object value)
  {
    List<Map<String, Object>> list = new ArrayList<>();
    for (Object o : array(value)) if (o instanceof Map) list.add((Map<String, Object>) o);
    return list;
  }

  @SuppressWarnings("unchecked")
  static void attributes(RunSession session, Map<String, Object> data)
  {
    if (data.get("attributes") instanceof Map) for (Map.Entry<String, Object> e : ((Map<String, Object>) data.get("attributes")).entrySet())
    {
      Object value = e.getValue();
      if (LISTS.contains(e.getKey())) value = "todoList".equals(e.getKey()) ? maps(value) : new ArrayList<>(Arrays.asList(array(value)));
      session.setAttribute(e.getKey(), value);
    }
  }
}
