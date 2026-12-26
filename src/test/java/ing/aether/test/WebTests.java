package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import com.sun.net.httpserver.HttpServer;
import ing.aether.beans.AuthOpenIDBean;
import ing.aether.tools.FileUploadParser;
import ing.aether.tools.ai.WebFetch;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/** What comes from other sites, and who they say somebody is. */
public class WebTests
{
  private static Object call(Class<?> type, String name, Object... args) throws Exception
  {
    for (Method m : type.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length)
    {
      m.setAccessible(true);
      try { return m.invoke(null, args); }
      catch (InvocationTargetException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e; }
    }
    throw new NoSuchMethodException(name);
  }

  public static void anAddressCountsWhenItsProviderHasCheckedIt() throws Exception
  {
    String company = "https://login.microsoftonline.com/11111111-2222-3333-4444-555555555555/v2.0", own = "https://login.microsoftonline.com/9188040d-6c67-4c5b-b112-36a304b66dad/v2.0";
    Object[][] cases = {
      { "https://accounts.google.com", "email_verified", true, true },
      { "https://accounts.google.com", "email_verified", "true", true },
      { "https://accounts.google.com", "email_verified", false, false },
      { "https://accounts.google.com", null, null, false },
      { own, null, null, true },
      { company, null, null, false },
      { company, "xms_edov", true, true },
      { company, "xms_edov", "1", true },
      { company, "xms_edov", false, false },
      { "https://evil.example/", "xms_edov", true, false },
    };
    for (Object[] c : cases)
    {
      Map<String, Object> claim = new HashMap<>(Map.of("iss", c[0], "email", "boss@example.org"));
      if (c[1] != null) claim.put((String) c[1], c[2]);
      same(call(AuthOpenIDBean.class, "isConfirmed", claim), c[3], c[0] + " " + c[1] + " " + c[2]);
      claim.remove("email");
      same(call(AuthOpenIDBean.class, "isConfirmed", claim), false, "without an address");
    }
  }

  public static void messagesGoToOtherSitesOnly()
  {
    for (String inside : new String[] { "https://127.0.0.1/x", "https://localhost/x", "https://[::1]/x", "https://10.1.2.3/x", "https://169.254.169.254/x", "https://[::ffff:192.168.0.1]/x", "http://93.184.215.14/x", "file:///etc/passwd", "", null }) check(!WebFetch.isOutside(inside), String.valueOf(inside));
    check(WebFetch.isOutside("https://93.184.215.14/x"), "a public address");
  }

  // Pages made to be slow to read: each of these took minutes or an exception
  public static void anyPageIsReadInTime() throws Exception
  {
    URI base = new URI("https://example.org/");
    int many = 300000;
    String[] pages = { "<a ".repeat(many), "<".repeat(many), "<!--".repeat(many), "<script>".repeat(many), "<title>".repeat(many), "&".repeat(many), "<a href=x>".repeat(many / 4), "<p>" + " ".repeat(many) + "</p>", "İ".repeat(many) + "<script>x</script>" };
    for (String page : pages)
    {
      long began = System.nanoTime();
      WebFetch.htmlToText(page, base);
      long millis = (System.nanoTime() - began) / 1000000;
      check(millis < 4000, page.substring(0, 8) + "... took " + millis + " ms");
    }
    // One capital there becomes two characters when it is written small: everything behind it was cut in the wrong place
    same(WebFetch.htmlToText("İİİ<script>hidden()</script><p>Shown</p>", base).replaceAll("\\s+", " ").trim(), "İİİ Shown", "letters that grow");
  }

  private static byte[] get(int port, String path) throws Exception
  {
    // The rule that refuses this computer is passed by here, nothing else
    AutoCloseable answer = (AutoCloseable) call(WebFetch.class, "open", new URI("http://nobody.example:" + port + path), new InetAddress[] { InetAddress.getLoopbackAddress() }, System.currentTimeMillis() + 3000);
    try
    {
      Method body = answer.getClass().getDeclaredMethod("body", int.class);
      body.setAccessible(true);
      try { return (byte[]) body.invoke(answer, 1 << 20); }
      catch (InvocationTargetException e) { throw (Exception) e.getCause(); }
    }
    finally { answer.close(); }
  }

  public static void theAddressThatWasCheckedIsTheOneThatIsAsked() throws Exception
  {
    byte[] text = "words ".repeat(20000).getBytes();
    HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    String[] host = { null };
    server.createContext("/", x ->
    {
      host[0] = x.getRequestHeaders().getFirst("Host") + x.getRequestURI();
      x.sendResponseHeaders(200, x.getRequestURI().getPath().equals("/parts") ? 0 : text.length);
      x.getResponseBody().write(text);
      x.close();
    });
    server.start();
    try
    {
      int port = server.getAddress().getPort();
      for (String path : new String[] { "/whole?a=1", "/parts" })
      {
        check(java.util.Arrays.equals(get(port, path), text), path + " is all there");
        same(host[0], "nobody.example:" + port + path, "asked under its name");
      }
    }
    finally { server.stop(0); }
    // One that sends a letter now and then may not hold the AI for ever
    try (ServerSocket slow = new ServerSocket(0, 5, InetAddress.getLoopbackAddress()))
    {
      Thread t = new Thread(() ->
      {
        try (Socket s = slow.accept()) { while (true) { s.getOutputStream().write('H'); Thread.sleep(100); } } catch (Exception e) {}
      });
      t.setDaemon(true);
      t.start();
      long began = System.nanoTime();
      boolean ended = false;
      try { get(slow.getLocalPort(), "/"); } catch (Exception e) { ended = true; }
      check(ended && System.nanoTime() - began < 6e9, "a slow one ends");
    }
  }

  // What an MCP server sends is read up to a limit, also in one line that does not end, and not for ever
  public static void anMcpServerCannotSendForEver() throws Exception
  {
    Class<?> limited = Class.forName("ing.aether.tools.ai.McpClient$Limited");
    java.lang.reflect.Constructor<?> make = limited.getDeclaredConstructor(java.io.InputStream.class, long.class);
    make.setAccessible(true);
    java.io.InputStream endless = new java.io.InputStream()
    {
      @Override public int read() { return 'x'; }
      @Override public int read(byte[] b, int off, int len) { return len; }
    };
    for (long until : new long[] { System.currentTimeMillis() + 60000, System.currentTimeMillis() - 1 })
    {
      java.io.InputStream in = (java.io.InputStream) make.newInstance(endless, until);
      byte[] part = new byte[1 << 16];
      boolean ended = false;
      for (int i = 0; i < 100000 && !ended; i++) try { in.read(part); } catch (java.io.IOException e) { ended = true; }
      check(ended, "it is given up");
    }
  }

  public static void theBoundaryOfAnUploadIsFound() throws Exception
  {
    same(call(FileUploadParser.class, "boundary", "multipart/form-data; boundary=\"abc\""), "abc", "in quotes");
    same(call(FileUploadParser.class, "boundary", "multipart/form-data; boundary=abc; charset=x"), "abc", "with more behind it");
    for (String bad : new String[] { "multipart/form-data", "multipart/form-data; boundary=" })
    {
      Object is;
      try { is = call(FileUploadParser.class, "boundary", bad); } catch (java.io.IOException e) { is = null; }
      same(is, null, bad);
    }
  }
}
