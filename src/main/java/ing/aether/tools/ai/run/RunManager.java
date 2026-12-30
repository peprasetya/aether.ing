package ing.aether.tools.ai.run;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

import javax.crypto.SecretKey;

import ing.aether.tools.JSON;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.Agent;
import ing.aether.socket.AetherWebSocket;
import ing.aether.tools.VibedCrypto;
import ing.aether.tools.ai.AgentWorker;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;

// Owns every agent run: start, steer, cancel, resume, decisions, the encrypted event log, fan-out of run
// events to all devices of the owner, replay for devices that attach mid-run, and the crash registry that
// lets runs interrupted by a restart be resumed.
public class RunManager
{
  // Virtual threads on the Java 21+ runtime (a parked approval then costs no platform thread); the build
  // targets an older release, so they are looked up reflectively with a cached pool as fallback
  public static final ExecutorService AI_EXECUTOR = newExecutor();
  private static final JSON json = new JSON();
  // Set for good when this webapp stops: threads ending late must not change what shutdown saved
  private static volatile boolean shuttingDown = false;
  // The runs' records are as the next start shall find them
  private static volatile boolean closed = false;
  // How long a tool at work may take to end when the server stops
  private static final long SHUTDOWN_GRACE_MS = 5000;
  // A run goes on so long after the start: the storages and the logins are there then
  private static final long COMEBACK_AFTER_MS = 2000;
  private static final long COMEBACK_RETRY_MS = 10000;
  private static final long COMEBACK_RETRY_MAX_MS = 5L * 60 * 1000;
  // Storages or the model server away for longer: the user decides
  private static final long COMEBACK_LIMIT_MS = 12L * 3600 * 1000;
  // A run that ends the server each time must not do so for ever
  private static final int COMEBACKS = 3;
  private static final long COMEBACKS_WITHIN_MS = 15L * 60 * 1000;

  private static final Map<String, AgentRun> runs = new ConcurrentHashMap<>();
  private static final Map<String, BlockingQueue<Map<String, Object>>> decisionQueues = new ConcurrentHashMap<>();
  private static final Map<String, List<Map<String, Object>>> userIndexCache = new ConcurrentHashMap<>();
  // One start at a time for each user: two would work on the same chat and write over each other's text
  private static final Map<String, Object> starting = new ConcurrentHashMap<>();
  private static final Object INDEX_LOCK = new Object();
  private static final ScheduledExecutorService housekeeping = Executors.newSingleThreadScheduledExecutor(r ->
  {
    Thread t = new Thread(r, "run-housekeeping");
    t.setDaemon(true);
    return t;
  });

  // Live-only: progress lines and the hardware monitor are worthless on replay
  private static final Set<String> EPHEMERAL = Set.of("chat_status", "tool_progress", "monitor");
  // Full-state snapshots: sent live to viewers, never logged (replaying a stale snapshot would overwrite newer state)
  private static final Set<String> SNAPSHOT = Set.of("chat_history_update", "todo_update", "session_list_update", "ai_config_update");
  // Events that put the run into WAITING_INPUT until the user answers on any device
  private static final Set<String> WAITING = Set.of("permission_request", "user_question", "plan_request", "budget_request", "human_gate", "pause_request");

  private static final long EVICT_AFTER_MS = 30L * 60 * 1000;
  private static final long LOG_RETENTION_MS = 30L * 24 * 3600 * 1000;
  private static final int INDEX_SIZE = 30;
  // Remembered at a socket: the run whose state it was given last
  private static final String HAS_RUN = "aether.has-run";
  private static final String REGISTRY_FILE = "aether.runs.vibed";
  private static volatile boolean initialized = false;

  public static ExecutorService newExecutor()
  {
    // Before Java 24 a virtual thread that waits inside "synchronized" keeps a processor's thread to itself (see HttpServer)
    try
    {
      if (Runtime.version().feature() < 24) throw new ReflectiveOperationException("too early");
      return (ExecutorService) Executors.class.getMethod("newVirtualThreadPerTaskExecutor").invoke(null);
    }
    catch (Exception e)
    {
      return Executors.newCachedThreadPool(r ->
      {
        Thread t = new Thread(r, "ai-run");
        t.setDaemon(true);
        return t;
      });
    }
  }

  // ===== lifecycle =====

  public static synchronized void init()
  {
    if (initialized) return;
    initialized = true;
    loadRegistry();
    for (AgentRun run : runs.values()) if (run.comingBack) comeBack(run, COMEBACK_AFTER_MS, System.currentTimeMillis());
    housekeeping.scheduleWithFixedDelay(RunManager::housekeep, 10, 10, TimeUnit.MINUTES);
  }

  public static void shutdown()
  {
    shuttingDown = true;
    // A tool at work may end what it does, so that its answer is not lost. No step begins any more (AgentWorker.isStopped)
    List<AgentRun> ending = new ArrayList<>();
    for (AgentRun run : runs.values()) if (run.toolsWorking.get() > 0 && !AgentRun.WAITING_INPUT.equals(run.state)) ending.add(run);
    for (long until = System.currentTimeMillis() + SHUTDOWN_GRACE_MS; !ending.isEmpty() && System.currentTimeMillis() < until;)
    {
      ending.removeIf(run -> !AgentWorker.hasLiveThread(run.runId));
      try { Thread.sleep(20); } catch (InterruptedException e) { break; }
    }
    for (AgentRun run : runs.values()) RunRecord.write(run, false);
    closed = true;
    List<AgentRun> parked = new ArrayList<>();
    for (AgentRun run : runs.values())
    {
      if (!run.isActive()) continue;
      parked.add(run);
      run.state = AgentRun.PARKED;
      run.stopReason = "interrupted";
      if (run.log != null)
      {
        run.log.append(Map.of("type", "run_state", "state", AgentRun.PARKED, "stopReason", "interrupted"), true);
        run.log.close();
      }
    }
    persistRegistry();
    housekeeping.shutdownNow();
    // A hot redeploy keeps this JVM: without this the old classes' threads work on unseen, with no providers left, on
    // the GPU too, and whatever they make is lost. The run comes back parked and can be resumed
    for (AgentRun run : parked)
    {
      try { AgentWorker.interruptProcessing(run.runId); }
      catch (Exception e) { System.out.println("WARN: run " + run.runId + " not stopped: " + e.getMessage()); }
    }
    AI_EXECUTOR.shutdownNow();
  }

  // Nothing new is begun while the server stops
  public static boolean isShuttingDown()
  {
    return shuttingDown;
  }

  // Called at every step: from here the run could go on after a restart
  public static void keep(String runId)
  {
    keep(runId, false);
  }

  // forced: also after a power cut
  public static void keep(String runId, boolean forced)
  {
    AgentRun run = get(runId);
    if (run != null && !closed) RunRecord.write(run, forced);
  }

  public static WebSession getRunSession(String runId)
  {
    AgentRun run = runId != null ? runs.get(runId) : null;
    return run != null && run.session != null ? run.session.asHttpSession() : null;
  }

  public static boolean isRun(String id)
  {
    return id != null && runs.containsKey(id);
  }

  public static AgentRun get(String runId)
  {
    return runId != null ? runs.get(runId) : null;
  }

  public static AgentRun getOwned(String runId, String issSubId)
  {
    AgentRun run = get(runId);
    if (run == null || issSubId == null || !issSubId.equals(run.issSubId)) return null;
    return run;
  }

  // The run that is currently working on this exact chat of this project, if any
  public static AgentRun activeRunFor(String issSubId, String wd, String chatId)
  {
    if (issSubId == null || chatId == null) return null;
    for (AgentRun r : runs.values())
    {
      if (!r.isActive() || !issSubId.equals(r.issSubId) || !chatId.equals(r.chatSessionId)) continue;
      if (wd == null || wd.equals(r.workingDir)) return r;
    }
    return null;
  }

  public static AgentRun activeRunForSession(WebSession http)
  {
    if (http == null) return null;
    try
    {
      return activeRunFor((String) http.getAttribute(Aether.SessionAccountID), (String) http.getAttribute("workingDirectory"), (String) http.getAttribute("currentChatSessionId"));
    }
    catch (IllegalStateException e) { return null; }
  }

  public static boolean hasActiveRunInWd(String issSubId, String wd)
  {
    for (AgentRun r : runs.values()) if (r.isActive() && Objects.equals(issSubId, r.issSubId) && Objects.equals(wd, r.workingDir)) return true;
    return false;
  }

  // Whether a run of the user has its project in this folder (the folder itself or one below it)
  public static boolean worksIn(String issSubId, String folder)
  {
    for (AgentRun r : runs.values()) if (r.isActive() && Objects.equals(issSubId, r.issSubId) && r.workingDir != null && ing.aether.data.FileNews.within(r.workingDir, folder)) return true;
    return false;
  }

  // Live history list of a chat that a run is working on: switching to that chat must show the same list
  public static List<Map<String, Object>> liveHistory(String issSubId, String wd, String chatId)
  {
    AgentRun run = activeRunFor(issSubId, wd, chatId);
    if (run == null || run.session == null) return null;
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> h = (List<Map<String, Object>>) run.session.getAttribute("chatHistory");
    return h;
  }

  // ===== starting runs and steering =====

  // Entry point for a "chat" message: a new run, or a steer into the run already working on this chat
  public static void handleChat(WebSession http, String clientId, Map<String, Object> data, List<String> contextFiles)
  {
    handleChat(http, clientId, data, contextFiles, null);
  }

  // allowed: tools the user has allowed for this run beforehand (a schedule). The id of the new run, null for a steer
  @SuppressWarnings("unchecked")
  public static String handleChat(WebSession http, String clientId, Map<String, Object> data, List<String> contextFiles, Set<String> allowed)
  {
    String issSubId = (String) http.getAttribute(Aether.SessionAccountID);
    if (issSubId == null)
    {
      AetherWebSocket.notify(http.getId(), "Please sign in to use the AI assistant.");
      return null;
    }
    String wd = (String) http.getAttribute("workingDirectory");
    String chatId = (String) http.getAttribute("currentChatSessionId");
    // A brand-new project has no chat yet: fix its id now so the run and this browser agree on it
    if (chatId == null)
    {
      chatId = UUID.randomUUID().toString();
      http.setAttribute("currentChatSessionId", chatId);
    }
    String msg = (String) data.get("message");
    String mode = "interrupt".equals(data.get("steer_mode")) ? "interrupt" : "queued";

    // Pictures pasted into the message: files of the project by now (sendPictures in scriptlib.js)
    List<String> pictures = new ArrayList<>();
    if (data.get("pictures") instanceof Object[]) for (Object p : (Object[]) data.get("pictures")) if (p instanceof String && ing.aether.tools.ai.ImageWorker.isImagePath((String) p)) pictures.add((String) p);

    // The run of this chat has not gone on yet since a restart: the message is for it
    for (AgentRun r : runs.values()) if (r.comingBack && r.includeHistory && AgentRun.PARKED.equals(r.state) && issSubId.equals(r.issSubId) && chatId.equals(r.chatSessionId) && Objects.equals(wd, r.workingDir))
    {
      steer(r, msg, "queued", clientId);
      comeBack(r, 0, System.currentTimeMillis());
      return null;
    }

    AgentRun active = activeRunFor(issSubId, wd, chatId);
    if (active != null && isStalled(active))
    {
      setState(active, AgentRun.FAILED, "stalled: the run stopped without finishing");
      active = null;
    }
    if (active != null)
    {
      if (!active.includeHistory)
      {
        AetherWebSocket.notify(http.getId(), "A command is still running in this chat. Wait for it or stop it first.");
        return null;
      }
      // The pictures of a turn are fixed when it starts: a later one is named, so the AI can look at it itself
      String said = msg;
      for (String p : pictures) said = (said == null ? "" : said) + "\n[Picture attached: " + ing.aether.tools.ai.AITools.resolveRelativePath(http, p) + "]";
      steer(active, said, mode, clientId);
      return null;
    }

    // Image agents: the image model and pane settings travel with every message; the run snapshots them
    Object imageModel = data.get("image_model_id");
    if (imageModel instanceof String && !((String) imageModel).isEmpty()) http.setAttribute("imageModel", imageModel);
    if (data.get("image_params") instanceof Map) http.setAttribute("imageParams", data.get("image_params"));
    // Video and 3D agents: the model of that kind and the pane's generated settings form
    if (data.get("video_model_id") instanceof String && !((String) data.get("video_model_id")).isEmpty()) http.setAttribute("videoModel", data.get("video_model_id"));
    if (data.get("model3d_model_id") instanceof String && !((String) data.get("model3d_model_id")).isEmpty()) http.setAttribute("model3dModel", data.get("model3d_model_id"));
    if (data.get("video_params") instanceof Map) http.setAttribute("videoParams", data.get("video_params"));
    if (data.get("model3d_params") instanceof Map) http.setAttribute("model3dParams", data.get("model3d_params"));
    // Audio agents: the speech model and the pane's voice, language and format
    if (data.get("audio_model_id") instanceof String && !((String) data.get("audio_model_id")).isEmpty()) http.setAttribute("audioModel", data.get("audio_model_id"));
    if (data.get("audio_params") instanceof Map) http.setAttribute("audioParams", data.get("audio_params"));
    // The character picked in the chat pane; every message restates it, so an empty value is the narrator
    if (data.get("character") instanceof String && !((String) data.get("character")).trim().isEmpty()) http.setAttribute("turnCharacter", ((String) data.get("character")).trim());
    else http.removeAttribute("turnCharacter");

    String agentRef = (String) data.get("agent_id");
    String modelId = (String) data.get("model_id");
    String thinking = (String) data.get("thinking_mode");

    AgentRun run = null;
    synchronized (starting.computeIfAbsent(issSubId, k -> new Object()))
    {
      if (activeRunFor(issSubId, wd, chatId) == null) run = newRun(http, issSubId, wd, chatId);
    }
    // Another message was quicker: this one goes to its run
    if (run == null) return handleChat(http, clientId, data, contextFiles, allowed);
    if (allowed != null) run.alwaysAllow.addAll(allowed);
    run.agentId = agentRef;
    run.model = modelId;
    run.thinkingMode = thinking;
    run.originClientId = clientId;
    run.objective = msg != null ? (msg.length() > 200 ? msg.substring(0, 200) + "…" : msg) : "";
    run.planGate = Boolean.TRUE.equals(data.get("plan_gate")) || "true".equals(String.valueOf(data.get("plan_gate")));
    if (data.get("reviewer_model") instanceof String && !((String) data.get("reviewer_model")).isEmpty()) run.reviewerModel = (String) data.get("reviewer_model");
    applyAgentDefaults(run, agentRef, data.containsKey("plan_gate"));
    if (run.reviewerModel == null)
    {
      Agent agent = AgentWorker.findAgent(agentRef);
      if (agent != null) run.reviewerModel = agent.getReviewerModel();
    }

    run.session.setAttribute("turnPictures", pictures);
    Map<String, Object> said = userMessage(msg, clientId, false);
    if (!pictures.isEmpty()) said.put("pictures", pictures.toArray());
    emit(run.runId, said, true);
    emit(run.runId, Map.of("type", "chat_status", "stage", "accepted", "text", "Request accepted"), false);
    broadcastRunUpdate(run);
    persistRegistry();

    // The file a text goes into that is written into the editor
    if (data.get("open_file") instanceof String) run.session.setAttribute("insertInto", data.get("open_file"));
    String refused = refusedModel(run);
    if (refused != null)
    {
      emit(run.runId, Map.of("type", "chat_error", "error", "The model \"" + refused + "\" is not available to you. Choose another one."), true);
      return run.runId;
    }

    final String sel = (String) data.get("selected_text");
    final String term = (String) data.get("terminal_output");
    Map<String, Object> request = new HashMap<>();
    if (msg != null) request.put("message", msg);
    if (sel != null) request.put("selected", sel);
    if (term != null) request.put("terminal", term);
    if (contextFiles != null) request.put("files", contextFiles.toArray());
    run.request = request;
    keep(run.runId);
    final WebSession rs = run.session.asHttpSession();
    final String runId = run.runId;
    AI_EXECUTOR.submit(() ->
    {
      try { AgentWorker.process(rs, agentRef, modelId, thinking, contextFiles, msg, sel, term); }
      catch (Throwable e)
      {
        e.printStackTrace();
        emit(runId, Map.of("type", "chat_error", "error", "Error: " + e.getMessage()), true);
      }
    });
    return runId;
  }

  // The page offers only the models the administrator allows, but a message can name any
  private static String refusedModel(AgentRun run)
  {
    boolean admin = Boolean.TRUE.equals(run.session.getAttribute(Aether.SessionAdmin));
    for (Object model : new Object[] { run.model, run.reviewerModel, run.session.getAttribute("imageModel"), run.session.getAttribute("videoModel"), run.session.getAttribute("model3dModel"), run.session.getAttribute("audioModel") }) if (model instanceof String && !ing.aether.tools.ai.LlmProviders.isAllowed((String) model, admin)) return (String) model;
    return null;
  }

  private static AgentRun newRun(WebSession http, String issSubId, String wd, String chatId)
  {
    String runId = UUID.randomUUID().toString();
    AgentRun run = new AgentRun(runId, issSubId, (String) http.getAttribute(Aether.SessionEmail), wd, System.currentTimeMillis());
    run.chatSessionId = chatId;
    try { run.log = RunEventLog.open(issSubId, runId); }
    catch (Exception e)
    {
      System.out.println("WARN: run log unavailable, run is not crash-safe: " + e.getMessage());
      run.log = null;
    }
    attachSession(run, http);
    runs.put(runId, run);
    SessionTracker.pinUser(issSubId);
    run.pinned = true;
    if (run.log != null) run.log.append(Map.of("type", "run_created", "chatSessionId", chatId, "workingDir", String.valueOf(wd)), true);
    return run;
  }

  // Detached session + history list that knows its log position; shared with the browsers viewing the chat
  @SuppressWarnings("unchecked")
  private static void attachSession(AgentRun run, WebSession http)
  {
    RunSession rs = new RunSession(run.runId, http);
    List<Map<String, Object>> h = (List<Map<String, Object>>) http.getAttribute("chatHistory");
    rs.setAttribute("currentChatSessionId", run.chatSessionId);
    rs.setAttribute("chatHistory", new AgentRun.RunHistory(run, h != null ? h : new ArrayList<>()));
    run.session = rs;
  }

  private static void applyAgentDefaults(AgentRun run, String agentRef, boolean planGateChosen)
  {
    Agent agent = AgentWorker.findAgent(agentRef);
    run.roundLimit = AgentWorker.MAX_ROUNDS;
    if (agent == null) return;
    if (agent.getBehavior() != null) run.behavior = agent.getBehavior();
    if (agent.getBudget() != null)
    {
      Object mc = agent.getBudget().get("modelCalls");
      if (mc instanceof Number) run.roundLimit = ((Number) mc).intValue();
      Object cont = agent.getBudget().get("continuations");
      if (cont instanceof Number) run.maxContinuations = ((Number) cont).intValue();
    }
    // A command without chatlog runs on an ephemeral turn list: it cannot take steers
    run.includeHistory = agent.isChatlogCommand(agentRef != null && agentRef.contains(":") ? agentRef.substring(agentRef.indexOf(':') + 1) : "default");
    // The agent's plan-gate default applies only when the user did not choose per run
    if (agent.getPlanGate() != null && !planGateChosen && run.isAutonomous()) run.planGate = agent.getPlanGate();
  }

  private static Map<String, Object> userMessage(String text, String clientId, boolean steer)
  {
    Map<String, Object> m = new HashMap<>();
    m.put("type", "user_message");
    m.put("content", text != null ? text : "");
    m.put("time", System.currentTimeMillis());
    m.put("steer", steer);
    if (clientId != null) m.put("origin", clientId);
    return m;
  }

  // Queued steers are drained at the next round boundary (never between tool calls of one batch, which
  // would break the assistant/tool pairing); "interrupt" also aborts the current model stream
  public static void steer(AgentRun run, String text, String mode, String clientId)
  {
    if (text == null || text.trim().isEmpty()) return;
    AgentRun.Steer steer = new AgentRun.Steer(text, mode, clientId);
    synchronized (run.record)
    {
      run.steers.add(steer);
      if (run.session == null) RunRecord.addSteer(run, steer);
      else keep(run.runId);
    }
    emit(run.runId, userMessage(text, clientId, true), true);
    emit(run.runId, Map.of("type", "chat_status", "stage", "steer", "text", "interrupt".equals(mode) ? "Interrupting to apply your message…" : "Your message will be applied after the current step"), false);
    if ("interrupt".equals(mode))
    {
      run.interruptRequested = true;
      AgentWorker.abortStream(run.runId);
    }
  }

  // Round boundary hook (called on the run's thread before each model call): pause, then steers
  public static int drainSteers(String runId, List<Map<String, Object>> history) throws InterruptedException
  {
    AgentRun run = runs.get(runId);
    if (run == null) return 0;
    if (run.pauseRequested)
    {
      Map<String, Object> req = new HashMap<>();
      req.put("type", "pause_request");
      req.put("message", "Paused by you. The run waits here until you resume it.");
      awaitDecision(run, req);
      run.pauseRequested = false;
    }
    run.interruptRequested = false;
    int count = 0;
    for (AgentRun.Steer s; (s = run.steers.poll()) != null;)
    {
      Map<String, Object> m = new HashMap<>();
      m.put("role", "user");
      m.put("content", s.text);
      m.put("steer", true);
      m.put("time", s.time);
      history.add(m);
      count++;
    }
    if (count > 0) emit(runId, Map.of("type", "steer_applied", "count", count), true);
    return count;
  }

  public static boolean hasPendingSteers(String runId)
  {
    AgentRun run = runs.get(runId);
    return run != null && !run.steers.isEmpty();
  }

  public static boolean consumeInterrupt(String runId)
  {
    AgentRun run = runs.get(runId);
    if (run == null || !run.interruptRequested) return false;
    run.interruptRequested = false;
    return true;
  }

  // A delegated worker sees the user's new instructions too; the manager still gets them afterwards
  public static void forwardSteersToSub(String runId, List<Map<String, Object>> subHistory)
  {
    AgentRun run = runs.get(runId);
    if (run == null) return;
    for (AgentRun.Steer s : run.steers)
    {
      if (s.forwardedToSub) continue;
      s.forwardedToSub = true;
      Map<String, Object> m = new HashMap<>();
      m.put("role", "user");
      m.put("content", "[New message from the user while you work on this delegated task — take it into account]\n" + s.text);
      subHistory.add(m);
    }
  }

  public static void cancel(AgentRun run)
  {
    if (run == null || run.isTerminal()) return;
    boolean wasParked = AgentRun.PARKED.equals(run.state);
    run.comingBack = false;
    run.steers.clear();
    setState(run, AgentRun.CANCELLED, "stopped by user");
    if (!wasParked) AgentWorker.interruptProcessing(run.runId);
    for (String key : new ArrayList<>(decisionQueues.keySet())) if (key.startsWith(run.runId + "|")) decisionQueues.remove(key);
  }

  // The lists of who may sign in have changed: the AI stops working for whoever is on none any more
  public static void cancelRefused()
  {
    for (AgentRun run : runs.values()) if (run.isActive() && !Aether.isAllowed(run.email)) cancel(run);
  }

  public static void pause(AgentRun run)
  {
    if (run == null || !run.isActive()) return;
    run.pauseRequested = true;
    keep(run.runId);
  }

  // Continue a run interrupted by a server restart on the same chat and log
  public static boolean resume(String runId, WebSession http)
  {
    String issSubId = (String) http.getAttribute(Aether.SessionAccountID);
    AgentRun run = getOwned(runId, issSubId);
    if (run == null || !AgentRun.PARKED.equals(run.state)) return false;
    if (RunRecord.isThere(run))
    {
      run.byHand = true;
      run.comingBack = true;
      broadcastRunUpdate(run);
      comeBack(run, 0, System.currentTimeMillis());
      return true;
    }
    // Interrupted under a version that kept no record
    if (run.workingDir != null && !run.workingDir.equals(http.getAttribute("workingDirectory")))
    {
      AetherWebSocket.notify(http.getId(), "Open the project " + run.workingDir + " first to resume this run.");
      return false;
    }
    if (!run.chatSessionId.equals(http.getAttribute("currentChatSessionId"))) AgentWorker.switchSession(http, run.chatSessionId);
    synchronized (starting.computeIfAbsent(issSubId, k -> new Object()))
    {
      if (!AgentRun.PARKED.equals(run.state)) return true;
      if (activeRunFor(issSubId, run.workingDir, run.chatSessionId) != null)
      {
        AetherWebSocket.notify(http.getId(), "The AI is working on another message in this chat. Resume when that is done.");
        return true;
      }
      try { run.log = RunEventLog.open(run.issSubId, run.runId); } catch (Exception e) { run.log = null; }
      attachSession(run, http);
      run.stopReason = null;
      SessionTracker.pinUser(run.issSubId);
      run.pinned = true;
      setState(run, AgentRun.WORKING, null);
    }
    String msg = "▶️ Resume: the server restarted while you were working on this task. Re-check the todo list and the files to find the current state, then continue with the remaining work.";
    emit(run.runId, userMessage(msg, null, false), true);
    final WebSession rs = run.session.asHttpSession();
    AI_EXECUTOR.submit(() ->
    {
      try { AgentWorker.process(rs, run.agentId, run.model, run.thinkingMode, null, msg, null, null); }
      catch (Throwable e) { emit(run.runId, Map.of("type", "chat_error", "error", "Error: " + e.getMessage()), true); }
    });
    return true;
  }

  // ===== going on after a restart =====

  // Why a run cannot go on yet. It is tried again
  private static class NotYet extends Exception
  {
    private static final long serialVersionUID = 1L;

    NotYet(String message)
    {
      super(message);
    }
  }

  private static void comeBack(AgentRun run, long delay, long since)
  {
    final Object attempt = new Object();
    run.attempt = attempt;
    try { housekeeping.schedule(() -> AI_EXECUTOR.submit(() -> { if (run.attempt == attempt) goOn(run, delay, since); }), delay, TimeUnit.MILLISECONDS); }
    catch (RejectedExecutionException e) {} // the server stops again
  }

  private static void goOn(AgentRun run, long delay, long since)
  {
    if (shuttingDown || !run.comingBack || !run.goingOn.compareAndSet(false, true)) return;
    // Nobody may be signed in: the user's storages come back through a session of its own, as for a schedule
    RunSession visitor = null;
    try
    {
      Map<String, Object> kept = RunRecord.read(run);
      if (kept == null) throw new Exception("what it needs for that is not there any more");
      if (!Aether.isAllowed(run.email)) { cancel(run); return; }
      visitor = new RunSession("comeback-" + UUID.randomUUID(), null);
      RunRecord.attributes(visitor, kept);
      SessionTracker.sessionCheck(visitor);
      if (run.workingDir != null)
      {
        boolean there;
        try { there = ing.aether.tools.ai.AITools.isThere(visitor, run.workingDir); }
        catch (Exception e) { throw new NotYet(run.workingDir + " cannot be reached: " + e.getMessage()); }
        if (!there) throw new Exception("the project folder " + run.workingDir + " is not there");
      }
      if (!ing.aether.tools.ai.LlmProviders.answers(run.model)) throw new NotYet("the model server does not answer");
      begin(run, kept, visitor);
    }
    catch (NotYet e)
    {
      if (System.currentTimeMillis() - since > COMEBACK_LIMIT_MS) giveUp(run, e.getMessage());
      else
      {
        System.out.println("RunManager: run " + run.runId + " waits to go on: " + e.getMessage());
        run.goingOn.set(false);
        comeBack(run, Math.min(COMEBACK_RETRY_MAX_MS, Math.max(COMEBACK_RETRY_MS, 2 * delay)), since);
      }
    }
    catch (Throwable e)
    {
      if (!(e instanceof Exception) || e instanceof RuntimeException) e.printStackTrace(System.out);
      giveUp(run, e.getMessage() == null ? e.toString() : e.getMessage());
    }
    finally
    {
      if (visitor != null) SessionTracker.sessionDestroyed(visitor);
      run.goingOn.set(false);
    }
  }

  // The button is left: the user can try it again, or let it be
  private static void giveUp(AgentRun run, String why)
  {
    if (shuttingDown) return;
    run.comingBack = false;
    System.out.println("WARN: run " + run.runId + " does not go on after the restart: " + why);
    broadcastRunUpdate(run);
    Map<String, Object> evt = new HashMap<>();
    evt.put("type", "notify");
    evt.put("text", "A task of the AI could not go on after the restart of the server: " + why);
    deliver(run, evt, true);
    notifyAway(run);
  }

  private static void begin(AgentRun run, Map<String, Object> kept, WebSession visitor) throws Exception
  {
    List<Map<String, Object>> history = RunRecord.history(kept);
    // Somebody went on with this chat while the run was parked: it hears of that, and starts from its request again
    boolean later = false;
    if (run.includeHistory && run.workingDir != null)
    {
      List<Map<String, Object>> saved = AgentWorker.savedHistory(visitor, run.chatSessionId);
      later = saved != null && lastTime(saved) > lastTime(history);
      if (later) history = saved;
    }
    Map<?, ?> asked = kept.get("asked") instanceof Map ? (Map<?, ?>) kept.get("asked") : null;
    synchronized (starting.computeIfAbsent(run.issSubId, k -> new Object()))
    {
      if (!AgentRun.PARKED.equals(run.state)) return;
      if (activeRunFor(run.issSubId, run.workingDir, run.chatSessionId) != null) throw new NotYet("the AI works on another message in this chat");
      try { run.log = RunEventLog.open(run.issSubId, run.runId); } catch (Exception e) { run.log = null; }
      synchronized (run.record)
      {
        // Read again: a message may have come meanwhile
        kept = RunRecord.read(run);
        if (kept == null) throw new Exception("what it needs for that is not there any more");
        RunRecord.restore(run, kept);
        if (run.byHand) run.comebacks.clear();
        else run.comebacks.add(System.currentTimeMillis());
        run.byHand = false;
        RunSession rs = new RunSession(run.runId, null);
        RunRecord.attributes(rs, kept);
        run.historySeq = run.log != null ? run.log.headSeq() : 0;
        if (run.includeHistory) rs.setAttribute("chatHistory", new AgentRun.RunHistory(run, history));
        else
        {
          run.ownHistory = new CopyOnWriteArrayList<>(history);
          List<Map<String, Object>> chat = run.workingDir == null ? null : AgentWorker.savedHistory(visitor, run.chatSessionId);
          rs.setAttribute("chatHistory", new CopyOnWriteArrayList<>(chat == null ? new ArrayList<>() : chat));
        }
        // A text that was being written into the editor is there as far as it came, and is continued. Any other answer
        // that was cut off begins again
        if (!"plaintext".equals(AgentWorker.responseOf(run.agentId))) run.drawFrom = run.historySeq;
        run.session = rs;
      }
      run.comingBack = false;
      run.again = run.begun && !later;
      SessionTracker.pinUser(run.issSubId);
      run.pinned = true;
      setState(run, AgentRun.WORKING, null);
    }
    System.out.println("RunManager: run " + run.runId + " goes on after the restart");
    // A question that was open is asked again, with another number: its old card can go
    if (asked != null) closeCard(run, Map.of("type", asked.get("type"), "requestId", asked.get("requestId")));
    // Messages that wait: the chat is drawn anew without them, also where they were written
    if (run.drawFrom > 0) for (AgentRun.Steer s : run.steers)
    {
      Map<String, Object> waiting = new HashMap<>(userMessage(s.text, null, true));
      waiting.put("origin", "");
      emit(run.runId, waiting, true);
    }
    if (run.drawFrom > 0) for (WebSocket s : AetherWebSocket.socketsOfUser(run.issSubId)) if (views(AetherWebSocket.httpSessionOf(s), run)) snapshot(s, run);
    emit(run.runId, Map.of("type", "chat_status", "stage", "preparing", "text", "The server was restarted. The AI goes on…"), false);
    String refused = refusedModel(run);
    if (refused != null)
    {
      emit(run.runId, Map.of("type", "chat_error", "error", "The model \"" + refused + "\" is not available to you any more."), true);
      return;
    }
    Map<String, Object> request = run.request;
    List<String> files = null;
    if (request.get("files") instanceof Object[])
    {
      files = new ArrayList<>();
      for (Object f : (Object[]) request.get("files")) files.add(String.valueOf(f));
    }
    String msg = (String) request.get("message");
    if (later) msg = "▶️ The server was restarted while you were working on this earlier task. Look at the todo list and the files to find out what is done, then go on with the rest of it:\n\n" + msg;
    try { AgentWorker.process(run.session.asHttpSession(), run.agentId, run.model, run.thinkingMode, files, msg, (String) request.get("selected"), (String) request.get("terminal")); }
    catch (Throwable e)
    {
      e.printStackTrace();
      emit(run.runId, Map.of("type", "chat_error", "error", "Error: " + e.getMessage()), true);
    }
  }

  // Of the last entry that belongs to the conversation
  private static long lastTime(List<Map<String, Object>> history)
  {
    long last = 0;
    for (Map<String, Object> m : history) if (!"changes".equals(m.get("role")) && !"command".equals(m.get("role"))) last = Math.max(last, asLong(m.get("time")));
    return last;
  }

  // What a run has written into the editor so far, also before a restart
  public static String writtenSoFar(String runId)
  {
    AgentRun run = get(runId);
    StringBuilder text = new StringBuilder();
    if (run != null && run.log != null) for (Map<String, Object> e : run.log.read(0)) if ("plaintext".equals(e.get("type"))) text.append(e.get("content"));
    return text.toString();
  }

  public static void dismiss(AgentRun run, WebSession http)
  {
    if (run == null) return;
    run.comingBack = false;
    if (run.isActive()) cancel(run);
    else if (AgentRun.PARKED.equals(run.state))
    {
      setState(run, AgentRun.CANCELLED, "dismissed");
      // Interrupted by a restart: what it had changed until then gets its line in the chat now, with the way back
      if (run.session == null && http != null) AI_EXECUTOR.submit(() -> RunUndo.finishInterrupted(run, http));
    }
  }

  // ===== decisions (plan gate, budget, human gate, pause) =====

  // Blocks the run's virtual thread until any of the owner's devices answers; survives disconnects
  public static Map<String, Object> awaitDecision(AgentRun run, Map<String, Object> request) throws InterruptedException
  {
    String requestId = UUID.randomUUID().toString();
    request.put("requestId", requestId);
    // Holds the answer when it comes before this thread gets to wait for it (see AgentWorker.OpenQuestion)
    BlockingQueue<Map<String, Object>> q = new ArrayBlockingQueue<>(1);
    decisionQueues.put(run.runId + "|" + requestId, q);
    emit(run.runId, request, true);
    try
    {
      Map<String, Object> answer = q.take();
      emit(run.runId, Map.of("type", "approval_resolved", "requestId", requestId), true);
      return answer;
    }
    finally { decisionQueues.remove(run.runId + "|" + requestId); }
  }

  public static boolean resolveDecision(String runId, String requestId, Map<String, Object> answer, String issSubId)
  {
    AgentRun run = getOwned(runId, issSubId);
    if (run == null || requestId == null) return false;
    BlockingQueue<Map<String, Object>> q = decisionQueues.remove(runId + "|" + requestId);
    return q != null && q.offer(answer);
  }

  // ===== event routing =====

  // Every AetherWebSocket.sendToSession(runId, ...) lands here: log it, update run state, fan it out
  @SuppressWarnings("unchecked")
  public static boolean emit(String runId, Object data, boolean buffer)
  {
    AgentRun run = runs.get(runId);
    if (run == null || shuttingDown || !(data instanceof Map)) return false;
    Map<String, Object> evt = new HashMap<>((Map<String, Object>) data);
    String type = String.valueOf(evt.get("type"));
    evt.put("runId", runId);
    evt.put("chatSessionId", run.chatSessionId);
    if (run.originClientId != null && !evt.containsKey("origin")) evt.put("origin", run.originClientId);

    if ("notify".equals(type)) return deliver(run, evt, true);
    if (EPHEMERAL.contains(type) || SNAPSHOT.contains(type) || !buffer)
    {
      if ("todo_update".equals(type)) countTodos(run, evt.get("todos"));
      return deliver(run, evt, false);
    }

    if (run.log != null)
    {
      boolean durable = !"chat_delta".equals(type) && !"plaintext".equals(type);
      evt = run.log.append(evt, durable);
    }
    run.updated = System.currentTimeMillis();
    boolean delivered = deliver(run, evt, false);
    trackState(run, type, evt);
    return delivered;
  }

  private static void trackState(AgentRun run, String type, Map<String, Object> evt)
  {
    if (run.isTerminal() || shuttingDown) return;
    if (WAITING.contains(type))
    {
      run.pendingRequest = evt;
      setState(run, AgentRun.WAITING_INPUT, null);
    }
    else if ("approval_resolved".equals(type))
    {
      run.pendingRequest = null;
      if (AgentRun.WAITING_INPUT.equals(run.state)) setState(run, AgentRun.WORKING, null);
    }
    else if ("review_start".equals(type)) setState(run, AgentRun.REVIEWING, null);
    else if ("review_verdict".equals(type)) setState(run, AgentRun.WORKING, null);
    else if ("chat_done".equals(type)) setState(run, AgentRun.COMPLETED, null);
    else if ("chat_error".equals(type)) setState(run, AgentRun.FAILED, String.valueOf(evt.get("error")));
  }

  private static void countTodos(AgentRun run, Object todos)
  {
    Iterable<?> iter = todos instanceof Object[] ? Arrays.asList((Object[]) todos) : todos instanceof Iterable ? (Iterable<?>) todos : null;
    int done = 0, total = 0;
    if (iter != null) for (Object o : iter)
    {
      if (!(o instanceof Map)) continue;
      total++;
      if ("done".equals(((Map<?, ?>) o).get("status"))) done++;
    }
    boolean changed = done != run.todoDone || total != run.todoTotal;
    run.todoDone = done;
    run.todoTotal = total;
    if (changed) broadcastRunUpdate(run);
  }

  // The run was stopped while a question was open: no device offers to answer it any more
  private static void closeCard(AgentRun run, Map<String, Object> open)
  {
    Map<String, Object> evt = new HashMap<>();
    evt.put("type", "approval_resolved");
    evt.put("stopped", true);
    if (open.get("requestId") != null) evt.put("requestId", open.get("requestId"));
    if ("permission_request".equals(open.get("type"))) evt.put("kind", "permission");
    else if ("user_question".equals(open.get("type"))) evt.put("kind", "question");
    emit(run.runId, evt, true);
  }

  public static void setState(AgentRun run, String state, String reason)
  {
    if (run.isTerminal() || shuttingDown) return;
    String previous = run.state;
    run.state = state;
    run.stopReason = reason;
    run.updated = System.currentTimeMillis();
    if (!state.equals(previous) && run.log != null) run.log.append(Map.of("type", "run_state", "state", state, "stopReason", reason != null ? reason : ""), true);
    broadcastRunUpdate(run);
    if (run.isTerminal())
    {
      Map<String, Object> open = run.pendingRequest;
      run.pendingRequest = null;
      if (open != null) closeCard(run, open);
      final AgentRun ended = run;
      AI_EXECUTOR.submit(() -> RunUndo.finish(ended));
      // Late background work (chat title, personality) still needs the user's providers for a moment
      // A run that only waited since the restart held nothing: letting go for it would take the storages from the user
      if (run.pinned) housekeeping.schedule(() -> SessionTracker.unpinUser(run.issSubId), 2, TimeUnit.MINUTES);
      run.pinned = false;
      AgentWorker.forget(run.runId);
      RunRecord.delete(run);
      persistIndex(run.issSubId);
    }
    else keep(run.runId);
    if (!state.equals(previous)) persistRegistry();
    if (!state.equals(previous) && (AgentRun.WAITING_INPUT.equals(state) || run.isTerminal())) notifyAway(run);
  }

  // Push to the phone only when none of the user's screens shows Aether right now
  private static void notifyAway(AgentRun run)
  {
    for (WebSocket s : AetherWebSocket.socketsOfUser(run.issSubId)) if (AetherWebSocket.isVisible(s)) return;
    String title;
    if (AgentRun.WAITING_INPUT.equals(run.state)) title = "Aether needs your input";
    else if (AgentRun.COMPLETED.equals(run.state)) title = "Aether task finished";
    else if (AgentRun.FAILED.equals(run.state)) title = "Aether task failed";
    else if (AgentRun.PARKED.equals(run.state)) title = "Aether task interrupted";
    else return;
    ing.aether.tools.push.WebPush.notifyUser(run.issSubId, run.email, title, run.objective, "/run/" + run.runId, run.runId);
  }

  private static boolean views(WebSession hs, AgentRun run)
  {
    if (hs == null || run.chatSessionId == null) return false;
    try
    {
      if (!run.chatSessionId.equals(hs.getAttribute("currentChatSessionId"))) return false;
      return run.workingDir == null || run.workingDir.equals(hs.getAttribute("workingDirectory"));
    }
    catch (IllegalStateException e) { return false; }
  }

  // Run events go to every device of the owner that currently shows the run's chat
  private static boolean deliver(AgentRun run, Map<String, Object> evt, boolean allDevices)
  {
    String text = json.toJSON(evt);
    boolean delivered = false;
    for (WebSocket s : AetherWebSocket.socketsOfUser(run.issSubId))
    {
      if (!allDevices && !views(AetherWebSocket.httpSessionOf(s), run)) continue;
      if (AetherWebSocket.sendRaw(s, text)) delivered = true;
    }
    return delivered;
  }

  public static void broadcastRunUpdate(AgentRun run)
  {
    Map<String, Object> summary = run.summary();
    for (WebSocket s : AetherWebSocket.socketsOfUser(run.issSubId))
    {
      Map<String, Object> msg = new HashMap<>();
      msg.put("type", "run_update");
      msg.put("run", summary);
      msg.put("viewing", views(AetherWebSocket.httpSessionOf(s), run));
      AetherWebSocket.sendRaw(s, json.toJSON(msg));
    }
  }

  // A socket (re)connects or its browser switched chat: send the run list, then bring the viewed run
  // up to date — replay from the device's cursor, or a history snapshot plus the events after it
  @SuppressWarnings("unchecked")
  public static void attach(WebSocket socket, Map<String, Object> cursors)
  {
    WebSession hs = AetherWebSocket.httpSessionOf(socket);
    if (hs == null) return;
    String issSubId;
    try { issSubId = (String) hs.getAttribute(Aether.SessionAccountID); } catch (IllegalStateException e) { return; }
    if (issSubId == null) return;

    Map<String, Object> list = new HashMap<>();
    list.put("type", "run_list");
    list.put("runs", listFor(issSubId));
    AetherWebSocket.sendRaw(socket, json.toJSON(list));

    AgentRun viewed = null;
    for (AgentRun run : runs.values())
    {
      if (!issSubId.equals(run.issSubId) || !views(hs, run)) continue;
      Object cursor = cursors != null ? cursors.get(run.runId) : null;
      if (cursor instanceof Number && ((Number) cursor).longValue() >= run.drawFrom) replay(socket, run, ((Number) cursor).longValue());
      else if (run.isActive()) snapshot(socket, run);
      if (run.isActive() || AgentRun.PARKED.equals(run.state)) viewed = run;
    }
    Map<String, Object> view = new HashMap<>();
    view.put("type", "view_state");
    view.put("run", viewed != null ? viewed.summary() : null);
    AetherWebSocket.sendRaw(socket, json.toJSON(view));
  }

  // Whether a run that is not over belongs to this chat
  public static boolean isOnChat(String issSubId, String project, String chatId)
  {
    for (AgentRun r : runs.values()) if (!r.isTerminal() && r.issSubId.equals(issSubId) && chatId.equals(r.chatSessionId) && project.equals(r.workingDir)) return true;
    return false;
  }

  // Whether a run works on the chat this socket shows. The socket then has the chat from the run's state, with what is
  // open in it (an approval, a question), or gets it now. The history alone would wipe that, in every tab
  public static boolean bringsChat(WebSocket socket)
  {
    AgentRun run = activeRunForSession(AetherWebSocket.httpSessionOf(socket));
    if (run == null) return false;
    if (!run.runId.equals(socket.getUserProperties().get(HAS_RUN))) attach(socket, null);
    return true;
  }

  public static void viewChanged(WebSession http)
  {
    if (http == null) return;
    for (WebSocket s : AetherWebSocket.socketsOfHttpSession(http.getId())) attach(s, null);
  }

  @SuppressWarnings("unchecked")
  private static void snapshot(WebSocket socket, AgentRun run)
  {
    RunSession rs = run.session;
    if (rs == null) return;
    socket.getUserProperties().put(HAS_RUN, run.runId);
    long from = run.includeHistory ? run.historySeq : run.drawFrom;
    Map<String, Object> h = new HashMap<>();
    h.put("type", "chat_history_update");
    // A command that keeps out of the chat does not have it: then it is the one this browser shows
    h.put("history", (run.includeHistory ? rs : AetherWebSocket.httpSessionOf(socket)).getAttribute("chatHistory"));
    AetherWebSocket.sendRaw(socket, json.toJSON(h));
    Object todos = rs.getAttribute("todoList");
    Map<String, Object> t = new HashMap<>();
    t.put("type", "todo_update");
    t.put("todos", todos != null ? todos : new ArrayList<>());
    AetherWebSocket.sendRaw(socket, json.toJSON(t));
    Map<String, Object> a = new HashMap<>();
    a.put("type", "run_attach");
    a.put("runId", run.runId);
    a.put("fromSeq", from);
    if (run.drawFrom > 0) a.put("again", true);
    AetherWebSocket.sendRaw(socket, json.toJSON(a));
    replay(socket, run, from);
  }

  private static void replay(WebSocket socket, AgentRun run, long afterSeq)
  {
    if (run.log == null) return;
    for (Map<String, Object> evt : run.log.read(afterSeq))
    {
      String type = String.valueOf(evt.get("type"));
      if ("run_created".equals(type) || "run_state".equals(type)) continue;
      Map<String, Object> e = new HashMap<>(evt);
      e.put("replay", true);
      AetherWebSocket.sendRaw(socket, json.toJSON(e));
    }
  }

  // Timeline of any run the user owns (also finished ones, read back from the encrypted log)
  public static List<Map<String, Object>> events(String runId, String issSubId, long afterSeq)
  {
    AgentRun run = getOwned(runId, issSubId);
    if (run != null && run.log != null) return run.log.read(afterSeq);
    try
    {
      List<Map<String, Object>> out = new ArrayList<>();
      for (Map<String, Object> e : RunEventLog.readAll(issSubId, runId)) if (((Number) e.get("seq")).longValue() > afterSeq) out.add(e);
      return out;
    }
    catch (Exception e) { return new ArrayList<>(); }
  }

  public static List<Map<String, Object>> listFor(String issSubId)
  {
    Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
    for (Map<String, Object> e : loadIndex(issSubId)) byId.put(String.valueOf(e.get("runId")), e);
    for (AgentRun r : runs.values()) if (issSubId.equals(r.issSubId)) byId.put(r.runId, r.summary());
    List<Map<String, Object>> list = new ArrayList<>(byId.values());
    list.sort((a, b) -> Long.compare(asLong(b.get("updated")), asLong(a.get("updated"))));
    return list.size() > INDEX_SIZE ? new ArrayList<>(list.subList(0, INDEX_SIZE)) : list;
  }

  private static long asLong(Object o)
  {
    return o instanceof Number ? ((Number) o).longValue() : 0;
  }

  // ===== persistence: server registry (non-terminal runs) and per-user index (recent runs) =====

  private static synchronized void persistRegistry()
  {
    if (!VibedCrypto.isReady()) return;
    List<Map<String, Object>> entries = new ArrayList<>();
    for (AgentRun r : runs.values()) if (!r.isTerminal()) entries.add(r.registryEntry());
    try
    {
      SecretKey key = VibedCrypto.serverKey("run-registry-v1");
      VibedCrypto.writeSealedFile(new File(VibedCrypto.dataDir(), REGISTRY_FILE), key, "aether-run-registry", json.toJSON(entries));
    }
    catch (Exception e) { System.out.println("WARN: run registry not saved: " + e.getMessage()); }
  }

  @SuppressWarnings("unchecked")
  private static void loadRegistry()
  {
    if (!VibedCrypto.isReady()) return;
    try
    {
      String text = VibedCrypto.readSealedFile(new File(VibedCrypto.dataDir(), REGISTRY_FILE), VibedCrypto.serverKey("run-registry-v1"), "aether-run-registry");
      if (text == null) return;
      Object parsed = json.parse(new JSON.ReaderSource(new java.io.StringReader(text)));
      Object[] arr = parsed instanceof Object[] ? (Object[]) parsed : new Object[0];
      for (Object o : arr)
      {
        Map<String, Object> m = (Map<String, Object>) o;
        String runId = (String) m.get("runId");
        String issSubId = (String) m.get("issSubId");
        if (runId == null || issSubId == null) continue;
        AgentRun run = new AgentRun(runId, issSubId, (String) m.get("email"), (String) m.get("workingDir"), asLong(m.get("created")));
        run.chatSessionId = (String) m.get("chatSessionId");
        run.agentId = (String) m.get("agentId");
        run.model = (String) m.get("model");
        run.thinkingMode = (String) m.get("thinkingMode");
        if (m.get("behavior") != null) run.behavior = (String) m.get("behavior");
        run.objective = m.get("objective") != null ? (String) m.get("objective") : "";
        run.reviewerModel = (String) m.get("reviewerModel");
        run.planGate = Boolean.TRUE.equals(m.get("planGate"));
        run.todoDone = (int) asLong(m.get("todoDone"));
        run.todoTotal = (int) asLong(m.get("todoTotal"));
        run.roundLimit = AgentWorker.MAX_ROUNDS;
        // Every thread died with the old JVM: whatever the run was doing, it now waits for a resume
        run.state = AgentRun.PARKED;
        run.stopReason = "interrupted";
        run.updated = asLong(m.get("updated"));
        run.includeHistory = !Boolean.FALSE.equals(m.get("includeHistory"));
        run.comingBack = mayComeBack(run);
        runs.put(runId, run);
        System.out.println("RunManager: recovered interrupted run " + runId + " (" + run.objective + ")");
      }
    }
    catch (Exception e) { System.out.println("WARN: run registry unreadable: " + e.getMessage()); }
  }

  private static boolean mayComeBack(AgentRun run)
  {
    if (!RunRecord.isThere(run)) return false;
    try
    {
      Object[] before = RunRecord.array(RunRecord.read(run).get("comebacks"));
      boolean often = before.length >= COMEBACKS && System.currentTimeMillis() - asLong(before[before.length - COMEBACKS]) < COMEBACKS_WITHIN_MS;
      if (often) System.out.println("WARN: run " + run.runId + " was cut off by a restart " + COMEBACKS + " times in a short while and waits for its user");
      return !often;
    }
    catch (Exception e)
    {
      // The user can still have it go on from its chat, like a run that never had one
      System.out.println("WARN: record of run " + run.runId + " unreadable: " + e.getMessage());
      RunRecord.delete(run);
      return false;
    }
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> loadIndex(String issSubId)
  {
    List<Map<String, Object>> cached = userIndexCache.get(issSubId);
    if (cached != null) return cached;
    List<Map<String, Object>> list = new CopyOnWriteArrayList<>();
    try
    {
      File f = new File(VibedCrypto.dataDir(), VibedCrypto.userFileBase(issSubId) + ".runs.vibed");
      String text = VibedCrypto.readSealedFile(f, VibedCrypto.subKey(VibedCrypto.userKey(issSubId), "runindex-v1"), issSubId);
      if (text != null)
      {
        Object parsed = json.parse(new JSON.ReaderSource(new java.io.StringReader(text)));
        if (parsed instanceof Object[]) for (Object o : (Object[]) parsed) list.add((Map<String, Object>) o);
      }
    }
    catch (Exception e) { System.out.println("WARN: run index unreadable: " + e.getMessage()); }
    userIndexCache.put(issSubId, list);
    return list;
  }

  private static void persistIndex(String issSubId)
  {
    synchronized (INDEX_LOCK) { writeIndex(issSubId); }
  }

  private static void writeIndex(String issSubId)
  {
    List<Map<String, Object>> merged = listFor(issSubId);
    userIndexCache.put(issSubId, new CopyOnWriteArrayList<>(merged));
    try
    {
      File f = new File(VibedCrypto.dataDir(), VibedCrypto.userFileBase(issSubId) + ".runs.vibed");
      VibedCrypto.writeSealedFile(f, VibedCrypto.subKey(VibedCrypto.userKey(issSubId), "runindex-v1"), issSubId, json.toJSON(merged));
    }
    catch (Exception e) { System.out.println("WARN: run index not saved: " + e.getMessage()); }
  }

  // WORKING with no live thread and no event for a minute: the run died without its final event
  // (e.g. an Error escaped the loop). Waiting runs are fine without a thread; long tools keep theirs.
  private static boolean isStalled(AgentRun run)
  {
    if (!AgentRun.WORKING.equals(run.state) && !AgentRun.REVIEWING.equals(run.state)) return false;
    return !AgentWorker.hasLiveThread(run.runId) && System.currentTimeMillis() - run.updated > 60000L;
  }

  private static void housekeep()
  {
    long now = System.currentTimeMillis();
    for (AgentRun r : new ArrayList<>(runs.values())) if (isStalled(r)) setState(r, AgentRun.FAILED, "stalled: the run stopped without finishing");
    for (AgentRun r : new ArrayList<>(runs.values()))
    {
      if (!r.isTerminal() || now - r.updated < EVICT_AFTER_MS) continue;
      if (r.log != null) r.log.close();
      runs.remove(r.runId);
      AgentWorker.forget(r.runId);
    }
    File[] kept = VibedCrypto.dataDir().listFiles((d, n) -> n.endsWith(RunUndo.SUFFIX));
    if (kept != null) for (File f : kept) if (now - f.lastModified() > LOG_RETENTION_MS) f.delete();
    File[] records = VibedCrypto.dataDir().listFiles((d, n) -> n.endsWith(RunRecord.SUFFIX));
    if (records != null) for (File f : records)
    {
      String name = f.getName();
      AgentRun of = runs.get(name.substring(name.indexOf('.') + 1, name.length() - RunRecord.SUFFIX.length()));
      if (of == null && now - f.lastModified() > LOG_RETENTION_MS) f.delete();
    }
    File[] logs = VibedCrypto.dataDir().listFiles((d, n) -> n.endsWith(".vibedlog"));
    if (logs != null) for (File f : logs)
    {
      String name = f.getName();
      String runId = name.substring(name.indexOf('.') + 1, name.length() - ".vibedlog".length());
      if (runs.containsKey(runId)) continue;
      if (now - f.lastModified() > LOG_RETENTION_MS) f.delete();
    }
  }
}
