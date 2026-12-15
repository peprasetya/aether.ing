package ing.aether.servlet;

import java.io.IOException;
import java.io.InputStream;

import ing.aether.web.WebRequest;
import jakarta.servlet.http.HttpServletRequest;

/** A servlet container's request, as the application reads it. Only what came over the wire is taken from the container. */
public class ServletWebRequest extends WebRequest
{
  private final HttpServletRequest request;

  public ServletWebRequest(HttpServletRequest request)
  {
    this.request = request;
  }

  public HttpServletRequest servletRequest()
  {
    return request;
  }

  @Override
  public String getMethod()
  {
    return request.getMethod();
  }

  @Override
  public String getRequestURI()
  {
    return request.getRequestURI();
  }

  @Override
  public String getQueryString()
  {
    return request.getQueryString();
  }

  @Override
  public String getHeader(String name)
  {
    return request.getHeader(name);
  }

  @Override
  public InputStream getInputStream() throws IOException
  {
    return request.getInputStream();
  }

  @Override
  public String getScheme()
  {
    return request.getScheme();
  }

  @Override
  public String getServerName()
  {
    return request.getServerName();
  }

  @Override
  public int getServerPort()
  {
    return request.getServerPort();
  }

  @Override
  public String getRemoteAddr()
  {
    return request.getRemoteAddr();
  }
}
