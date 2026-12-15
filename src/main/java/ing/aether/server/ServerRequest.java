package ing.aether.server;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import ing.aether.web.WebRequest;

/** One HTTP/1.1 request read from a connection of Aether's own server. */
class ServerRequest extends WebRequest
{
  // A request that cannot be understood: answered with this status, then the connection is closed
  static class Refused extends IOException
  {
    private static final long serialVersionUID = 1L;
    final int status;

    Refused(int status, String why)
    {
      super(why);
      this.status = status;
    }
  }

  private static final int MAX_LINE = 16 * 1024;
  private static final int MAX_HEADER_BYTES = 64 * 1024;
  private static final int MAX_HEADERS = 200;
  private static final InputStream NOTHING = new InputStream()
  {
    @Override
    public int read()
    {
      return -1;
    }
  };

  private String method;
  private String path;
  private String query;
  private boolean http11;
  private final Map<String, String> headers = new HashMap<>();
  private InputStream body = NOTHING;
  private Socket socket;
  private OutputStream interim;

  private ServerRequest()
  {
  }

  // Null when the browser closed the connection instead of sending another request
  static ServerRequest read(InputStream in, Socket socket, OutputStream out) throws IOException
  {
    int[] budget = { MAX_HEADER_BYTES };
    String line = readLine(in, budget, true);
    // A stray empty line before a request is let through, as the standard advises
    if (line != null && line.isEmpty()) line = readLine(in, budget, true);
    if (line == null) return null;
    ServerRequest request = new ServerRequest();
    request.socket = socket;
    String[] parts = line.split(" ");
    if (parts.length != 3) throw new Refused(400, "not a request line");
    request.method = parts[0];
    if (!parts[2].equals("HTTP/1.1") && !parts[2].equals("HTTP/1.0")) throw new Refused(parts[2].startsWith("HTTP/") ? 505 : 400, "version " + parts[2]);
    request.http11 = parts[2].equals("HTTP/1.1");
    String target = parts[1];
    // A proxy may send the whole address
    if (target.regionMatches(true, 0, "http://", 0, 7) || target.regionMatches(true, 0, "https://", 0, 8))
    {
      int slash = target.indexOf('/', target.indexOf("://") + 3);
      target = slash < 0 ? "/" : target.substring(slash);
    }
    if (!target.startsWith("/")) throw new Refused(400, "address " + target);
    int mark = target.indexOf('?');
    request.path = mark < 0 ? target : target.substring(0, mark);
    request.query = mark < 0 ? null : target.substring(mark + 1);
    int count = 0;
    for (line = readLine(in, budget, false); !line.isEmpty(); line = readLine(in, budget, false))
    {
      if (++count > MAX_HEADERS) throw new Refused(431, "too many headers");
      int colon = line.indexOf(':');
      // A space before the colon and a continued line are refused: they are how one request is smuggled inside another
      if (colon <= 0 || line.charAt(0) == ' ' || line.charAt(0) == '\t' || line.charAt(colon - 1) == ' ' || line.charAt(colon - 1) == '\t') throw new Refused(400, "header line");
      String name = line.substring(0, colon).toLowerCase(Locale.ROOT);
      if (!name.matches("[!#$%&'*+.^_`|~0-9a-z-]+")) throw new Refused(400, "header name");
      String value = line.substring(colon + 1).trim();
      String before = request.headers.get(name);
      if (before != null && (name.equals("content-length") || name.equals("host") || name.equals("transfer-encoding"))) throw new Refused(400, "header " + name + " sent twice");
      request.headers.put(name, before == null ? value : before + (name.equals("cookie") ? "; " : ", ") + value);
    }
    String encoding = request.headers.get("transfer-encoding");
    String length = request.headers.get("content-length");
    if (encoding != null)
    {
      if (length != null || !request.http11 || !encoding.equalsIgnoreCase("chunked")) throw new Refused(400, "transfer encoding");
      request.body = new ChunkedBody(in);
    }
    else if (length != null)
    {
      long bytes;
      try
      {
        bytes = Long.parseLong(length);
      }
      catch (NumberFormatException e)
      {
        bytes = -1;
      }
      if (bytes < 0 || !length.matches("[0-9]+")) throw new Refused(400, "content length");
      if (bytes > 0) request.body = new SizedBody(in, bytes);
    }
    if (request.body != NOTHING && "100-continue".equalsIgnoreCase(request.headers.get("expect"))) request.interim = out;
    return request;
  }

  // ISO-8859-1, as header bytes are defined; addresses and cookies are ASCII
  private static String readLine(InputStream in, int[] budget, boolean first) throws IOException
  {
    ByteArrayOutputStream line = new ByteArrayOutputStream(128);
    while (true)
    {
      int b = in.read();
      if (b < 0)
      {
        if (first && line.size() == 0) return null;
        throw new EOFException("connection closed inside a request");
      }
      if (b == '\n') break;
      if (line.size() >= MAX_LINE || --budget[0] < 0) throw new Refused(first ? 414 : 431, "request head too long");
      line.write(b);
    }
    byte[] bytes = line.toByteArray();
    int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
    return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
  }

  // The browser asked before sending its body (Expect: 100-continue) and was never told to go ahead
  boolean awaitsContinue()
  {
    return interim != null;
  }

  boolean isHttp11()
  {
    return http11;
  }

  // What is left of the body is read away so the next request starts where it should; false when that is too much
  boolean drain(long limit) throws IOException
  {
    interim = null;
    byte[] buffer = new byte[8192];
    long skipped = 0;
    for (int n = body.read(buffer); n >= 0; n = body.read(buffer))
    {
      skipped += n;
      if (skipped > limit) return false;
    }
    return true;
  }

  @Override
  public String getMethod()
  {
    return method;
  }

  @Override
  public String getRequestURI()
  {
    return path;
  }

  @Override
  public String getQueryString()
  {
    return query;
  }

  @Override
  public String getHeader(String name)
  {
    return headers.get(name.toLowerCase(Locale.ROOT));
  }

  @Override
  public InputStream getInputStream() throws IOException
  {
    // The browser waits with a large body until it hears the request is welcome
    if (interim != null)
    {
      OutputStream out = interim;
      interim = null;
      out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
    }
    return body;
  }

  @Override
  public String getScheme()
  {
    return "http";
  }

  @Override
  public String getServerName()
  {
    String host = headers.get("host");
    if (host == null || host.isEmpty()) return socket.getLocalAddress().getHostAddress();
    if (host.startsWith("[")) return host.indexOf(']') > 0 ? host.substring(0, host.indexOf(']') + 1) : host;
    int colon = host.indexOf(':');
    return colon < 0 ? host : host.substring(0, colon);
  }

  @Override
  public int getServerPort()
  {
    String host = headers.get("host");
    if (host == null || host.isEmpty()) return socket.getLocalPort();
    int colon = host.lastIndexOf(':');
    if (colon < 0 || colon < host.indexOf(']')) return 80;
    try
    {
      return Integer.parseInt(host.substring(colon + 1));
    }
    catch (NumberFormatException e)
    {
      return 80;
    }
  }

  @Override
  public String getRemoteAddr()
  {
    return socket.getInetAddress() == null ? "" : socket.getInetAddress().getHostAddress();
  }

  /** A body whose length the request announced. */
  private static class SizedBody extends InputStream
  {
    private final InputStream in;
    private long left;

    SizedBody(InputStream in, long length)
    {
      this.in = in;
      this.left = length;
    }

    @Override
    public int read() throws IOException
    {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException
    {
      if (left <= 0) return -1;
      if (len == 0) return 0;
      int n = in.read(b, off, (int) Math.min(len, left));
      if (n < 0) throw new EOFException("connection closed inside a request body");
      left -= n;
      return n;
    }
  }

  /** A body sent in chunks, each announced by its size in hexadecimal. */
  private static class ChunkedBody extends InputStream
  {
    private final InputStream in;
    private long left = 0;
    private boolean started = false;
    private boolean done = false;

    ChunkedBody(InputStream in)
    {
      this.in = in;
    }

    @Override
    public int read() throws IOException
    {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException
    {
      if (done) return -1;
      if (len == 0) return 0;
      if (left == 0)
      {
        int[] budget = { MAX_LINE };
        // The line break that ends the chunk before
        if (started && !readLine(in, budget, false).isEmpty()) throw new IOException("chunk not ended");
        started = true;
        String size = readLine(in, budget, false);
        int extension = size.indexOf(';');
        if (extension >= 0) size = size.substring(0, extension);
        size = size.trim();
        if (!size.matches("[0-9a-fA-F]{1,15}")) throw new IOException("chunk size");
        left = Long.parseLong(size, 16);
        if (left == 0)
        {
          // Trailing headers are read and ignored
          int[] trailers = { MAX_HEADER_BYTES };
          while (!readLine(in, trailers, false).isEmpty()) continue;
          done = true;
          return -1;
        }
      }
      int n = in.read(b, off, (int) Math.min(len, left));
      if (n < 0) throw new EOFException("connection closed inside a request body");
      left -= n;
      return n;
    }
  }
}
