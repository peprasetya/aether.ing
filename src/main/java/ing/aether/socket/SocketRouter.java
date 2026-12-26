package ing.aether.socket;

import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;

/**
 * Hands the events of a WebSocket to the endpoint its address names: /socket/terminal is the terminal, every
 * other /socket/<target> the application's socket. Called by the container adapter and by Aether's own server.
 */
public class SocketRouter
{
  private static final String PREFIX = "/socket/";
  private static final String TARGET = "aether.target";
  private static final String TERMINAL = "terminal";
  private static final AetherWebSocket application = new AetherWebSocket();
  private static final TerminalSocket terminal = new TerminalSocket();

  // "/socket/aetherui" -> "aetherui"; null when the address is not a socket's
  public static String target(String path)
  {
    if (path == null || !path.startsWith(PREFIX)) return null;
    String target = path.substring(PREFIX.length());
    return target.isEmpty() || target.indexOf('/') >= 0 ? null : target;
  }

  // http: the browser session the handshake's cookie named, null when it named none that lives
  public static void open(WebSocket socket, String target, WebSession http)
  {
    socket.getUserProperties().put(TARGET, target);
    if (http != null) socket.getUserProperties().put(AetherWebSocket.HTTP_SESSION, http);
    if (TERMINAL.equals(target)) terminal.onOpen(socket);
    else application.onOpen(socket, target);
  }

  public static void message(WebSocket socket, String text)
  {
    String target = (String) socket.getUserProperties().get(TARGET);
    if (TERMINAL.equals(target)) terminal.onMessage(text, socket);
    else application.onMessage(text, socket, target);
  }

  // A session has ended, by signing out, by itself or by an administrator: nothing of it stays open
  public static void endSession(String httpSessionId)
  {
    TerminalSocket.closeFor(httpSessionId);
    AetherWebSocket.closeFor(httpSessionId);
  }

  public static void closed(WebSocket socket)
  {
    String target = (String) socket.getUserProperties().get(TARGET);
    if (TERMINAL.equals(target)) terminal.onClose(socket);
    else application.onClose(socket, target);
  }

  public static void error(WebSocket socket, Throwable problem)
  {
    if (TERMINAL.equals(socket.getUserProperties().get(TARGET))) terminal.onError(socket, problem);
    else application.onError(socket, problem);
  }
}
