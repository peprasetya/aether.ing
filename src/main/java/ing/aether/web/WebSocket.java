package ing.aether.web;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One open WebSocket as the application sees it. In a servlet container it wraps the container's socket
 * (ing.aether.servlet.SocketAdapter); alone it is Aether's own (ing.aether.server.ServerWebSocket).
 */
public abstract class WebSocket
{
  // The largest text message that is accepted, in bytes
  public static final int MAX_MESSAGE_BYTES = 1024 * 1024;

  private final Map<String, Object> userProperties = new ConcurrentHashMap<>();

  public abstract String getId();
  public abstract boolean isOpen();
  // Blocks until the text is handed to the network; callers make sure sends on one socket do not overlap
  public abstract void sendText(String text) throws IOException;
  public abstract void close(int code, String reason) throws IOException;

  // What the endpoints remember about this socket: its browser session, client id, visibility
  public Map<String, Object> getUserProperties()
  {
    return userProperties;
  }
}
