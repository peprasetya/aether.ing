package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.LocalFileProvider;
import ing.aether.socket.AetherWebSocket;
import ing.aether.tools.JSON;
import ing.aether.tools.ai.AgentWorker;
import ing.aether.tools.ai.run.AgentRun;
import ing.aether.tools.ai.run.RunManager;
import ing.aether.tools.ai.run.RunSession;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;
import java.io.File;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * What the AI asks goes to the user's devices one after the other. The first may answer while the server is still
 * sending to the next one, over a bad connection: that answer counts like any other.
 */
public class ApprovalTests
{
  // Longer than any answer was once waited for
  private static final long SLOW_MS = 900;

  private static class Device extends WebSocket
  {
    final List<Map<String, Object>> got = new CopyOnWriteArrayList<>();
    private final String id;
    private final Consumer<Map<String, Object>> answer;
    private final long slow;
    private volatile boolean open = true;

    Device(String id, WebSession session, long slow, Consumer<Map<String, Object>> answer)
    {
      this.id = id;
      this.slow = slow;
      this.answer = answer;
      getUserProperties().put(AetherWebSocket.HTTP_SESSION, session);
      new AetherWebSocket().onOpen(this, "aetherui");
    }

    @Override public String getId() { return id; }
    @Override public boolean isOpen() { return open; }
    @Override public void close(int code, String reason) { open = false; }

    @Override
    @SuppressWarnings("unchecked")
    public void sendText(String text)
    {
      Map<String, Object> message;
      try { message = (Map<String, Object>) new JSON().parse(new JSON.ReaderSource(new StringReader(text))); }
      catch (Exception e) { throw new IllegalStateException(e); }
      got.add(message);
      if (!List.of("permission_request", "user_question", "plan_request").contains(message.get("type"))) return;
      // An answer comes in on another thread than the one that asks
      if (answer != null) new Thread(() -> answer.accept(message)).start();
      if (slow > 0) try { Thread.sleep(slow); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    List<Object> types()
    {
      List<Object> types = new ArrayList<>();
      for (Map<String, Object> m : got) if (!"run_update".equals(m.get("type"))) types.add(m.get("type"));
      return types;
    }
  }

  /** A run of a user with two devices that both show its chat, in a project on the disk. */
  private static class Scene implements AutoCloseable
  {
    final File box;
    final AgentRun run;
    final RunSession session;
    final Device computer, phone;
    final AtomicReference<Object> outcome = new AtomicReference<>();
    private final String user;

    @SuppressWarnings("unchecked")
    Scene(String name, Consumer<Map<String, Object>> answer) throws Exception
    {
      user = "unit|" + name;
      box = new File(Files.createTempDirectory("aether-approval").toFile(), "box");
      box.mkdirs();
      session = session("run-" + name);
      SessionTracker.setSessionData(session, new HashMap<>());
      SessionTracker.registerProvider(user, "Disk", new LocalFileProvider("unit@example.org", box.getParent(), "Disk"));
      run = new AgentRun("run-" + name, user, "unit@example.org", "Disk/box", System.currentTimeMillis());
      run.chatSessionId = "chat";
      Field runs = RunManager.class.getDeclaredField("runs");
      runs.setAccessible(true);
      ((Map<String, AgentRun>) runs.get(null)).put(run.runId, run);
      computer = new Device("computer-" + name, session("computer-" + name), 0, answer);
      phone = new Device("phone-" + name, session("phone-" + name), SLOW_MS, null);
    }

    private RunSession session(String id)
    {
      RunSession s = new RunSession(id, null);
      s.setAttribute(Aether.SessionAccountID, user);
      s.setAttribute(Aether.SessionEmail, "unit@example.org");
      s.setAttribute("workingDirectory", "Disk/box");
      s.setAttribute("currentChatSessionId", "chat");
      return s;
    }

    /** One tool call of the AI. It must come to an end: a lost answer would leave it waiting for good. */
    Thread call(String tool, Map<String, Object> args) throws Exception
    {
      return call(tool, args, List.of(tool));
    }

    // given: the tools of the agent
    Thread call(String tool, Map<String, Object> args, List<String> given) throws Exception
    {
      Method single = AgentWorker.class.getDeclaredMethod("executeSingleTool", WebSession.class, String.class, List.class, String.class, Map.class, String.class, String.class, String.class, boolean.class, int.class, List.class);
      single.setAccessible(true);
      List<Map<String, Object>> history = new ArrayList<>();
      return start(() ->
      {
        single.invoke(null, session, run.runId, history, tool, args, "call-1", "none", null, false, 0, given);
        return new JSON().toJSON(history);
      });
    }

    Thread start(java.util.concurrent.Callable<Object> work)
    {
      Thread t = new Thread(() ->
      {
        try { outcome.set(work.call()); } catch (Exception e) { outcome.set(e); }
      });
      t.setDaemon(true);
      t.start();
      return t;
    }

    void ends(Thread t) throws Exception
    {
      t.join(SLOW_MS + 6000);
      check(!t.isAlive(), "the call goes on after the answer");
    }

    // The run works again, and every device was told once that the question is answered, after it was asked
    void settled(String question)
    {
      same(run.state, AgentRun.WORKING, "the run is not waiting any more");
      check(run.pendingRequest == null, "and has no question open");
      for (Device d : List.of(computer, phone))
      {
        List<Object> types = d.types();
        same(types.stream().filter("approval_resolved"::equals).count(), 1L, d.getId() + " heard once that it is answered");
        check(types.indexOf(question) >= 0 && types.indexOf(question) < types.indexOf("approval_resolved"), d.getId() + " heard it in order: " + types);
      }
    }

    @Override
    public void close()
    {
      computer.close(0, null);
      phone.close(0, null);
    }
  }

  public static void anApprovalWhileOtherDevicesAreStillToldCounts() throws Exception
  {
    List<Boolean> accepted = new CopyOnWriteArrayList<>();
    try (Scene s = new Scene("approve", m ->
    {
      accepted.add(AgentWorker.handlePermission("run-approve", (String) m.get("requestId"), true, null, false));
      accepted.add(AgentWorker.handlePermission("run-approve", (String) m.get("requestId"), false, "too late", false));
    }))
    {
      s.ends(s.call("createFile", new HashMap<>(Map.of("path", "a.txt", "content", "made"))));
      same(new ArrayList<>(accepted), List.of(true, false), "the first answer counts, the second does not");
      check(new File(s.box, "a.txt").exists(), "the file is made: " + s.outcome.get());
      same(Files.readString(new File(s.box, "a.txt").toPath()), "made", "with its text");
      s.settled("permission_request");
    }
  }

  private static String number(Device d, String type, int which)
  {
    return (String) d.got.stream().filter(m -> type.equals(m.get("type"))).skip(which).findFirst().get().get("requestId");
  }

  private static void asked(Device d, String type, int times) throws Exception
  {
    for (long end = System.currentTimeMillis() + 6000; d.types().stream().filter(type::equals).count() < times; Thread.sleep(20)) check(System.currentTimeMillis() < end, "not asked: " + d.types());
  }

  // The second half of a double click, or another device that is late: the next question stays open
  public static void anAnswerCountsForItsOwnQuestionOnly() throws Exception
  {
    try (Scene s = new Scene("own", null))
    {
      File file = new File(s.box, "keep.txt");
      Files.writeString(file.toPath(), "mine");
      Thread t = s.call("createFile", new HashMap<>(Map.of("path", "a.txt", "content", "made")));
      asked(s.phone, "permission_request", 1);
      String first = number(s.phone, "permission_request", 0);
      check(first != null && AgentWorker.handlePermission("run-own", first, true, null, true), "the first question is answered");
      s.ends(t);

      t = s.call("deleteFile", new HashMap<>(Map.of("path", "keep.txt")));
      asked(s.phone, "permission_request", 2);
      String second = number(s.phone, "permission_request", 1);
      check(second != null && !second.equals(first), "each question has its own number");
      for (String wrong : new String[] { first, "", null }) check(!AgentWorker.handlePermission("run-own", wrong, true, null, true), "counted for the next question: " + wrong);
      Thread.sleep(SLOW_MS + 200);
      check(t.isAlive() && file.exists() && s.run.pendingRequest != null, "the second question is still open");
      check(AgentWorker.handlePermission("run-own", second, false, null, false), "and can be answered");
      s.ends(t);
      check(file.exists(), "the answer to it was no");

      Object[] answers = { new HashMap<>(Map.of("question", "Which colour?", "answer", "blue")) };
      t = s.call("askUser", new HashMap<>(Map.of("questions", new Object[] { new HashMap<>(Map.of("question", "Which colour?")) })));
      asked(s.phone, "user_question", 1);
      check(!AgentWorker.handleQuestionAnswers("run-own", second, answers) && !AgentWorker.handleQuestionAnswers("run-own", null, answers), "neither for a question in words");
      check(AgentWorker.handleQuestionAnswers("run-own", number(s.phone, "user_question", 0), answers), "its own number does");
      s.ends(t);
    }
  }

  // A model can name any tool, also one it was never told about
  public static void aToolTheAgentDoesNotHaveIsRefused() throws Exception
  {
    try (Scene s = new Scene("given", m -> AgentWorker.handlePermission("run-given", (String) m.get("requestId"), true, null, false)))
    {
      for (String tool : List.of("createFile", "finish", "runCommand", "mcp__docs__write", ""))
      {
        s.ends(s.call(tool, new HashMap<>(Map.of("path", "a.txt", "content", "made", "command", "true")), List.of("readFile", "askUser")));
        check(String.valueOf(s.outcome.get()).contains("You have no tool") && String.valueOf(s.outcome.get()).contains("readFile, askUser"), tool + ": " + s.outcome.get());
      }
      check(!new File(s.box, "a.txt").exists() && !s.run.finished, "nothing happened");
      check(!s.computer.types().contains("permission_request"), "and nobody was asked");
    }
  }

  public static void aRefusalWhileOtherDevicesAreStillToldCounts() throws Exception
  {
    try (Scene s = new Scene("refuse", m -> AgentWorker.handlePermission("run-refuse", (String) m.get("requestId"), false, "not this one", false)))
    {
      s.ends(s.call("createFile", new HashMap<>(Map.of("path", "a.txt", "content", "made"))));
      check(!new File(s.box, "a.txt").exists(), "nothing is made");
      s.settled("permission_request");
    }
  }

  public static void anAnswerWhileOtherDevicesAreStillToldCounts() throws Exception
  {
    Object[] answers = { new HashMap<>(Map.of("question", "Which colour?", "answer", "blue")) };
    try (Scene s = new Scene("question", m -> AgentWorker.handleQuestionAnswers("run-question", (String) m.get("requestId"), answers)))
    {
      s.ends(s.call("askUser", new HashMap<>(Map.of("questions", new Object[] { new HashMap<>(Map.of("question", "Which colour?")) }))));
      check(String.valueOf(s.outcome.get()).contains("blue"), "the AI gets the answer: " + s.outcome.get());
      s.settled("user_question");
    }
  }

  public static void aDecisionWhileOtherDevicesAreStillToldCounts() throws Exception
  {
    try (Scene s = new Scene("decide", m -> RunManager.resolveDecision("run-decide", (String) m.get("requestId"), new HashMap<>(Map.of("approved", true)), "unit|decide")))
    {
      s.ends(s.start(() -> RunManager.awaitDecision(s.run, new HashMap<>(Map.of("type", "plan_request")))));
      same(String.valueOf(s.outcome.get()), "{approved=true}", "the decision");
      s.settled("plan_request");
    }
  }

  // Stop is no answer, but it ends the wait as well, and no device goes on offering an answer
  public static void stoppingEndsTheWait() throws Exception
  {
    try (Scene s = new Scene("stop", null))
    {
      Thread t = s.call("createFile", new HashMap<>(Map.of("path", "a.txt", "content", "made")));
      while (!s.phone.types().contains("permission_request")) Thread.sleep(20);
      Thread.sleep(SLOW_MS + 200);
      RunManager.cancel(s.run);
      s.ends(t);
      check(!new File(s.box, "a.txt").exists(), "nothing is made");
      same(s.run.state, AgentRun.CANCELLED, "the run");
      for (Device d : List.of(s.computer, s.phone)) check(d.got.stream().anyMatch(m -> "approval_resolved".equals(m.get("type")) && Boolean.TRUE.equals(m.get("stopped")) && "permission".equals(m.get("kind"))), d.getId() + " closes its card: " + d.types());
      check(!AgentWorker.handlePermission("run-stop", number(s.phone, "permission_request", 0), true, null, false), "an answer that comes now finds no question");
    }
  }
}
