package ing.aether.web;

import java.util.Enumeration;

/**
 * A browser's session as the application sees it. The browser sessions are kept by SessionStore, in every
 * mode Aether runs in; an agent run has a detached one (RunSession). Like a servlet session, one that was
 * invalidated answers every call except getId with IllegalStateException.
 */
public interface WebSession
{
  String getId();
  Object getAttribute(String name);
  void setAttribute(String name, Object value);
  void removeAttribute(String name);
  Enumeration<String> getAttributeNames();
  long getCreationTime();
  long getLastAccessedTime();
  // Seconds without a request after which the session ends; negative: never
  int getMaxInactiveInterval();
  void setMaxInactiveInterval(int seconds);
  void invalidate();
}
