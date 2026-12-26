package ing.aether.web;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ing.aether.beans.BeanObject;

/**
 * Writes the answer for a bean that has done its work: bytes the bean streams itself (DirectContent), or a page.
 * The pages are classes of ing.aether.pages, made from the *.jsp files when Aether is built. An AJAX answer (a page
 * under /dynamic) gets its CDATA wrapping and the bean's message here; a command without such a page answers with an
 * empty <ajax>.
 */
public class PageRenderer implements Renderer
{
  private static final Page NONE = (bean, request, response, out) -> {};
  private static final Map<String, Page> pages = new ConcurrentHashMap<>();

  // "/dynamic/tree.jsp" -> "DynamicTree": the same rule as buildtools/PageCompiler.className
  static String className(String path)
  {
    StringBuilder name = new StringBuilder();
    boolean upper = true;
    for (char c : path.substring(0, path.length() - 4).toCharArray())
    {
      if (!Character.isLetterOrDigit(c))
      {
        upper = true;
        continue;
      }
      name.append(upper ? Character.toUpperCase(c) : c);
      upper = false;
    }
    return name.toString();
  }

  private static Page find(String path)
  {
    Page page = pages.computeIfAbsent(path, p ->
    {
      try
      {
        return (Page) Class.forName("ing.aether.pages." + className(p)).getDeclaredConstructor().newInstance();
      }
      catch (ReflectiveOperationException | LinkageError e)
      {
        return NONE;
      }
    });
    return page == NONE ? null : page;
  }

  @Override
  public void render(String path, BeanObject bean, WebRequest request, WebResponse response) throws Exception
  {
    boolean ajax = path.startsWith("/dynamic/");
    if (path.startsWith("/content/") && bean instanceof DirectContent)
    {
      DirectContent content = (DirectContent) bean;
      try
      {
        // A file of the user, sent as it is: the browser must take it for the type that is said and must not run
        // anything in it (an SVG opened by its address is a document that can carry scripts)
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'");
        if (content.acceptsRanges()) response.setHeader("Accept-Ranges", "bytes");
        content.writeTo(response.getOutputStream());
        response.finish();
      }
      catch (Exception e)
      {
        // A player that seeks or closes drops the connection mid-stream: that is not a failure worth a stack trace
        System.out.println("WARN: " + request.getRequestURI() + " stream ended early: " + e.getMessage());
        response.breakOff();
      }
      return;
    }
    Page page = find(path);
    String text;
    if (page == null)
    {
      if (!ajax)
      {
        System.out.println("WARN: no page " + path);
        response.sendError(404);
        return;
      }
      text = AjaxText.EMPTY;
    }
    else
    {
      PageOut out = new PageOut();
      page.render(bean, request, response, out);
      text = ajax ? AjaxText.wrap(out.toString()) : out.toString();
    }
    if (ajax) text = AjaxText.withMessage(text, bean.getMessage());
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    response.setHeader("Content-Length", String.valueOf(bytes.length));
    response.getOutputStream().write(bytes);
    response.finish();
  }
}
