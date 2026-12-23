package ing.aether.tools.ai.run;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.web.WebSession;

// A detached, never-expiring session owned by one agent run. It snapshots the browser session's
// attributes when the run starts (identity, working directory, open file, chat state), so AITools,
// PathMap, FileProviderRegistry and the whole AgentWorker loop run unchanged without a live browser
// session behind them. getId() is the run id: every AetherWebSocket.sendToSession(runId, ...) is
// therefore routed into the run's event log and fanned out to all of the owner's devices.
public class RunSession implements WebSession
{
  // Chat state the browser sessions viewing the same chat must see too (reload renders from them)
  private static final Set<String> SHARED_CHAT_ATTRS = new HashSet<>(Arrays.asList("chatHistory", "todoList"));

  private final String runId;
  private final long created = System.currentTimeMillis();
  private final Map<String, Object> attributes = new ConcurrentHashMap<>();

  public RunSession(String runId, WebSession origin)
  {
    this.runId = runId;
    if (origin != null) for (Enumeration<String> names = origin.getAttributeNames(); names.hasMoreElements();)
    {
      String name = names.nextElement();
      Object value = origin.getAttribute(name);
      if (value != null) attributes.put(name, value);
    }
  }

  public WebSession asHttpSession()
  {
    return this;
  }

  public String getIssSubId()
  {
    return (String) attributes.get(Aether.SessionAccountID);
  }

  @Override
  public Object getAttribute(String name)
  {
    if (Aether.SessionAdmin.equals(name)) return Aether.isAdmin((String) attributes.get(Aether.SessionAccountID), (String) attributes.get(Aether.SessionEmail));
    return name == null ? null : attributes.get(name);
  }

  @Override
  public void setAttribute(String name, Object value)
  {
    if (name == null) return;
    if (value == null)
    {
      removeAttribute(name);
      return;
    }
    attributes.put(name, value);
    if (SHARED_CHAT_ATTRS.contains(name)) propagateToViewers(name, value);
    // AITools.writeFile keeps the editor's save baseline in step with an AI write of the open file:
    // it must reach the browser sessions that actually have that file open
    if ("bufferedPath".equals(name)) propagateSaveBaseline((String) value);
  }

  @Override
  public void removeAttribute(String name)
  {
    if (name == null) return;
    attributes.remove(name);
    if ("todoList".equals(name)) propagateToViewers(name, null);
  }

  @Override
  public String getId()
  {
    return runId;
  }

  @Override
  public Enumeration<String> getAttributeNames()
  {
    return Collections.enumeration(new ArrayList<>(attributes.keySet()));
  }

  @Override
  public long getCreationTime()
  {
    return created;
  }

  @Override
  public long getLastAccessedTime()
  {
    return System.currentTimeMillis();
  }

  // A run's session never expires and cannot be ended from outside
  @Override
  public int getMaxInactiveInterval()
  {
    return -1;
  }

  @Override
  public void setMaxInactiveInterval(int seconds)
  {
  }

  @Override
  public void invalidate()
  {
  }

  @Override
  public String toString()
  {
    return "RunSession[" + runId + "]";
  }

  private void propagateToViewers(String name, Object value)
  {
    String chatId = (String) attributes.get("currentChatSessionId");
    String wd = (String) attributes.get("workingDirectory");
    if (chatId == null) return;
    for (WebSession s : SessionTracker.sessionsOf(getIssSubId()))
    {
      try
      {
        // The session a schedule starts from is known like a browser's, and may be this very one
        if (s instanceof RunSession) continue;
        if (!chatId.equals(s.getAttribute("currentChatSessionId"))) continue;
        if (wd != null && !wd.equals(s.getAttribute("workingDirectory"))) continue;
        if (value == null) s.removeAttribute(name);
        else s.setAttribute(name, value);
      }
      catch (IllegalStateException e) {} // invalidated meanwhile
    }
  }

  private void propagateSaveBaseline(String path)
  {
    Object content = attributes.get("bufferedContent");
    if (path == null || content == null) return;
    for (WebSession s : SessionTracker.sessionsOf(getIssSubId()))
    {
      try
      {
        if (!path.equals(s.getAttribute("lastFilePath"))) continue;
        s.setAttribute("bufferedContent", content);
        s.setAttribute("bufferedPath", path);
      }
      catch (IllegalStateException e) {}
    }
  }
}
