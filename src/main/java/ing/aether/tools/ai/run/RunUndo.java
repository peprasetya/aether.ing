package ing.aether.tools.ai.run;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.SecretKey;

import ing.aether.Aether;
import ing.aether.data.FileNews;
import ing.aether.data.FileProvider;
import ing.aether.data.PathMap;
import ing.aether.data.TextFile;
import ing.aether.data.TreeWatcher;
import ing.aether.socket.AetherWebSocket;
import ing.aether.tools.JSON;
import ing.aether.tools.TextDiff;
import ing.aether.tools.VibedCrypto;
import ing.aether.tools.ai.AITools;
import ing.aether.tools.ai.AgentWorker;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;

/**
 * What an AI run did to the files of the project, kept so that it can be shown and taken back, on every storage alike.
 * Before a tool changes a file its old content is put aside; the list of steps and the contents lie encrypted beside
 * the run's event log (<user>.<run>.vibedundo and .<n>.vibedundo) and go with it after 30 days. Undo goes through the
 * steps backwards and leaves alone whatever was changed again since, unless the user wants it anyway. What it replaces
 * is kept as well, so an undo can itself be undone. Commands on a server and generated media are outside its reach.
 */
public class RunUndo
{
  public static final String SUFFIX = ".vibedundo";
  private static final long MAX_FILE = 20L * 1024 * 1024;
  private static final long MAX_RUN = 100L * 1024 * 1024;
  private static final int MAX_DIFF = 200000;
  private static final JSON json = new JSON();
  private static final Set<String> TOOLS = Set.of("writeFile", "patchFile", "createFile", "deleteFile", "mkdir", "renameFile", "moveFile", "copyFile");

  // The record is read, changed and written in one step: two clicks on Undo would otherwise work on the same one
  private static final java.util.concurrent.locks.ReentrantLock[] LOCKS = new java.util.concurrent.locks.ReentrantLock[64];
  static { for (int i = 0; i < LOCKS.length; i++) LOCKS[i] = new java.util.concurrent.locks.ReentrantLock(); }

  private static java.util.concurrent.locks.ReentrantLock lock(String runId)
  {
    return LOCKS[Math.floorMod(String.valueOf(runId).hashCode(), LOCKS.length)];
  }

  private final String user;
  private final String runId;
  private final SecretKey key;
  // {state: done | undone, workingDir, chat, commands, bytes, next, steps: [{kind, path, to, existed, before, found, after, lost}]}
  // found and after: the file's version before and after the step. Where they do not meet from one step to the next,
  // somebody else changed the file in between
  private final Map<String, Object> data;
  private final List<Map<String, Object>> steps = new ArrayList<>();

  @SuppressWarnings("unchecked")
  private RunUndo(String user, String runId, String text) throws Exception
  {
    this.user = user;
    this.runId = runId;
    this.key = VibedCrypto.subKey(VibedCrypto.userKey(user), "undo-v1");
    this.data = text == null ? new HashMap<>() : (Map<String, Object>) json.parse(new JSON.ReaderSource(new java.io.StringReader(text)));
    Object kept = data.get("steps");
    if (kept instanceof Object[]) for (Object o : (Object[]) kept) steps.add((Map<String, Object>) o);
  }

  private File file(String part) throws Exception
  {
    return new File(VibedCrypto.dataDir(), VibedCrypto.userFileBase(user) + "." + runId + part + SUFFIX);
  }

  // The record of a run of this user; null when it changed nothing or is too long ago
  private static RunUndo load(String user, String runId, boolean create) throws Exception
  {
    if (user == null || runId == null || !runId.matches("[0-9a-fA-F-]{36}")) return null;
    RunUndo probe = new RunUndo(user, runId, null);
    String text = VibedCrypto.readSealedFile(probe.file(""), probe.key, user + "|" + runId + "|undo");
    if (text == null && !create) return null;
    return new RunUndo(user, runId, text);
  }

  private void store() throws Exception
  {
    data.put("steps", steps.toArray());
    VibedCrypto.writeSealedFile(file(""), key, user + "|" + runId + "|undo", json.toJSON(data));
  }

  private long number(String name)
  {
    return data.get(name) instanceof Number ? ((Number) data.get(name)).longValue() : 0;
  }

  // Puts a content aside and returns its number; null when it is too large to keep
  private Long keep(byte[] content) throws Exception
  {
    if (content.length > MAX_FILE || number("bytes") + content.length > MAX_RUN) return null;
    long n = number("next") + 1;
    VibedCrypto.writeSealedFile(file("." + n), key, user + "|" + runId + "|" + n, Base64.getEncoder().encodeToString(content));
    data.put("next", n);
    data.put("bytes", number("bytes") + content.length);
    return n;
  }

  private byte[] kept(Object n) throws Exception
  {
    if (!(n instanceof Number)) return null;
    String text = VibedCrypto.readSealedFile(file("." + ((Number) n).longValue()), key, user + "|" + runId + "|" + ((Number) n).longValue());
    return text == null ? null : Base64.getDecoder().decode(text);
  }

  private static byte[] read(FileProvider provider, String path) throws Exception
  {
    try (InputStream in = provider.getInputStream(path)) { return in.readAllBytes(); }
  }

  private static void write(FileProvider provider, String path, byte[] content) throws Exception
  {
    try (OutputStream out = provider.getOutputStream(path)) { out.write(content); }
  }

  // ---------- while the run works ----------

  // Called before a tool changes files; the answer goes to after() once it worked. Null: nothing to keep
  public static Map<String, Object> before(WebSession session, AgentRun run, String tool, Map<String, Object> args)
  {
    if (run == null || !VibedCrypto.isReady()) return null;
    lock(run.runId).lock();
    try
    {
      if ("runCommand".equals(tool))
      {
        RunUndo undo = load(run.issSubId, run.runId, true);
        undo.data.put("commands", undo.number("commands") + 1);
        undo.store();
        return null;
      }
      if (!TOOLS.contains(tool) || !(args.get("path") instanceof String)) return null;
      Map<String, Object> step = new HashMap<>();
      String full = AITools.resolveFullPath(session, (String) args.get("path"));
      PathMap map = new PathMap("x/" + full, session);
      FileProvider provider = map.getProvider();
      if (provider == null) return null;
      step.put("path", map.getLibrary() + "/" + map.getSuffix());
      if ("renameFile".equals(tool))
      {
        step.put("kind", "move");
        step.put("found", provider.getVersion(map.getSuffix()));
        step.put("to", TreeWatcher.parentOf((String) step.get("path")) + "/" + String.valueOf(args.get("new_name")).trim());
      }
      else if ("moveFile".equals(tool) || "copyFile".equals(tool))
      {
        PathMap to = new PathMap("x/" + AITools.resolveFullPath(session, String.valueOf(args.get("destination"))), session);
        step.put("kind", "moveFile".equals(tool) ? "move" : "copy");
        step.put("to", to.getLibrary() + "/" + to.getSuffix());
        step.put("found", provider.getVersion(map.getSuffix()));
        // Something is there already: the tool will refuse, and what is there is not the run's
        if (to.getProvider() == null || !to.getSuffix().equalsIgnoreCase(map.getSuffix()) && to.getProvider().exists(to.getSuffix())) return null;
      }
      else if ("mkdir".equals(tool))
      {
        if (provider.exists(map.getSuffix())) return null;
        step.put("kind", "mkdir");
      }
      else
      {
        boolean directory = provider.isDirectory(map.getSuffix());
        boolean existed = directory || provider.exists(map.getSuffix());
        step.put("kind", "deleteFile".equals(tool) ? directory ? "rmdir" : "delete" : "write");
        step.put("existed", existed);
        step.put("found", existed && !directory ? provider.getVersion(map.getSuffix()) : null);
        RunUndo undo = load(run.issSubId, run.runId, true);
        // A file changed several times in a row needs its first content only, if nobody else changed it in between
        Map<String, Object> last = undo.steps.isEmpty() ? null : undo.steps.get(undo.steps.size() - 1);
        if (last != null && "write".equals(last.get("kind")) && "write".equals(step.get("kind")) && last.get("path").equals(step.get("path")) && last.get("after") != null && last.get("after").equals(step.get("found"))) step.put("again", Boolean.TRUE);
        else if (existed && !directory)
        {
          Long n = undo.keep(read(provider, map.getSuffix()));
          if (n != null) step.put("before", n);
          else step.put("lost", Boolean.TRUE);
          undo.store();
        }
      }
      return step;
    }
    catch (Exception e)
    {
      // Not being able to keep the old content is no reason to stop the AI; the step is marked as not undoable
      System.out.println("WARN: undo of run " + run.runId + " will miss a step: " + e.getMessage());
      return null;
    }
    finally { lock(run.runId).unlock(); }
  }

  // worked: the tool ended well. If it did not, or was stopped, it may have changed the files all the same
  public static void after(WebSession session, AgentRun run, Map<String, Object> step, boolean worked)
  {
    if (run == null || step == null) return;
    // Storages end their calls when the thread is stopped, but what happened must still be found out
    boolean stopped = Thread.interrupted();
    lock(run.runId).lock();
    try
    {
      if (!worked && !happened(session, step)) return;
      RunUndo undo = load(run.issSubId, run.runId, true);
      undo.data.put("state", "done");
      undo.data.put("workingDir", run.workingDir);
      undo.data.put("chat", run.chatSessionId);
      String kind = String.valueOf(step.get("kind"));
      boolean again = step.remove("again") != null;
      if ("write".equals(kind) || "copy".equals(kind) || "move".equals(kind)) step.put("after", version(session, String.valueOf(step.get("write".equals(kind) ? "path" : "to"))));
      if (again) undo.steps.get(undo.steps.size() - 1).put("after", step.get("after"));
      else undo.steps.add(step);
      undo.store();
      run.undoSteps = undo.steps.size();
    }
    catch (Exception e)
    {
      System.out.println("WARN: undo of run " + run.runId + " will miss a step: " + e.getMessage());
    }
    finally
    {
      lock(run.runId).unlock();
      if (stopped) Thread.currentThread().interrupt();
    }
  }

  // A step that a restart of the server cut off. True when it has changed the files: it then belongs to the run
  public static boolean settle(WebSession session, AgentRun run, Map<String, Object> step) throws Exception
  {
    if (!happened(session, step)) return false;
    after(session, run, new HashMap<>(step), false);
    return true;
  }

  private static String version(WebSession session, String path) throws Exception
  {
    PathMap map = new PathMap("x/" + path, session);
    return map.getProvider() == null ? null : map.getProvider().getVersion(map.getSuffix());
  }

  private static boolean isThere(WebSession session, Object path) throws Exception
  {
    PathMap map = new PathMap("x/" + path, session);
    return map.getProvider() != null && map.getProvider().exists(map.getSuffix());
  }

  private static boolean happened(WebSession session, Map<String, Object> step) throws Exception
  {
    switch (String.valueOf(step.get("kind")))
    {
      case "write":
        String now = version(session, String.valueOf(step.get("path")));
        return now != null && !now.equals(step.get("found"));
      case "delete": case "rmdir": return !isThere(session, step.get("path"));
      case "move": return isThere(session, step.get("to")) && !isThere(session, step.get("path"));
      case "copy": return isThere(session, step.get("to"));
      default: return isThere(session, step.get("path"));
    }
  }

  // The content a file had in version `old` is there again as version `now`: the other steps know it by that from here
  // on. The file is followed through the moves before and after
  private void carry(Map<String, Object> step, String before, String after, Object old, Object now)
  {
    if (old == null || now == null || old.equals(now)) return;
    int at = 0;
    while (at < steps.size() && steps.get(at) != step) at++;
    String path = before;
    for (int i = at - 1; path != null && i >= 0; i--) path = rename(steps.get(i), path, "to", "path", old, now);
    path = after;
    for (int i = at + 1; path != null && i < steps.size(); i++) path = rename(steps.get(i), path, "path", "to", old, now);
  }

  private static String rename(Map<String, Object> s, String path, String from, String to, Object old, Object now)
  {
    boolean move = "move".equals(s.get("kind")), own = path.equals(s.get("copy".equals(s.get("kind")) ? "to" : move ? from : "path"));
    if (own) for (String field : new String[] { "found", "after", "back" }) if (old.equals(s.get(field))) s.put(field, now);
    return move && FileNews.within(path, String.valueOf(s.get(from))) ? s.get(to) + path.substring(String.valueOf(s.get(from)).length()) : path;
  }

  // The run is over: its changes become a line in the chat, with the way back
  public static void finish(AgentRun run)
  {
    if (run.session == null) return;
    try
    {
      // Stopped in the middle of a tool: what that changed belongs to it
      for (int i = 0; i < 600 && run.toolsWorking.get() > 0; i++) Thread.sleep(100);
      RunUndo undo = load(run.issSubId, run.runId, false);
      if (undo == null || undo.steps.isEmpty()) return;
      Map<String, Object> entry = undo.entry(run.session.asHttpSession());
      if (run.includeHistory) AgentWorker.recordEntry(run.session.asHttpSession(), new HashMap<>(entry));
      entry.put("type", "run_changed");
      RunManager.emit(run.runId, entry, true);
    }
    catch (Exception e) { System.out.println("WARN: changes of run " + run.runId + " not shown: " + e.getMessage()); }
  }

  // The same for a run that a restart had interrupted and that is not resumed: only the user's own session is there
  public static void finishInterrupted(AgentRun run, WebSession http)
  {
    try
    {
      RunUndo undo = load(run.issSubId, run.runId, false);
      if (undo == null || undo.steps.isEmpty() || run.workingDir == null) return;
      RunSession session = new RunSession(run.runId, http);
      session.setAttribute("workingDirectory", run.workingDir);
      Map<String, Object> entry = undo.entry(session);
      AgentWorker.recordEntry(session, run.chatSessionId, new HashMap<>(entry));
      entry.put("type", "run_changed");
      RunManager.emit(run.runId, entry, true);
    }
    catch (Exception e) { System.out.println("WARN: changes of run " + run.runId + " not shown: " + e.getMessage()); }
  }

  private Map<String, Object> entry(WebSession session)
  {
    Map<String, Object> m = new HashMap<>();
    m.put("role", "changes");
    m.put("run", runId);
    m.put("files", files(session));
    m.put("commands", number("commands"));
    m.put("undone", "undone".equals(data.get("state")));
    m.put("time", System.currentTimeMillis());
    return m;
  }

  // What became of each file over the whole run: [{path, change}]
  private Object[] files(WebSession session)
  {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    for (Map<String, Object> s : steps)
    {
      String kind = String.valueOf(s.get("kind"));
      String path = String.valueOf(s.get("path"));
      Map<String, Object> known = out.remove(path);
      Map<String, Object> f = new HashMap<>();
      if ("move".equals(kind))
      {
        f.put("path", s.get("to"));
        f.put("change", known != null && "created".equals(known.get("change")) ? "created" : "moved");
        if ("moved".equals(f.get("change"))) f.put("from", known != null && known.get("from") != null ? known.get("from") : path);
      }
      else if ("copy".equals(kind))
      {
        if (known != null) out.put(path, known);
        f.put("path", s.get("to"));
        f.put("change", "created");
      }
      else if ("delete".equals(kind) || "rmdir".equals(kind))
      {
        // Made and deleted again by the same run: nothing remains to be told
        if (known != null && "created".equals(known.get("change"))) continue;
        f.put("path", path);
        f.put("change", "deleted");
      }
      else if (known != null && "moved".equals(known.get("change"))) f = known;
      else
      {
        f.put("path", path);
        f.put("change", "mkdir".equals(kind) || !Boolean.TRUE.equals(s.get("existed")) || known != null && "created".equals(known.get("change")) ? "created" : "changed");
      }
      out.put(String.valueOf(f.get("path")), f);
    }
    for (Map<String, Object> f : out.values())
    {
      f.put("name", AITools.resolveRelativePath(session, String.valueOf(f.get("path"))));
      if (f.get("from") != null) f.put("from", AITools.resolveRelativePath(session, String.valueOf(f.get("from"))));
    }
    return out.values().toArray();
  }

  // ---------- showing ----------

  // The first content of every file the run changed against what is there now; null without a record
  public static String diff(WebSession session, String user, String runId)
  {
    try
    {
      RunUndo undo = load(user, runId, false);
      return undo == null ? null : undo.diff(session);
    }
    catch (Exception e)
    {
      System.out.println("WARN: changes of run " + runId + " not readable: " + e.getMessage());
      return null;
    }
  }

  private String diff(WebSession session) throws Exception
  {
    // Final path -> number of the first content (null: the file is new)
    Map<String, Object> first = new LinkedHashMap<>();
    Set<String> gone = new LinkedHashSet<>();
    for (Map<String, Object> s : steps)
    {
      String kind = String.valueOf(s.get("kind")), path = String.valueOf(s.get("path")), to = String.valueOf(s.get("to"));
      if ("write".equals(kind))
      {
        gone.remove(path);
        if (!first.containsKey(path)) first.put(path, Boolean.TRUE.equals(s.get("lost")) ? Boolean.TRUE : s.get("before"));
      }
      else if ("copy".equals(kind)) first.put(to, null);
      else if ("delete".equals(kind))
      {
        if (first.containsKey(path) && first.get(path) == null) first.remove(path);
        else if (!first.containsKey(path)) first.put(path, s.get("before"));
        gone.add(path);
      }
      else if ("move".equals(kind)) for (String p : new ArrayList<>(first.keySet())) if (FileNews.within(p, path)) first.put(to + p.substring(path.length()), first.remove(p));
    }
    StringBuilder out = new StringBuilder();
    for (Map.Entry<String, Object> e : first.entrySet())
    {
      if (out.length() > MAX_DIFF) break;
      String name = AITools.resolveRelativePath(session, e.getKey());
      if (Boolean.TRUE.equals(e.getValue()))
      {
        out.append("--- ").append(name).append(": too large to compare\n");
        continue;
      }
      byte[] old = kept(e.getValue());
      TextFile before = old == null ? null : TextFile.decode(old);
      String now = null;
      boolean binary = old != null && before == null;
      PathMap map = new PathMap("x/" + e.getKey(), session);
      if (!gone.contains(e.getKey()) && map.getProvider() != null && map.getProvider().getVersion(map.getSuffix()) != null)
      {
        TextFile file = TextFile.read(map.getProvider(), map.getSuffix());
        if (file == null) binary = true;
        else now = file.text;
      }
      if (binary) out.append("--- ").append(name).append(": not a text file\n");
      else if (before != null || now != null) out.append(TextDiff.unified(name, before == null ? null : before.text, now));
    }
    return out.length() > MAX_DIFF ? out.substring(0, MAX_DIFF) + "\n[... more ...]" : out.toString();
  }

  public static Map<String, Object> summary(WebSession session, String user, String runId)
  {
    try
    {
      RunUndo undo = load(user, runId, false);
      return undo == null ? null : undo.entry(session);
    }
    catch (Exception e) { return null; }
  }

  // ---------- taking back, and putting back ----------

  // back: undo, else redo. force: files changed since are replaced as well
  public static void request(WebSocket socket, WebSession session, String runId, boolean back, boolean force)
  {
    String user = (String) session.getAttribute(Aether.SessionAccountID);
    Map<String, Object> answer = new HashMap<>();
    answer.put("type", "run_undone");
    answer.put("run", runId);
    List<Object> skipped = new ArrayList<>();
    try
    {
      AgentRun run = RunManager.getOwned(runId, user);
      if (run != null && run.isActive()) throw new Exception("The run is still working. Stop it first.");
      RunUndo undo;
      lock(runId).lock();
      try
      {
        undo = load(user, runId, false);
        if (undo == null) throw new Exception("What this run changed is no longer kept.");
        boolean left = false;
        for (Map<String, Object> step : undo.steps) if (back != Boolean.TRUE.equals(step.get("undone"))) left = true;
        if (!left) throw new Exception(back ? "The changes of this run are undone already." : "There is nothing to put back.");
        int done = undo.apply(session, back, force, skipped);
        // Nothing could be done: the state stays, so the user can try again or insist
        if (done > 0 || skipped.isEmpty()) undo.data.put("state", back ? "undone" : "done");
        undo.store();
        answer.put("count", done);
      }
      finally { lock(runId).unlock(); }
      TreeWatcher.refresh(session, (java.util.Collection<String>) null);
      answer.put("undone", "undone".equals(undo.data.get("state")));
      AgentWorker.markUndone(session, runId, "undone".equals(undo.data.get("state")));
    }
    catch (Exception e)
    {
      answer.put("problem", e.getMessage() == null ? e.toString() : e.getMessage());
    }
    answer.put("skipped", skipped);
    answer.put("back", back);
    String text = json.toJSON(answer);
    if (answer.containsKey("problem")) AetherWebSocket.sendRaw(socket, text);
    else for (WebSocket s : AetherWebSocket.socketsOfUser(user)) AetherWebSocket.sendRaw(s, text);
  }

  private int apply(WebSession session, boolean back, boolean force, List<Object> skipped)
  {
    List<Map<String, Object>> order = new ArrayList<>(steps);
    if (back) Collections.reverse(order);
    int done = 0;
    for (Map<String, Object> s : order)
    {
      // Only what is in place is taken back, and only what was taken back is put back
      if (back == Boolean.TRUE.equals(s.get("undone"))) continue;
      String path = String.valueOf(s.get("path"));
      try
      {
        if (back) undoStep(session, s, force);
        else redoStep(session, s, force);
        s.put("undone", back);
        done++;
      }
      catch (Exception e)
      {
        Map<String, Object> m = new HashMap<>();
        m.put("path", AITools.resolveRelativePath(session, "copy".equals(s.get("kind")) || back && "move".equals(s.get("kind")) ? String.valueOf(s.get("to")) : path));
        m.put("reason", e instanceof ChangedSince ? "changed since" : e.getMessage() == null ? e.toString() : e.getMessage());
        m.put("changed", e instanceof ChangedSince);
        skipped.add(m);
      }
    }
    return done;
  }

  private static class ChangedSince extends Exception
  {
    private static final long serialVersionUID = 1L;
  }

  private static PathMap place(WebSession session, Object path) throws Exception
  {
    PathMap map = new PathMap("x/" + path, session);
    if (map.getProvider() == null) throw new Exception("its storage is not connected");
    return map;
  }

  // Puts a content (null: no file) where another one is, which is kept under `keepAs`
  private void replace(WebSession session, Map<String, Object> s, String path, Object expected, byte[] content, Object contentWas, String keepAs, String versionAs, boolean force) throws Exception
  {
    PathMap map = place(session, path);
    FileProvider provider = map.getProvider();
    synchronized (TextFile.lock(provider, map.getSuffix()))
    {
      String now = provider.getVersion(map.getSuffix());
      if (!force && (now == null ? expected != null : !now.equals(expected))) throw new ChangedSince();
      if (now != null)
      {
        Long n = keep(read(provider, map.getSuffix()));
        if (n == null) throw new Exception("too large to be put aside");
        s.put(keepAs, n);
      }
      else s.remove(keepAs);
      if (content != null)
      {
        write(provider, map.getSuffix(), content);
        String made = provider.getVersion(map.getSuffix());
        carry(s, path, path, contentWas, made);
        if ("back".equals(versionAs) && contentWas != null) s.put("found", made);
        s.put(versionAs, made);
      }
      else
      {
        if (now != null) provider.delete(map.getSuffix(), false);
        s.remove(versionAs);
      }
    }
    if (content == null) FileNews.deleted(session, path);
    else FileNews.changed(session, path, "", null);
  }

  private void move(WebSession session, Map<String, Object> s, boolean back) throws Exception
  {
    String from = String.valueOf(s.get(back ? "to" : "path")), to = String.valueOf(s.get(back ? "path" : "to"));
    // Some storages give a moved file another version. What it was known by before counts, unless it was changed since
    String known = back ? "after" : "found", other = back ? "found" : "after";
    Object was = version(session, from);
    move(session, from, to);
    Object made = version(session, to);
    if (was == null || !was.equals(s.get(known))) return;
    carry(s, back ? to : null, back ? null : to, s.get(other), made);
    s.put(other, made);
  }

  private static void move(WebSession session, String from, String to) throws Exception
  {
    PathMap a = place(session, from), b = place(session, to);
    if (!a.getProvider().exists(a.getSuffix())) throw new ChangedSince();
    if (b.getProvider().exists(b.getSuffix())) throw new Exception("there is another file of that name now");
    a.getProvider().move(a.getSuffix(), b.getSuffix());
    FileNews.moved(session, from, to);
  }

  private static void folder(WebSession session, String path, boolean make) throws Exception
  {
    PathMap map = place(session, path);
    boolean there = map.getProvider().exists(map.getSuffix());
    if (make && !there) map.getProvider().mkdir(map.getSuffix());
    if (make || !there) return;
    if (!map.getProvider().listFiles(map.getSuffix()).isEmpty()) throw new Exception("the folder is not empty");
    map.getProvider().delete(map.getSuffix(), false);
    FileNews.deleted(session, path);
  }

  private void undoStep(WebSession session, Map<String, Object> s, boolean force) throws Exception
  {
    String path = String.valueOf(s.get("path"));
    switch (String.valueOf(s.get("kind")))
    {
      case "write": case "delete":
        if (Boolean.TRUE.equals(s.get("lost"))) throw new Exception("its old content was too large to be kept");
        byte[] old = kept(s.get("before"));
        if (old == null && Boolean.TRUE.equals(s.get("existed"))) throw new Exception("its old content is no longer kept");
        replace(session, s, path, "delete".equals(s.get("kind")) ? null : s.get("after"), old, s.get("found"), "redo", "back", force);
        break;
      case "copy":
        PathMap copy = place(session, s.get("to"));
        if (copy.getProvider().isDirectory(copy.getSuffix())) throw new Exception("a copied folder is not taken back");
        replace(session, s, String.valueOf(s.get("to")), s.get("after"), null, null, "redo", "back", force);
        break;
      case "move": move(session, s, true); break;
      case "mkdir": folder(session, path, false); break;
      case "rmdir": folder(session, path, true); break;
    }
  }

  private void redoStep(WebSession session, Map<String, Object> s, boolean force) throws Exception
  {
    String path = String.valueOf(s.get("path"));
    switch (String.valueOf(s.get("kind")))
    {
      case "write": case "copy":
        byte[] made = kept(s.get("redo"));
        if (made == null) throw new Exception("its content is no longer kept");
        replace(session, s, "copy".equals(s.get("kind")) ? String.valueOf(s.get("to")) : path, s.get("back"), made, s.get("after"), "before2", "after", force);
        break;
      case "delete": replace(session, s, path, s.get("back"), null, null, "before2", "after", force); break;
      case "move": move(session, s, false); break;
      case "mkdir": folder(session, path, true); break;
      case "rmdir": folder(session, path, false); break;
    }
  }
}
