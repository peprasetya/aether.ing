package ing.aether.servlet;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import ing.aether.socket.SocketRouter;
import ing.aether.web.Dispatcher;
import ing.aether.web.SessionStore;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;
import jakarta.websocket.CloseReason;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.PathParam;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.server.ServerEndpointConfig;

/**
 * Aether's WebSockets inside a servlet container: a thin adapter, as Portal is for requests. The container's
 * socket is wrapped as a WebSocket and its events go to the SocketRouter; the endpoints know nothing of it.
 */
@ServerEndpoint(value = "/socket/{target}", configurator = SocketAdapter.Configurator.class)
public class SocketAdapter
{
  private static final String HTTP_SESSION = "aether.handshake.session";
  private static final String SOCKET = "aether.socket";
  private static final String REFUSED = "aether.handshake.refused";
  private static final int POLICY_VIOLATION = 1008;

  public static class Configurator extends ServerEndpointConfig.Configurator
  {
    @Override
    public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response)
    {
      Map<String, List<String>> headers = request.getHeaders();
      // A container upgrades the connection before Portal sees the request, and a handshake cannot be refused from
      // here: a socket another site's page asked for is marked, and closed as soon as it is open
      if (Dispatcher.foreignOrigin(name -> header(headers, name))) config.getUserProperties().put(REFUSED, Boolean.TRUE);
      else config.getUserProperties().remove(REFUSED);
      // Aether's own session, named by the cookie the browser sends with the handshake
      WebSession httpSession = SessionStore.find(header(headers, "Cookie"));
      if (httpSession != null) config.getUserProperties().put(HTTP_SESSION, httpSession);
      else config.getUserProperties().remove(HTTP_SESSION);
    }

    private static String header(Map<String, List<String>> headers, String name)
    {
      for (Map.Entry<String, List<String>> header : headers.entrySet()) if (name.equalsIgnoreCase(header.getKey()) && header.getValue() != null && !header.getValue().isEmpty()) return String.join("Cookie".equals(name) ? "; " : ", ", header.getValue());
      return null;
    }
  }

  private static class ContainerSocket extends WebSocket
  {
    private final Session session;

    ContainerSocket(Session session)
    {
      this.session = session;
    }

    @Override
    public String getId()
    {
      return session.getId();
    }

    @Override
    public boolean isOpen()
    {
      return session.isOpen();
    }

    @Override
    public void sendText(String text) throws IOException
    {
      try
      {
        session.getBasicRemote().sendText(text);
      }
      catch (IllegalStateException e)
      {
        throw new IOException("socket closed", e);
      }
    }

    @Override
    public void close(int code, String reason) throws IOException
    {
      session.close(new CloseReason(CloseReason.CloseCodes.getCloseCode(code), reason));
    }
  }

  private static WebSocket socketOf(Session session)
  {
    return session == null ? null : (WebSocket) session.getUserProperties().get(SOCKET);
  }

  @OnOpen
  public void onOpen(Session session, @PathParam("target") String target)
  {
    if (session.getUserProperties().remove(REFUSED) != null)
    {
      System.out.println("WARN: WebSocket " + target + " refused, asked for by another site");
      try
      {
        session.close(new CloseReason(CloseReason.CloseCodes.getCloseCode(POLICY_VIOLATION), "another site"));
      }
      catch (IOException e)
      {
        System.out.println("WARN: refused socket not closed: " + e.getMessage());
      }
      return;
    }
    session.setMaxIdleTimeout(0);
    session.setMaxTextMessageBufferSize(WebSocket.MAX_MESSAGE_BYTES);
    WebSocket socket = new ContainerSocket(session);
    Object http = session.getUserProperties().remove(HTTP_SESSION);
    session.getUserProperties().put(SOCKET, socket);
    SocketRouter.open(socket, target, http instanceof WebSession ? (WebSession) http : null);
  }

  @OnMessage
  public void onMessage(String message, Session session)
  {
    WebSocket socket = socketOf(session);
    if (socket != null) SocketRouter.message(socket, message);
  }

  @OnClose
  public void onClose(Session session)
  {
    WebSocket socket = socketOf(session);
    if (socket != null) SocketRouter.closed(socket);
  }

  @OnError
  public void onError(Session session, Throwable throwable)
  {
    WebSocket socket = socketOf(session);
    if (socket != null) SocketRouter.error(socket, throwable);
  }
}
