package ing.aether.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One request. The servlet adapter and Aether's own server each supply the abstract methods (what came over
 * the wire); parameters, the session and the request's own attributes are worked out here, so they behave the
 * same in a container and alone. In particular the form body is read here and not by the container: containers
 * differ in how large a form they accept, and a saved file is sent as a form field.
 */
public abstract class WebRequest
{
  // The largest form body that is read (a saved file travels as a form field)
  public static final int MAX_FORM_BYTES = 50 * 1000 * 1000;
  // The largest form with uploads: the 100 MB of files the pages allow, and what stands around them
  public static final int MAX_UPLOAD_BYTES = 101 * 1024 * 1024;
  // The largest form of somebody who is not signed in. The setup and sign-in pages send less than one of these
  public static final int MAX_STRANGER_BYTES = 64 * 1000;
  // How long a form of somebody who is not signed in may take to arrive: byte by byte it would hold a connection for ever
  private static final long STRANGER_MILLIS = 60 * 1000;
  // More parameters than any page of Aether sends; the rest of a request that has more is ignored
  public static final int MAX_PARAMETERS = 2000;

  private Map<String, List<String>> parameters;
  private final Map<String, Object> attributes = new HashMap<>();
  private WebResponse response;
  private WebSession session;
  private boolean created = false;
  private boolean signedIn = false;

  public abstract String getMethod();
  // The path as it was sent: not decoded, without the query
  public abstract String getRequestURI();
  public abstract String getQueryString();
  public abstract String getHeader(String name);
  public abstract InputStream getInputStream() throws IOException;
  public abstract String getScheme();
  public abstract String getServerName();
  public abstract int getServerPort();
  public abstract String getRemoteAddr();

  // The response the session cookie is set on
  public void setResponse(WebResponse response)
  {
    this.response = response;
  }

  // Said before the parameters are asked for. Until then little is read: a body is kept in memory
  public void setSignedIn(boolean signedIn)
  {
    this.signedIn = signedIn;
  }

  public String getContentType()
  {
    return getHeader("Content-Type");
  }

  public long getContentLengthLong()
  {
    String length = getHeader("Content-Length");
    try
    {
      return length == null ? -1 : Long.parseLong(length.trim());
    }
    catch (NumberFormatException e)
    {
      return -1;
    }
  }

  public StringBuffer getRequestURL()
  {
    StringBuffer url = new StringBuffer();
    String scheme = getScheme();
    int port = getServerPort();
    url.append(scheme).append("://").append(getServerName());
    if (port > 0 && !("http".equals(scheme) && port == 80) && !("https".equals(scheme) && port == 443)) url.append(':').append(port);
    url.append(getRequestURI());
    return url;
  }

  // ---------- parameters ----------

  public String getParameter(String name)
  {
    List<String> values = parameters().get(name);
    return values == null || values.isEmpty() ? null : values.get(0);
  }

  public String[] getParameterValues(String name)
  {
    List<String> values = parameters().get(name);
    return values == null ? null : values.toArray(new String[0]);
  }

  public Set<String> getParameterNames()
  {
    return Collections.unmodifiableSet(parameters().keySet());
  }

  // The query's parameters first, then those of a form body, as a container orders them
  private Map<String, List<String>> parameters()
  {
    if (parameters != null) return parameters;
    Map<String, List<String>> map = new LinkedHashMap<>();
    int[] count = { 0 };
    addParameters(map, getQueryString(), count);
    String type = getContentType();
    if (type != null && type.toLowerCase().startsWith("application/x-www-form-urlencoded"))
    {
      try
      {
        addParameters(map, new String(readBody(MAX_FORM_BYTES), StandardCharsets.UTF_8), count);
      }
      catch (IOException e)
      {
        System.out.println("WARN: form of " + getRequestURI() + " not read: " + e.getMessage());
      }
    }
    parameters = map;
    return map;
  }

  // The whole body, for somebody who is not signed in only up to MAX_STRANGER_BYTES
  public byte[] readBody(int most) throws IOException
  {
    int max = signedIn ? most : Math.min(most, MAX_STRANGER_BYTES);
    long declared = getContentLengthLong();
    if (!signedIn && declared > max) skipBody();
    if (declared > max) throw new IOException("the form is " + declared + " bytes, more than the " + max + " that are accepted");
    // Grows with what really arrives: the announced length is only a claim
    ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(8192, Math.min(declared, 256 * 1024)));
    byte[] buffer = new byte[16384];
    InputStream in = getInputStream();
    long until = System.currentTimeMillis() + STRANGER_MILLIS;
    int n;
    while ((n = in.read(buffer)) > 0)
    {
      if (!signedIn && System.currentTimeMillis() > until) throw new IOException("the form takes too long to arrive");
      if (out.size() + n > max)
      {
        if (!signedIn) skipBody();
        throw new IOException("the form is larger than the " + max + " bytes that are accepted");
      }
      out.write(buffer, 0, n);
    }
    return out.toByteArray();
  }

  // Read and thrown away: a browser whose login has ended hears about it only when its form has been taken
  private void skipBody() throws IOException
  {
    byte[] buffer = new byte[16384];
    InputStream in = getInputStream();
    long skipped = 0, until = System.currentTimeMillis() + STRANGER_MILLIS;
    for (int n; skipped < MAX_UPLOAD_BYTES && System.currentTimeMillis() < until && (n = in.read(buffer)) > 0; ) skipped += n;
  }

  private static void addParameters(Map<String, List<String>> map, String encoded, int[] count)
  {
    if (encoded == null || encoded.isEmpty()) return;
    int start = 0;
    while (start <= encoded.length())
    {
      int end = encoded.indexOf('&', start);
      if (end < 0) end = encoded.length();
      String pair = encoded.substring(start, end);
      start = end + 1;
      if (pair.isEmpty()) continue;
      if (count[0]++ >= MAX_PARAMETERS) return;
      int eq = pair.indexOf('=');
      String name = decode(eq < 0 ? pair : pair.substring(0, eq));
      String value = eq < 0 ? "" : decode(pair.substring(eq + 1));
      map.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
    }
  }

  // A stray "%" is kept as it is, the way containers do, where URLDecoder would refuse the whole value
  private static String decode(String text)
  {
    try
    {
      return URLDecoder.decode(text, StandardCharsets.UTF_8);
    }
    catch (IllegalArgumentException e)
    {
      return text;
    }
  }

  // ---------- session ----------

  // The browser's session; with create, a new one (and its cookie) when the browser has none that still lives
  public WebSession getSession(boolean create)
  {
    // A logout during this request ended the session it started with
    if (session != null && SessionStore.alive(session)) return session;
    session = SessionStore.find(getHeader("Cookie"));
    if (session == null && create)
    {
      session = SessionStore.create();
      created = true;
      if (response != null) response.addHeader("Set-Cookie", SessionStore.cookie(session.getId(), isSecure()));
    }
    return session;
  }

  // Another session with a number of its own, for somebody who has just signed in
  public WebSession newSession()
  {
    // This request has just brought one: nobody else can know its number
    if (created) return session;
    session = SessionStore.create();
    if (response != null) response.addHeader("Set-Cookie", SessionStore.cookie(session.getId(), isSecure()));
    return session;
  }

  // https at the browser's end: directly, or as the proxy in front reports it
  public boolean isSecure()
  {
    String forwarded = getHeader("X-Forwarded-Proto");
    if (forwarded != null) return "https".equalsIgnoreCase(forwarded.split(",")[0].trim());
    return "https".equalsIgnoreCase(getScheme());
  }

  // ---------- what the request carries along while it is handled ----------

  public Object getAttribute(String name)
  {
    return attributes.get(name);
  }

  public void setAttribute(String name, Object value)
  {
    attributes.put(name, value);
  }
}
