package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.LocalFileProvider;
import ing.aether.socket.AetherWebSocket;
import ing.aether.tools.JSON;
import ing.aether.tools.VibedCrypto;
import ing.aether.tools.ai.AITools;
import ing.aether.tools.ai.AgentWorker;
import ing.aether.tools.ai.run.AgentRun;
import ing.aether.tools.ai.run.RunManager;
import ing.aether.tools.ai.run.RunPolicy;
import ing.aether.tools.ai.run.RunSession;
import ing.aether.tools.ai.run.RunUndo;
import ing.aether.web.WebSocket;
import java.io.File;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

/** What the tools of the AI may do without a question, what they give the model, and how their changes are taken back. */
public class ToolTests
{
  private static RunSession session(String id, String user, Path root)
  {
    RunSession s = new RunSession(id, null);
    s.setAttribute(Aether.SessionAccountID, user);
    s.setAttribute(Aether.SessionEmail, "unit@example.org");
    s.setAttribute("workingDirectory", "Disk/box");
    SessionTracker.setSessionData(s, new HashMap<>());
    SessionTracker.registerProvider(user, "Disk", new LocalFileProvider("unit@example.org", root.toString(), "Disk"));
    return s;
  }

  @SuppressWarnings("unchecked")
  private static AgentRun run(RunSession s, String id, String user) throws Exception
  {
    AgentRun run = new AgentRun(id, user, "unit@example.org", "Disk/box", System.currentTimeMillis());
    java.lang.reflect.Field runs = RunManager.class.getDeclaredField("runs");
    runs.setAccessible(true);
    ((Map<String, AgentRun>) runs.get(null)).put(id, run);
    return run;
  }

  // "Always allow for this run" is about the project. What leaves it, or makes git start a program, is asked about
  public static void allowedForTheRunMeansInTheProject() throws Exception
  {
    Path root = StorageTests.linked();
    String user = "unit|policy";
    RunSession s = session("run-policy", user, root);
    AgentRun run = run(s, "run-policy", user);
    Object[][] cases = {
      { "writeFile", "notes.md", null, null, "allow" },
      { "writeFile", "sub/new folder/notes.md", null, null, "allow" },
      { "writeFile", "folder/deep/kept.txt", null, null, "ask" },
      { "writeFile", "folder/new.txt", null, null, "ask" },
      { "writeFile", "sub/folder/deep/new.txt", null, null, "ask" },
      { "writeFile", ".git/config", null, null, "ask" },
      { "writeFile", "Disk/other/deep/kept.txt", null, null, "ask" },
      { "copyFile", "sub/real/a.txt", "destination", "sub/real/b.txt", "allow" },
      { "copyFile", "sub/real/a.txt", "destination", "Disk/other/a.txt", "ask" },
      { "copyFile", "sub/real/a.txt", "destination", ".git/hooks/pre-commit", "ask" },
      { "moveFile", "sub/real/a.txt", "destination", "folder/a.txt", "ask" },
      { "renameFile", "sub", "new_name", "sub2", "allow" },
      { "renameFile", "sub", "new_name", ".git", "ask" },
    };
    for (Object[] c : cases)
    {
      Map<String, Object> args = new HashMap<>(Map.of("path", c[1]));
      if (c[2] != null) args.put((String) c[2], c[3]);
      same(RunPolicy.decide(s, (String) c[0], (String) c[1], args), "ask", c[0] + " " + c[1] + " before anything was allowed");
      run.alwaysAllow.add((String) c[0]);
      same(RunPolicy.decide(s, (String) c[0], (String) c[1], args), c[4], c[0] + " " + c[1] + (c[3] == null ? "" : " to " + c[3]));
      run.alwaysAllow.clear();
    }
  }

  public static void aLongFileIsReadInParts() throws Exception
  {
    StringBuilder all = new StringBuilder();
    for (int i = 0; i < 5000; i++) all.append("line ").append(i).append('\n');
    String text = all.toString();
    same(AITools.part("short\n", null, 100), "short\n", "a short one is given as it is");
    StringBuilder read = new StringBuilder();
    Integer offset = null;
    for (int i = 0; i < 100; i++)
    {
      String part = AITools.part(text, offset, 8000);
      String head = part.substring(0, part.indexOf('\n'));
      String body = part.substring(part.indexOf('\n') + 1);
      check(body.length() <= 8000 && body.endsWith("\n"), "whole lines, and no more than fits");
      read.append(body);
      if (!head.contains("offset")) break;
      offset = Integer.valueOf(head.replaceAll(".*offset (\\d+).*", "$1"));
    }
    same(read.toString(), text, "the parts are the whole");
    check(AITools.part(text, 1 << 30, 100).contains("of " + text.length()), "beyond the end");
  }

  // A pattern that a machine would think about for years ends, and so does Stop
  public static void aSearchComesToAnEnd() throws Exception
  {
    Path root = Files.createTempDirectory("aether-grep");
    Files.createDirectories(root.resolve("box"));
    Files.write(root.resolve("box/a.txt"), ("a".repeat(3000) + "\nneedle here\n").getBytes());
    RunSession s = session("run-grep", "unit|grep", root);
    check(AITools.grepSearch(s, "Disk/box", "needle").toString().contains("needle here"), "an ordinary one finds");
    Object[] end = { null };
    Thread t = new Thread(() ->
    {
      try { end[0] = AITools.grepSearch(s, "Disk/box", "(a+)+(b|a+)+$x"); } catch (Throwable e) { end[0] = e; }
    });
    t.setDaemon(true);
    t.start();
    Thread.sleep(700);
    t.interrupt();
    t.join(5000);
    check(!t.isAlive(), "Stop ends it");
  }

  @SuppressWarnings("unchecked")
  private static Object hidden(Class<?> type, String name, Object... args) throws Exception
  {
    for (Method m : type.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length)
    {
      m.setAccessible(true);
      return m.invoke(null, args);
    }
    throw new NoSuchMethodException(name);
  }

  private static Map<String, Object> message(String role, Object... more)
  {
    Map<String, Object> m = new HashMap<>(Map.of("role", role, "content", "x"));
    for (int i = 0; i < more.length; i += 2) m.put((String) more[i], more[i + 1]);
    return m;
  }

  public static void everyCallHasItsAnswer() throws Exception
  {
    List<Map<String, Object>> calls = new ArrayList<>(List.of(new HashMap<>(Map.of("id", "1")), new HashMap<>(Map.of("id", "2"))));
    List<Map<String, Object>> chat = new ArrayList<>(List.of(message("user"), message("assistant", "tool_calls", calls), message("tool", "tool_call_id", "1"), message("user"), message("tool", "tool_call_id", "9")));
    hidden(AgentWorker.class, "completeToolCalls", chat);
    List<String> is = new ArrayList<>();
    for (Map<String, Object> m : chat) is.add(m.get("role") + (m.get("tool_call_id") == null ? "" : ":" + m.get("tool_call_id")));
    same(is.toString(), "[user, assistant, tool:1, tool:2, user, user]", "one answer was missing, one had no call");
  }

  // Some servers leave out the number of a call, some give each one the number 0
  @SuppressWarnings("unchecked")
  public static void piecesOfCallsFindTheirCall() throws Exception
  {
    Object[][] streams = {
      { "0|a|one", "0||", "1|b|two", "1||" },
      { "|a|one", "||", "|b|two", "||" },
      { "||one", "||", "||two", "||" },
      { "0|a|one", "0|a|", "0|b|two", "0|b|" },
    };
    for (Object[] stream : streams)
    {
      LinkedHashMap<String, Map<String, Object>> calls = new LinkedHashMap<>();
      for (Object piece : stream)
      {
        String[] p = ((String) piece).split("\\|", -1);
        Map<String, Object> fragment = new HashMap<>(), function = new HashMap<>();
        if (!p[0].isEmpty()) fragment.put("index", Long.valueOf(p[0]));
        if (!p[1].isEmpty()) fragment.put("id", p[1]);
        if (!p[2].isEmpty()) function.put("name", p[2]);
        fragment.put("function", function);
        Map<String, Object> call = (Map<String, Object>) hidden(AgentWorker.class, "callOf", calls, fragment);
        if (!p[1].isEmpty()) call.put("id", p[1]);
        if (!p[2].isEmpty()) call.put("name", p[2]);
        call.merge("pieces", 1, (a, b) -> (Integer) a + (Integer) b);
      }
      StringBuilder is = new StringBuilder();
      for (Map<String, Object> call : calls.values()) is.append(call.get("name")).append(call.get("pieces")).append(' ');
      same(is.toString(), "one2 two2 ", Arrays.toString(stream));
    }
  }

  // The kept contents lie in the folder the program was started in: a program of its own, in a folder of its own
  public static void changesAreTakenBackAsFarAsTheyAreTheRuns() throws Exception
  {
    Path folder = Files.createTempDirectory("aether-undo");
    StringBuilder path = new StringBuilder();
    for (String part : System.getProperty("java.class.path").split(File.pathSeparator)) if (!part.isEmpty()) path.append(new File(part).getAbsolutePath()).append(File.pathSeparator);
    Process p = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/java").getPath(), "-cp", path.toString(), Undo.class.getName()).directory(folder.toFile()).redirectErrorStream(true).start();
    String said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    check(p.waitFor() == 0 && said.contains("ALL RIGHT"), said);
  }

  public static class Undo
  {
    static final Path ROOT = new File("files").toPath().toAbsolutePath();
    static RunSession s;
    static final List<Map<String, Object>> got = new ArrayList<>();
    static final WebSocket page = new WebSocket()
    {
      @Override public String getId() { return "page"; }
      @Override public boolean isOpen() { return true; }
      @Override public void close(int code, String reason) {}
      @Override @SuppressWarnings("unchecked") public void sendText(String text)
      {
        try { got.add((Map<String, Object>) new JSON().parse(new JSON.ReaderSource(new StringReader(text)))); }
        catch (Exception e) { throw new IllegalStateException(e); }
      }
    };

    interface Step { void run() throws Exception; }

    static void tool(AgentRun run, String name, Map<String, Object> args, Step work, boolean worked) throws Exception
    {
      Map<String, Object> step = RunUndo.before(s, run, name, args);
      work.run();
      RunUndo.after(s, run, step, worked);
    }

    static void write(AgentRun run, String path, String text) throws Exception
    {
      tool(run, "writeFile", Map.of("path", path), () -> AITools.writeFile(s, path, text), true);
    }

    static AgentRun start() throws Exception
    {
      return ToolTests.run(s, UUID.randomUUID().toString(), "unit|undo");
    }

    static Map<String, Object> undo(AgentRun run, boolean back)
    {
      run.state = AgentRun.COMPLETED;
      got.clear();
      RunUndo.request(page, s, run.runId, back, false);
      for (Map<String, Object> m : got) if ("run_undone".equals(m.get("type"))) return m;
      throw new AssertionError("no answer: " + got);
    }

    static String text(String path) throws Exception
    {
      Path p = ROOT.resolve("box/" + path);
      return Files.exists(p) ? new String(Files.readAllBytes(p)) : null;
    }

    static void put(String path, String text) throws Exception
    {
      Files.write(ROOT.resolve("box/" + path), text.getBytes());
    }

    public static void main(String[] args) throws Exception
    {
      java.io.PrintStream console = System.out;
      try
      {
        VibedCrypto.init(new SecretKeySpec(new byte[32], "AES"), "salt");
        Files.createDirectories(ROOT.resolve("box"));
        s = session("page", "unit|undo", ROOT);
        page.getUserProperties().put(AetherWebSocket.HTTP_SESSION, s);
        new AetherWebSocket().onOpen(page, "aetherui");

        put("a.txt", "0");
        put("b.txt", "0");
        AgentRun run = start();
        write(run, "a.txt", "1");
        write(run, "b.txt", "1");
        write(run, "a.txt", "2");
        Map<String, Object> answer = undo(run, true);
        same(text("a.txt") + text("b.txt"), "00", "a file changed twice, another in between: " + answer);
        check(undo(run, true).containsKey("problem"), "undone once is undone");
        undo(run, false);
        same(text("a.txt") + text("b.txt"), "21", "put back");
        check(undo(run, false).containsKey("problem"), "put back once is there");
        undo(run, true);
        same(text("a.txt") + text("b.txt"), "00", "and undone again");

        run = start();
        write(run, "a.txt", "1");
        put("a.txt", "1 and my words");
        write(run, "a.txt", "2");
        answer = undo(run, true);
        same(text("a.txt"), "1 and my words", "what the user wrote in between stays: " + answer);

        put("a.txt", "0");
        run = start();
        tool(run, "writeFile", Map.of("path", "a.txt"), () -> put("a.txt", "written, then stopped"), false);
        undo(run, true);
        same(text("a.txt"), "0", "a call that was stopped after it had written");
        run = start();
        tool(run, "writeFile", Map.of("path", "a.txt"), () -> {}, false);
        check(undo(run, true).containsKey("problem"), "one that changed nothing leaves nothing");
        console.println("ALL RIGHT");
        System.exit(0);
      }
      catch (Throwable e)
      {
        e.printStackTrace(console);
        System.exit(1);
      }
    }
  }
}
