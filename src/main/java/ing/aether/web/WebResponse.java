package ing.aether.web;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/**
 * The answer to one request. The servlet adapter and Aether's own server each supply the four abstract
 * methods; everything else is the same in both.
 */
public abstract class WebResponse
{
  private PrintWriter writer;
  private boolean broken = false;

  // The answer could not be sent to its end. Whoever closes it lets the connection break off: ended as usual, half a file
  // would look like a whole one
  public void breakOff()
  {
    broken = true;
  }

  public boolean isBroken()
  {
    return broken;
  }

  public abstract void setStatus(int status);
  public abstract void setHeader(String name, String value);
  public abstract void addHeader(String name, String value);
  public abstract OutputStream getOutputStream() throws IOException;

  public void setContentType(String type)
  {
    setHeader("Content-Type", type);
  }

  // Text is always written as UTF-8; kept so callers read as before
  public void setCharacterEncoding(String encoding)
  {
  }

  public PrintWriter getWriter() throws IOException
  {
    if (writer == null) writer = new PrintWriter(new OutputStreamWriter(getOutputStream(), StandardCharsets.UTF_8));
    return writer;
  }

  public void sendRedirect(String location) throws IOException
  {
    setStatus(302);
    setHeader("Location", location);
    setHeader("Content-Length", "0");
    finish();
  }

  public void sendError(int status) throws IOException
  {
    byte[] body = ("Error " + status).getBytes(StandardCharsets.UTF_8);
    setStatus(status);
    setContentType("text/plain; charset=utf-8");
    setHeader("Content-Length", String.valueOf(body.length));
    getOutputStream().write(body);
    finish();
  }

  // Sends what the writer still holds
  public void finish() throws IOException
  {
    flushWriter();
    getOutputStream().flush();
  }

  protected void flushWriter()
  {
    if (writer != null) writer.flush();
  }
}
