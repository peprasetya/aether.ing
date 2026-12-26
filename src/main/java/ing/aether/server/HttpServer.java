package ing.aether.server;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import ing.aether.socket.SocketRouter;
import ing.aether.web.Dispatcher;
import ing.aether.web.PageRenderer;
import ing.aether.web.Renderer;
import ing.aether.web.Resources;
import ing.aether.web.SessionStore;
import ing.aether.web.WebSession;

/**
 * Aether's own web server, for running without a servlet container: HTTP/1.1 with keep-alive, the files of the
 * web application, the commands (through the same Dispatcher a container's Portal calls) and the WebSockets.
 * Every connection has a thread of its own, a virtual one where Java has them (21 and later).
 * It speaks plain http: https is the work of a proxy in front of it.
 */
public class HttpServer
{
  // Waiting for a request on an open connection, and for the next bytes inside one
  private static final int IDLE_MILLIS = 60 * 1000;
  // What is left unread of a request's body is skipped up to this size; beyond it the connection is closed
  private static final long DRAIN_BYTES = 1024 * 1024;
  private static final int MAX_CONNECTIONS = 4000;
  private static final int MAX_CACHED_FILE = 4 * 1024 * 1024;

  // A single write that has not finished after this long is to a client that stopped reading: the connection
  // is dropped, or the thread (and everyone waiting to send on the same socket) would wait for as long as TCP does
  private static final long WRITE_STALL_MILLIS = 60 * 1000;
  private static final long WATCH_SECONDS = 5;
  // A request's head, and what is left of a body nobody wants, arrive in this time or the connection is closed: byte by
  // byte, a visitor could hold all connections for ever
  private static final long HEAD_MILLIS = 30 * 1000;

  private static class StaticFile
  {
    byte[] bytes;
    long modified;
  }

  // What goes out on one connection, with the time its current write began
  private static class WatchedOutput extends java.io.FilterOutputStream
  {
    volatile long writingSince = 0;
    // Since when nothing but the next request is awaited here; 0 while one is answered
    volatile long idleSince = System.currentTimeMillis();
    // Since when the head of a request is on its way
    volatile long headSince = 0;

    WatchedOutput(OutputStream out)
    {
      super(out);
    }

    @Override
    public void write(int b) throws IOException
    {
      writingSince = System.currentTimeMillis();
      try
      {
        out.write(b);
      }
      finally
      {
        writingSince = 0;
      }
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException
    {
      writingSince = System.currentTimeMillis();
      try
      {
        out.write(b, off, len);
      }
      finally
      {
        writingSince = 0;
      }
    }

    @Override
    public void flush() throws IOException
    {
      writingSince = System.currentTimeMillis();
      try
      {
        out.flush();
      }
      finally
      {
        writingSince = 0;
      }
    }
  }

  private final ServerSocket listener;
  private final Resources resources;
  private final Renderer pages = new PageRenderer();
  private final ExecutorService workers = newExecutor();
  private final Map<Socket, WatchedOutput> connections = new ConcurrentHashMap<>();
  private final Map<ServerWebSocket, Socket> sockets = new ConcurrentHashMap<>();
  private final java.util.concurrent.ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r ->
  {
    Thread t = new Thread(r, "aether-http-watchdog");
    t.setDaemon(true);
    return t;
  });
  private final Map<String, StaticFile> files = new ConcurrentHashMap<>();
  private volatile boolean stopping = false;

  public HttpServer(String host, int port, Resources resources) throws IOException
  {
    this.resources = resources;
    this.listener = new ServerSocket();
    listener.setReuseAddress(true);
    listener.bind(host == null || host.isEmpty() || host.equals("*") ? new InetSocketAddress(port) : new InetSocketAddress(InetAddress.getByName(host), port), 200);
  }

  // Looked up by name: the build still allows Java 11, which has no virtual threads. Before Java 24 one that waits inside
  // "synchronized" keeps a processor's thread to itself: a few of them, waiting for a slow storage, would stop everybody
  private static ExecutorService newExecutor()
  {
    try
    {
      if (Runtime.version().feature() < 24) throw new ReflectiveOperationException("too early");
      return (ExecutorService) Executors.class.getMethod("newVirtualThreadPerTaskExecutor").invoke(null);
    }
    catch (ReflectiveOperationException | RuntimeException e)
    {
      return Executors.newCachedThreadPool(r ->
      {
        Thread t = new Thread(r, "aether-http");
        t.setDaemon(true);
        return t;
      });
    }
  }

  public int port()
  {
    return listener.getLocalPort();
  }

  public void start()
  {
    // Not a daemon: this thread is what keeps the server running
    new Thread(this::accept, "aether-http-accept").start();
    watchdog.scheduleWithFixedDelay(this::watch, WATCH_SECONDS, WATCH_SECONDS, TimeUnit.SECONDS);
  }

  // Closing the socket is what frees a thread that waits in a write or a read
  private void watch()
  {
    try
    {
      long now = System.currentTimeMillis();
      for (Map.Entry<Socket, WatchedOutput> connection : connections.entrySet())
      {
        long since = connection.getValue().writingSince;
        long head = connection.getValue().headSince;
        if (since != 0 && now - since > WRITE_STALL_MILLIS || head != 0 && now - head > HEAD_MILLIS) close(connection.getKey());
      }
      for (Map.Entry<ServerWebSocket, Socket> socket : sockets.entrySet()) if (socket.getKey().closeOverdue(now)) close(socket.getValue());
    }
    catch (RuntimeException e)
    {
      System.out.println("WARN: connection watchdog: " + e);
    }
  }

  public void stop()
  {
    if (stopping) return;
    stopping = true;
    try
    {
      listener.close();
    }
    catch (IOException e)
    {
      // Closing anyway
    }
    watchdog.shutdownNow();
    for (ServerWebSocket socket : sockets.keySet()) socket.goingAway();
    workers.shutdown();
    try
    {
      // Requests in flight get a moment to finish
      workers.awaitTermination(3, TimeUnit.SECONDS);
    }
    catch (InterruptedException e)
    {
      Thread.currentThread().interrupt();
    }
    for (Socket connection : connections.keySet()) close(connection);
    workers.shutdownNow();
  }

  private static void close(Socket socket)
  {
    try
    {
      socket.close();
    }
    catch (IOException e)
    {
      // Closed is closed
    }
  }

  private void accept()
  {
    while (!stopping)
    {
      try
      {
        Socket socket = listener.accept();
        if (connections.size() >= MAX_CONNECTIONS && !closeIdle())
        {
          close(socket);
          continue;
        }
        workers.execute(() -> serve(socket));
      }
      catch (IOException | RuntimeException e)
      {
        if (stopping) return;
        System.out.println("WARN: connection not accepted: " + e);
        // Out of file handles, for one: a moment's rest instead of the same failure a thousand times a second
        try
        {
          Thread.sleep(200);
        }
        catch (InterruptedException interrupted)
        {
          return;
        }
      }
    }
  }

  // All connections are taken: the one that has been waiting longest for a request makes room
  private boolean closeIdle()
  {
    Socket longest = null;
    long since = Long.MAX_VALUE;
    for (Map.Entry<Socket, WatchedOutput> connection : connections.entrySet())
    {
      long idle = connection.getValue().idleSince;
      if (idle == 0 || idle >= since) continue;
      longest = connection.getKey();
      since = idle;
    }
    if (longest == null) return false;
    connections.remove(longest);
    close(longest);
    return true;
  }

  // One connection: request after request until either side closes it, or it becomes a WebSocket
  private void serve(Socket socket)
  {
    try
    {
      socket.setTcpNoDelay(true);
      InputStream in = new BufferedInputStream(socket.getInputStream(), 8192);
      WatchedOutput watched = new WatchedOutput(socket.getOutputStream());
      connections.put(socket, watched);
      OutputStream out = new BufferedOutputStream(watched, 16384);
      while (!stopping)
      {
        socket.setSoTimeout(IDLE_MILLIS);
        ServerRequest request;
        watched.idleSince = System.currentTimeMillis();
        in.mark(1);
        int first = in.read();
        in.reset();
        watched.idleSince = 0;
        if (first < 0) return;
        watched.headSince = System.currentTimeMillis();
        try
        {
          request = ServerRequest.read(in, socket, out);
        }
        catch (ServerRequest.Refused e)
        {
          ServerResponse refusal = new ServerResponse(out, null);
          refusal.closeAfter();
          refusal.sendError(e.status);
          refusal.complete();
          return;
        }
        watched.headSince = 0;
        // An address that climbs ("../", however it is written): the connection is dropped without an answer
        if (request == null || Dispatcher.climbs(request.getRequestURI())) return;
        ServerResponse response = new ServerResponse(out, request);
        request.setResponse(response);
        if (request.getRequestURI().startsWith("/socket/"))
        {
          ServerWebSocket upgraded = upgrade(request, response, socket, in, out);
          if (upgraded != null)
          {
            sockets.put(upgraded, socket);
            try
            {
              upgraded.run(SocketRouter.target(request.getRequestURI()), (WebSession) request.getAttribute("aether.socket.session"));
            }
            finally
            {
              sockets.remove(upgraded);
            }
            return;
          }
        }
        else answer(request, response);
        response.complete();
        // A body the browser was still waiting to be asked for (Expect) may never come: no next request on this connection
        if (!response.keepAlive() || request.awaitsContinue()) return;
        watched.headSince = System.currentTimeMillis();
        if (!request.drain(DRAIN_BYTES)) return;
        watched.headSince = 0;
      }
    }
    catch (SocketTimeoutException e)
    {
      // Nothing more came on this connection
    }
    catch (IOException e)
    {
      // The other side went away
    }
    catch (Throwable t)
    {
      System.out.println("ERROR: connection ended by " + t);
      t.printStackTrace(System.out);
    }
    finally
    {
      connections.remove(socket);
      close(socket);
    }
  }

  private void answer(ServerRequest request, ServerResponse response) throws IOException
  {
    try
    {
      if (request.isHttp11() && request.getHeader("Host") == null) response.sendError(400);
      else if (Dispatcher.isCommand(request.getRequestURI())) Dispatcher.handle(request, response, pages);
      else file(request, response);
    }
    catch (IOException e)
    {
      throw e;
    }
    catch (Exception e)
    {
      // A fault in a command: said in the log, answered as an error when nothing was sent yet
      System.out.println("ERROR: " + request.getMethod() + " " + request.getRequestURI() + " failed");
      e.printStackTrace(System.out);
      response.closeAfter();
      if (!response.isCommitted())
      {
        response.reset();
        response.sendError(500);
      }
    }
  }

  // Null: the request was answered with a refusal and is not a WebSocket
  private ServerWebSocket upgrade(ServerRequest request, ServerResponse response, Socket socket, InputStream in, OutputStream out) throws IOException
  {
    String target = SocketRouter.target(request.getRequestURI());
    String key = request.getHeader("Sec-WebSocket-Key");
    if (target == null) response.sendError(404);
    else if (!"GET".equals(request.getMethod()) || !"websocket".equalsIgnoreCase(request.getHeader("Upgrade")) || !ServerResponse.hasToken(request.getHeader("Connection"), "upgrade") || key == null) response.sendError(400);
    else if (!"13".equals(request.getHeader("Sec-WebSocket-Version")))
    {
      response.setHeader("Sec-WebSocket-Version", "13");
      response.sendError(426);
    }
    else
    {
      // The socket belongs to the session the cookie names now; a session made a moment later is not it
      WebSession http = SessionStore.find(request.getHeader("Cookie"));
      if (!Dispatcher.beforeSocket(request))
      {
        response.sendError(403);
        return null;
      }
      request.setAttribute("aether.socket.session", http);
      response.setStatus(101);
      response.setHeader("Upgrade", "websocket");
      response.setHeader("Connection", "Upgrade");
      response.setHeader("Sec-WebSocket-Accept", ServerWebSocket.acceptKey(key));
      response.complete();
      // An open socket may stay silent for as long as it likes; a vanished peer is found by the keep-alive probes
      socket.setSoTimeout(0);
      socket.setKeepAlive(true);
      return new ServerWebSocket(socket, in, out);
    }
    return null;
  }

  // ---------- the files of the web application ----------

  private void file(ServerRequest request, ServerResponse response) throws IOException
  {
    String method = request.getMethod();
    if (!"GET".equals(method) && !"HEAD".equals(method))
    {
      response.setHeader("Allow", "GET, HEAD");
      response.sendError(405);
      return;
    }
    String path;
    try
    {
      path = URLDecoder.decode(request.getRequestURI().replace("+", "%2B"), StandardCharsets.UTF_8);
    }
    catch (IllegalArgumentException e)
    {
      response.sendError(400);
      return;
    }
    String upper = path.toUpperCase(Locale.ROOT);
    // Only what a browser may see: nothing above the application's folder, none of its inner parts
    if (path.contains("..") || path.contains("//") || path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0 || path.endsWith("/") || upper.startsWith("/WEB-INF") || upper.startsWith("/META-INF") || upper.endsWith(".JSP") || upper.endsWith(".CLASS"))
    {
      response.sendError(404);
      return;
    }
    long modified = resources.lastModified(path);
    StaticFile file = files.get(path);
    if (file == null || file.modified != modified)
    {
      try (InputStream in = resources.open(path))
      {
        if (in == null)
        {
          response.sendError(404);
          return;
        }
        file = new StaticFile();
        file.bytes = in.readAllBytes();
        file.modified = modified;
        if (file.bytes.length <= MAX_CACHED_FILE) files.put(path, file);
      }
    }
    if (modified > 0)
    {
      response.setHeader("Last-Modified", DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(modified), ZoneOffset.UTC)));
      String since = request.getHeader("If-Modified-Since");
      if (since != null)
      {
        try
        {
          if (modified / 1000 <= ZonedDateTime.parse(since, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond())
          {
            response.setStatus(304);
            return;
          }
        }
        catch (RuntimeException e)
        {
          // A date that cannot be read: the file is sent
        }
      }
    }
    response.setContentType(contentType(path));
    response.setHeader("Content-Length", String.valueOf(file.bytes.length));
    response.getOutputStream().write(file.bytes);
  }

  private static String contentType(String path)
  {
    String extension = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    switch (extension)
    {
      case "css": return "text/css; charset=utf-8";
      case "js": return "text/javascript; charset=utf-8";
      case "json": case "map": return "application/json";
      case "webmanifest": return "application/manifest+json";
      case "svg": return "image/svg+xml";
      case "png": return "image/png";
      case "jpg": case "jpeg": return "image/jpeg";
      case "gif": return "image/gif";
      case "webp": return "image/webp";
      case "ico": return "image/x-icon";
      case "txt": return "text/plain; charset=utf-8";
      case "html": return "text/html; charset=utf-8";
      case "woff2": return "font/woff2";
      default: return "application/octet-stream";
    }
  }
}
