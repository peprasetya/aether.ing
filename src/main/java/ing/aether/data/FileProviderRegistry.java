package ing.aether.data;

import java.util.Set;
import java.util.Collections;
import ing.aether.web.WebSession;
import ing.aether.Aether;
import ing.aether.SessionTracker;

/**
 * Registry proxy for managing FileProvider instances, isolated by user session.
 */
public class FileProviderRegistry 
{
  /**
   * Registers a provider for the current session's user.
   */
  public static void register(WebSession session, String name, FileProvider provider) 
  {
    String issSubId = (String) session.getAttribute(Aether.SessionAccountID);
    if (issSubId != null) SessionTracker.registerProvider(issSubId, name, provider);
  }

  /**
   * Unregisters a provider for the current session's user.
   */
  public static void unregister(WebSession session, String name) 
  {
    // Not explicitly implemented in SessionTracker yet, but we could add if needed
  }

  /**
   * Retrieves a provider by name for the current session's user.
   */
  public static FileProvider getProvider(WebSession session, String name) 
  {
    String issSubId = (String) session.getAttribute(Aether.SessionAccountID);
    return (issSubId != null) ? (FileProvider) SessionTracker.getProvider(issSubId, name) : null;
  }
  
  /**
   * Retrieves a provider by name for a specific user ID.
   */
  public static FileProvider getProvider(String issSubId, String name) 
  {
    return (issSubId != null) ? (FileProvider) SessionTracker.getProvider(issSubId, name) : null;
  }

  /**
   * Returns all registered provider names for the current session's user.
   */
  public static Set<String> getProviderNames(WebSession session) 
  {
    String issSubId = (String) session.getAttribute(Aether.SessionAccountID);
    return (issSubId != null) ? SessionTracker.getProviderNames(issSubId) : Collections.emptySet();
  }
  
  /**
   * Clears all providers for the current session's user.
   */
  public static void clear(WebSession session)
  {
    String issSubId = (String) session.getAttribute(Aether.SessionAccountID);
    if (issSubId != null) SessionTracker.clearProviders(issSubId);
  }
}
