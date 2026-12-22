package ing.aether.data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.socket.AetherWebSocket;
import ing.aether.tools.JSON;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;

/**
 * Tells every open Aether of a user what happened to a file: its text was saved, it has another name or place now,
 * or it is gone. A device that shows the file follows (documentNews in scriptlib.js); without this it would go on
 * saving under the old name or over the newer text. The explorer's rows are TreeWatcher's business.
 */
public class FileNews
{
  private static final JSON json = new JSON();

  // client: the browser tab that made the change and knows about it already, or null
  public static void changed(WebSession session, String path, String version, String client)
  {
    Map<String, Object> news = new HashMap<>();
    news.put("type", "file_changed");
    news.put("path", path);
    news.put("version", version);
    news.put("client", client);
    send(session, news);
  }

  public static void moved(WebSession session, String from, String to)
  {
    String user = user(session);
    if (user == null || from == null || to == null || from.equals(to)) return;
    for (WebSession s : SessionTracker.sessionsOf(user))
    {
      try
      {
        for (String name : new String[] { "lastFilePath", "bufferedPath", "workingDirectory" })
        {
          Object value = s.getAttribute(name);
          if (value instanceof String && within((String) value, from)) s.setAttribute(name, to + ((String) value).substring(from.length()));
        }
      }
      catch (IllegalStateException e) {} // logged out meanwhile
    }
    Map<String, Object> news = new HashMap<>();
    news.put("type", "file_moved");
    news.put("from", from);
    news.put("to", to);
    send(session, news);
  }

  public static void deleted(WebSession session, String path)
  {
    String user = user(session);
    if (user == null || path == null) return;
    for (WebSession s : SessionTracker.sessionsOf(user))
    {
      try
      {
        for (String name : new String[] { "lastFilePath", "bufferedPath" })
        {
          Object value = s.getAttribute(name);
          if (value instanceof String && within((String) value, path)) s.removeAttribute(name);
        }
      }
      catch (IllegalStateException e) {}
    }
    Map<String, Object> news = new HashMap<>();
    news.put("type", "file_deleted");
    news.put("path", path);
    send(session, news);
  }

  // path is the item itself or lies somewhere below it
  public static boolean within(String path, String item)
  {
    return path.equals(item) || path.startsWith(item + "/");
  }

  private static String user(WebSession session)
  {
    return session == null ? null : (String) session.getAttribute(Aether.SessionAccountID);
  }

  private static void send(WebSession session, Map<String, Object> news)
  {
    List<WebSocket> sockets = AetherWebSocket.socketsOfUser(user(session));
    if (sockets.isEmpty()) return;
    String text = json.toJSON(news);
    for (WebSocket s : sockets) AetherWebSocket.sendRaw(s, text);
  }
}
