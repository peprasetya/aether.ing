package ing.aether;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import ing.aether.servlet.ServletResources;
import ing.aether.servlet.ServletWebRequest;
import ing.aether.servlet.ServletWebResponse;
import ing.aether.web.Dispatcher;
import ing.aether.web.PageRenderer;
import ing.aether.web.Renderer;
import jakarta.servlet.*;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.*;

/**
 * Aether inside a servlet container (Jetty, Tomcat): a thin adapter and nothing more. It starts and stops the
 * application with the web application, hands every request that is a command to the Dispatcher as a
 * WebRequest / WebResponse, and leaves files and the WebSocket endpoints to the container. Sessions,
 * parameters and all logic are Aether's own (ing.aether.web), the same as when it runs without a container.
 */
@WebFilter(urlPatterns = "/*") 
public class Portal implements Filter
{
  private ServletContext context;
  // Aether answers at the root of a host only: every address in its pages starts with "/"
  private boolean misplaced=false;
  private final Renderer pages=new PageRenderer();

  @Override
  public void init(FilterConfig filterConfig) throws ServletException
  {
    context=filterConfig.getServletContext();
    String contextPath=context.getContextPath();
    if (contextPath!=null && !contextPath.isEmpty())
    {
      misplaced=true;
      System.out.println("ERROR: aether.ing is deployed under \""+contextPath+"\" but only works at the root of a host. Deploy the file as ROOT.war, or give it a host or port of its own.");
      return;
    }
    Aether.start(new ServletResources(context));
  }

  @Override
  public void destroy()
  {
    if (!misplaced) Aether.stop();
  }

  @Override
  public void doFilter(ServletRequest request,ServletResponse response,FilterChain filterChain) throws IOException,ServletException
  {
    if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse))
    {
      filterChain.doFilter(request,response);
      return;
    }
    HttpServletRequest req=(HttpServletRequest)request;
    HttpServletResponse resp=(HttpServletResponse)response;
    if (misplaced)
    {
      byte[] text=("aether.ing is deployed under \""+req.getContextPath()+"\" but only works at the root of a host.\nDeploy the file as ROOT.war, or give it a host or port of its own.\n").getBytes(StandardCharsets.UTF_8);
      resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
      resp.setContentType("text/plain; charset=utf-8");
      resp.setContentLength(text.length);
      resp.getOutputStream().write(text);
      return;
    }
    String path=req.getRequestURI();
    // An address that climbs ("../"): refused bare. A container cannot stay silent as the own server does
    if (Dispatcher.climbs(path))
    {
      resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
      resp.setContentLength(0);
      return;
    }
    // Files (scripts, styles, images) and the WebSocket endpoints are the container's; no Host header: likewise,
    // so the request is never left unanswered
    if (!Dispatcher.isCommand(path) || req.getHeader("Host")==null)
    {
      if (path.startsWith("/socket/"))
      {
        ServletWebRequest socketRequest=new ServletWebRequest(req);
        socketRequest.setResponse(new ServletWebResponse(resp));
        if (!Dispatcher.beforeSocket(socketRequest))
        {
          resp.sendError(HttpServletResponse.SC_FORBIDDEN);
          return;
        }
      }
      filterChain.doFilter(request,response);
      return;
    }
    ServletWebResponse answer=new ServletWebResponse(resp);
    Dispatcher.handle(new ServletWebRequest(req),answer,pages);
    // The container closes the connection then, and the browser sees that something is missing
    if (answer.isBroken()) throw new IOException("the answer to "+path+" broke off");
  }
}
