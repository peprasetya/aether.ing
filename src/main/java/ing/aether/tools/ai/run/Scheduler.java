package ing.aether.tools.ai.run;

import java.io.File;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.UserSettings;
import ing.aether.tools.JSON;
import ing.aether.tools.VibedCrypto;
import ing.aether.tools.ai.AgentWorker;

/**
 * AI runs that start by themselves at set times. What to do (the text, agent, project and times) is a setting of the
 * user and lies in their aether.ing.setting.json; this server keeps only whom to wake and when, sealed in
 * aether.schedules.vibed, because nobody may be signed in at that moment. Each run gets a chat of its own in the
 * project, behaves like one started by hand, and asks before it changes files unless the schedule allows that.
 */
public class Scheduler
{
  // The "browser tab" a scheduled run was started from
  public static final String CLIENT = "schedule";
  private static final String FILE = "aether.schedules.vibed";
  private static final String AAD = "aether-schedules";
  private static final long TICK_SECONDS = 20;
  // The server was off or Drive did not answer: a time missed by less than this is made up for, once
  private static final long LATE_MILLIS = 12L * 3600 * 1000;
  private static final long RETRY_MILLIS = 5L * 60 * 1000;
  // What "may change files" covers. Deleting and running commands still ask
  private static final Set<String> EDITS = Set.of("writeFile", "patchFile", "createFile", "mkdir", "renameFile", "moveFile", "copyFile");
  private static final JSON json = new JSON();
  // {user, email, login, id, next}
  private static final List<Map<String, Object>> wakes = new ArrayList<>();
  private static ScheduledExecutorService clock;

  @SuppressWarnings("unchecked")
  public static synchronized void start()
  {
    if (clock != null || !VibedCrypto.isReady()) return;
    wakes.clear();
    try
    {
      String text = VibedCrypto.readSealedFile(new File(VibedCrypto.dataDir(), FILE), VibedCrypto.serverKey("schedules-v1"), AAD);
      Object kept = text == null ? null : json.parse(new JSON.ReaderSource(new java.io.StringReader(text)));
      if (kept instanceof Object[]) for (Object o : (Object[]) kept) wakes.add((Map<String, Object>) o);
    }
    catch (Exception e) { System.out.println("WARN: schedules not readable: " + e.getMessage()); }
    clock = Executors.newSingleThreadScheduledExecutor(r ->
    {
      Thread t = new Thread(r, "aether-schedules");
      t.setDaemon(true);
      return t;
    });
    clock.scheduleWithFixedDelay(Scheduler::tick, 5, TICK_SECONDS, TimeUnit.SECONDS);
  }

  public static synchronized void stop()
  {
    if (clock != null) clock.shutdownNow();
    clock = null;
  }

  // The settings file travels with the user; only the server a schedule was made on runs it
  public static String serverId()
  {
    try { return VibedCrypto.userFileBase("aether-server").substring(0, 12); } catch (Exception e) { return ""; }
  }

  // ---------- times ----------

  // days: "daily", "weekdays" or one of MONDAY..SUNDAY; time "07:30"; zone as the browser names it
  public static long next(Map<String, Object> schedule, long after)
  {
    ZoneId zone = zone(schedule.get("zone"));
    LocalTime time = LocalTime.parse(String.valueOf(schedule.get("time")));
    String days = String.valueOf(schedule.get("days"));
    ZonedDateTime at = Instant.ofEpochMilli(after).atZone(zone);
    for (int i = 0; i < 9; i++)
    {
      ZonedDateTime candidate = at.toLocalDate().plusDays(i).atTime(time).atZone(zone);
      DayOfWeek day = candidate.getDayOfWeek();
      boolean fits = "daily".equals(days) || "weekdays".equals(days) && day.getValue() <= 5 || day.name().equals(days);
      if (fits && candidate.toInstant().toEpochMilli() > after) return candidate.toInstant().toEpochMilli();
    }
    throw new IllegalArgumentException("no such day: " + days);
  }

  private static ZoneId zone(Object name)
  {
    try { return ZoneId.of(String.valueOf(name)); } catch (Exception e) { return ZoneId.systemDefault(); }
  }

  // ---------- the list of whom to wake ----------

  private static long millis(Object o)
  {
    return o instanceof Number ? ((Number) o).longValue() : 0;
  }

  // The user's schedules have changed, or were just read from the settings: the list follows them
  public static synchronized void sync(String user, String email, String login)
  {
    List<Map<String, Object>> before = new ArrayList<>();
    for (Map<String, Object> w : wakes) if (user.equals(w.get("user"))) before.add(w);
    List<Map<String, Object>> now = new ArrayList<>();
    for (Map<String, Object> s : UserSettings.getSchedules(user))
    {
      if (Boolean.FALSE.equals(s.get("enabled")) || !serverId().equals(s.get("server")) || s.get("id") == null) continue;
      Map<String, Object> wake = null;
      String plan = s.get("days") + " " + s.get("time") + " " + s.get("zone");
      for (Map<String, Object> w : before) if (s.get("id").equals(w.get("id")) && plan.equals(w.get("plan"))) wake = w;
      if (wake == null)
      {
        wake = new HashMap<>();
        wake.put("id", s.get("id"));
        wake.put("plan", plan);
        try { wake.put("next", next(s, System.currentTimeMillis())); } catch (Exception e) { continue; }
      }
      wake.put("user", user);
      wake.put("email", email);
      if (login != null) wake.put("login", login);
      now.add(wake);
    }
    if (json.toJSON(before).equals(json.toJSON(now))) return;
    wakes.removeAll(before);
    wakes.addAll(now);
    save();
  }

  private static void save()
  {
    try { VibedCrypto.writeSealedFile(new File(VibedCrypto.dataDir(), FILE), VibedCrypto.serverKey("schedules-v1"), AAD, json.toJSON(wakes)); }
    catch (Exception e) { System.out.println("WARN: schedules not saved: " + e.getMessage()); }
  }

  public static synchronized long nextOf(String user, String id)
  {
    for (Map<String, Object> w : wakes) if (user.equals(w.get("user")) && id.equals(w.get("id"))) return millis(w.get("next"));
    return 0;
  }

  private static void tick()
  {
    List<Map<String, Object>> due = new ArrayList<>();
    long now = System.currentTimeMillis();
    synchronized (Scheduler.class)
    {
      for (Map<String, Object> w : wakes) if (millis(w.get("next")) <= now) due.add(new HashMap<>(w));
      // Moved on at once, so a run that takes long to start is not started again at the next tick
      for (Map<String, Object> w : wakes) if (millis(w.get("next")) <= now)
      {
        // When it was really due: the retries must end some time
        if (millis(w.get("due")) == 0) w.put("due", w.get("next"));
        w.put("next", now + RETRY_MILLIS);
      }
      if (!due.isEmpty()) save();
    }
    for (Map<String, Object> w : due) RunManager.AI_EXECUTOR.submit(() -> wake(w));
  }

  private static void wake(Map<String, Object> w)
  {
    String user = String.valueOf(w.get("user")), id = String.valueOf(w.get("id"));
    RunSession session = session(user, (String) w.get("email"), (String) w.get("login"));
    try
    {
      // Nothing is done for somebody who may no longer sign in. The schedule stays, in case they may again
      if (!Aether.isAllowed((String) w.get("email")))
      {
        skip(user, id, null);
        return;
      }
      SessionTracker.sessionCheck(session);
      List<Map<String, Object>> all = UserSettings.getSchedules(user);
      if (!UserSettings.isLoaded(user))
      {
        // Tried again in RETRY_MILLIS, but not for ever
        if (System.currentTimeMillis() - dueAt(w) > LATE_MILLIS) skip(user, id, null);
        return;
      }
      Map<String, Object> schedule = null;
      for (Map<String, Object> s : all) if (id.equals(s.get("id"))) schedule = s;
      if (schedule == null || Boolean.FALSE.equals(schedule.get("enabled")) || !serverId().equals(schedule.get("server")))
      {
        sync(user, (String) w.get("email"), (String) w.get("login"));
        return;
      }
      if (System.currentTimeMillis() - dueAt(w) <= LATE_MILLIS) run(session, user, schedule);
      skip(user, id, schedule);
    }
    catch (Throwable e)
    {
      System.out.println("WARN: schedule " + id + " not run: " + e);
      if (!(e instanceof Exception) || e instanceof RuntimeException) e.printStackTrace(System.out);
      // A storage that did not answer may do so in RETRY_MILLIS; everything else will be the same then
      if (!(e instanceof NoAnswer) || System.currentTimeMillis() - dueAt(w) > LATE_MILLIS) skip(user, id, null);
    }
    finally { SessionTracker.sessionDestroyed(session); }
  }

  private static class NoAnswer extends Exception
  {
    private static final long serialVersionUID = 1L;

    NoAnswer(String message)
    {
      super(message);
    }
  }

  private static long dueAt(Map<String, Object> w)
  {
    return millis(w.get("due")) > 0 ? millis(w.get("due")) : millis(w.get("next"));
  }

  // On to the next regular time
  private static synchronized void skip(String user, String id, Map<String, Object> schedule)
  {
    for (Map<String, Object> w : wakes)
    {
      if (!user.equals(w.get("user")) || !id.equals(w.get("id"))) continue;
      w.remove("due");
      String[] plan = String.valueOf(w.get("plan")).split(" ", 3);
      try { w.put("next", next(schedule != null ? schedule : Map.of("days", plan[0], "time", plan[1], "zone", plan[2]), System.currentTimeMillis())); }
      catch (Exception e) { w.put("next", Long.MAX_VALUE); }
    }
    save();
  }

  private static RunSession session(String user, String email, String login)
  {
    RunSession session = new RunSession("schedule-" + UUID.randomUUID(), null);
    session.setAttribute(Aether.SessionAccountID, user);
    session.setAttribute(Aether.SessionEmail, email);
    session.setAttribute(Aether.SessionLoginProvider, login);
    return session;
  }

  // Starts it now; the run's id, or null when it could not start
  public static String run(ing.aether.web.WebSession session, String user, Map<String, Object> schedule) throws Exception
  {
    RunSession own = session instanceof RunSession ? (RunSession) session : new RunSession("schedule-" + UUID.randomUUID(), session);
    String chat = UUID.randomUUID().toString();
    for (String stale : new String[] { "chatHistory", "todoList", "lastFilePath", "bufferedContent", "bufferedPath" }) own.removeAttribute(stale);
    own.setAttribute("workingDirectory", schedule.get("workingDir"));
    own.setAttribute("currentChatSessionId", chat);
    boolean there;
    try { there = ing.aether.tools.ai.AITools.isThere(own, (String) schedule.get("workingDir")); }
    catch (Exception e) { throw new NoAnswer(schedule.get("workingDir") + " cannot be reached now: " + e.getMessage()); }
    if (!there) throw new Exception("the project folder " + schedule.get("workingDir") + " is not there");
    String when = new java.text.SimpleDateFormat("d MMM, HH:mm").format(new java.util.Date());
    AgentWorker.addChat(own, chat, "⏰ " + schedule.get("name") + " · " + when);
    Map<String, Object> data = new HashMap<>();
    data.put("message", schedule.get("prompt"));
    data.put("agent_id", schedule.get("agent"));
    data.put("model_id", schedule.get("model"));
    data.put("thinking_mode", schedule.get("thinking"));
    // Nobody is there to approve a plan
    data.put("plan_gate", Boolean.FALSE);
    String runId = RunManager.handleChat(own, CLIENT, data, null, Boolean.TRUE.equals(schedule.get("edits")) ? EDITS : null);
    if (runId != null) UserSettings.noteScheduleRun(user, String.valueOf(schedule.get("id")), runId);
    return runId;
  }
}
