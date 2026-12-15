package ing.aether.servlet;

import java.io.IOException;
import java.io.OutputStream;

import ing.aether.web.WebResponse;
import jakarta.servlet.http.HttpServletResponse;

/** A servlet container's response, as the application writes it. */
public class ServletWebResponse extends WebResponse
{
  private final HttpServletResponse response;

  public ServletWebResponse(HttpServletResponse response)
  {
    this.response = response;
  }

  public HttpServletResponse servletResponse()
  {
    return response;
  }

  @Override
  public void setStatus(int status)
  {
    response.setStatus(status);
  }

  @Override
  public void setHeader(String name, String value)
  {
    if ("Content-Type".equalsIgnoreCase(name)) response.setContentType(value);
    else response.setHeader(name, value);
  }

  @Override
  public void addHeader(String name, String value)
  {
    response.addHeader(name, value);
  }

  @Override
  public OutputStream getOutputStream() throws IOException
  {
    return response.getOutputStream();
  }
}
