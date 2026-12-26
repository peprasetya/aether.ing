package ing.aether.web;

import java.beans.BeanInfo;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.Command;
import ing.aether.SessionTracker;
import ing.aether.beans.BeanObject;
import ing.aether.tools.FileUploadParser;

/**
 * The front controller: finds the command a request names, fills its bean from the request's parameters, runs
 * it and has the page rendered. It knows requests only as WebRequest and WebResponse, so it is the same code
 * inside a servlet container (called by Portal) and in Aether's own server.
 */
public class Dispatcher
{
  // Paths that are files or belong to someone else (the WebSocket endpoints): not a command
  public static boolean isCommand(String path)
  {
    if (path.equals("/")) return true;
    // "//name/..." is no address of Aether: a page opened under it would take the name for a host
    if (path.startsWith("//")) return false;
    // Aether's own scripts and styles lie at the top ("/scriptlib.js"). Deeper, such a name is a file of the user
    // behind a command ("/read/<storage>/app.js"): it is opened, edited and saved as text, never run
    if (path.indexOf('/', 1) < 0 && (path.endsWith(".css") || path.endsWith(".js") || path.endsWith(".txt") || path.endsWith(".ico"))) return false;
    if (path.startsWith("/images/") || path.startsWith("/resources/") || path.startsWith("/.well-known/")) return false;
    if (path.equals("/auth") || path.startsWith("/socket/")) return false;
    return true;
  }

  // An address that tries to climb out of where it points: a ".." part, written plainly, percent-encoded, encoded
  // twice or with a backslash, or a NUL. No page of Aether makes such an address, so it is never looked at further:
  // the own server drops the connection without a word, a container's Portal answers with a bare refusal.
  // A name that only contains dots ("notes..md") is not one.
  public static boolean climbs(String rawPath)
  {
    if (rawPath == null) return false;
    String path = rawPath;
    // Decoded as often as it changes, so "%252e%252e" is seen for what it becomes
    for (int round = 0; round < 4; round++)
    {
      if (path.indexOf('\0') >= 0) return true;
      for (String part : path.split("[/\\\\]")) if (part.equals("..") || part.startsWith("..;")) return true;
      if (path.indexOf('%') < 0) return false;
      String decoded;
      try
      {
        decoded = java.net.URLDecoder.decode(path.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
      }
      catch (IllegalArgumentException e)
      {
        // A broken escape beside an encoded dot or separator is not given the benefit of the doubt
        String lower = path.toLowerCase();
        return lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("%00") || lower.contains("%25");
      }
      if (decoded.equals(path)) return false;
      path = decoded;
    }
    return true;
  }

  // A WebSocket is about to open. False: refuse it, a page of another site asked for it. The socket belongs to the
  // session the browser's cookie names; a browser without one gets a session now, as it would from any page
  public static boolean beforeSocket(WebRequest request)
  {
    if (ing.aether.LocalMode.refuses(request)) return false;
    if (foreignOrigin(request))
    {
      System.out.println("WARN: WebSocket " + request.getRequestURI() + " refused, asked for by another site");
      return false;
    }
    WebSession session = request.getSession(true);
    if (session != null) SessionTracker.sessionCheck(session);
    return true;
  }

  public static void setProperties(Object bean, WebRequest request)
  {
    for (String name : request.getParameterNames())
    {
      try
      {
        BeanInfo info=Introspector.getBeanInfo(bean.getClass());
        if (info==null)continue;
        Method method = null;
        Class<?> type = null;
        PropertyDescriptor pd[]=info.getPropertyDescriptors();
        for (int i=0;(i<pd.length)&&method==null;i++)
        {
          if (!pd[i].getName().equals(name)) continue;
          method = pd[i].getWriteMethod();
          type = pd[i].getPropertyType();
        }
        if (method==null)continue;
        if (type.isArray())
        {
          Class<?> t = type.getComponentType();
          String[] values=request.getParameterValues(name);
          if ((values!=null) && (t.equals(String.class))) method.invoke(bean, new Object[] {values});
        } else
        {
          String value=request.getParameter(name);
          if (value != null) if ((!value.equals("")) && type.equals(String.class))method.invoke(bean, new Object[] {value});
        }
      } catch (Exception ex) {}
    }
  }

  private static void setProperties(Object bean,Map<String,List<FileUploadParser.MultipartItem>> multipartData)
  {
    for (Map.Entry<String,List<FileUploadParser.MultipartItem>> entry:multipartData.entrySet())
    {
      String name=entry.getKey();
      List<FileUploadParser.MultipartItem> items=entry.getValue();
      if (items.isEmpty()) continue;
      try
      {
        if (items.get(0).isFormField())
        {
          // This logic handles regular form fields from the multipart request
          BeanInfo info=Introspector.getBeanInfo(bean.getClass());
          PropertyDescriptor[] pd=info.getPropertyDescriptors();
          for (int i=0;i<pd.length;i++)
          {
            if (pd[i].getName().equals(name))
            {
              Method method=pd[i].getWriteMethod();
              if (method!=null)
              {
                if (pd[i].getPropertyType().isArray())
                {
                  String[] values=items.stream().map(FileUploadParser.MultipartItem::getValue).toArray(String[]::new);
                  method.invoke(bean,new Object[]{values});
                }else method.invoke(bean,items.get(0).getValue());
              }
              break;
            }
          }
        }else
        {
          // This logic handles the file uploads
          Method method=bean.getClass().getMethod("addMultipartItem",FileUploadParser.MultipartItem.class);
          for (FileUploadParser.MultipartItem fileItem:items)method.invoke(bean,fileItem);
        }
      }catch (Exception ex){/* Log or ignore exceptions for missing properties, etc.*/}
    }
  }

  // Restricted to Google logins: a Microsoft/Yahoo account never has a Drive grant to check,
  // and an unrestricted test would bounce every request on such a deployment to welcome
  // forever. Session reads throw once a concurrent logout invalidates the session.
  private static boolean needsDriveAuth(WebSession session,String account)
  {
    if (session==null || account==null) return false;
    try
    {
      if (!"G".equals(session.getAttribute(Aether.SessionLoginProvider))) return false;
      return !SessionTracker.hasGoogleDrive((String)session.getAttribute(Aether.SessionAccountID),account);
    }catch (IllegalStateException e) {return false;}
  }

  // Whether the browser says the request was started by a page of another site. Sec-Fetch-Site is sent on https
  // and localhost; elsewhere the Origin header is compared with the host that was asked. A request with neither
  // comes from no web page (curl, an old browser on its own page) and is let through
  public static boolean foreignOrigin(WebRequest request)
  {
    return foreignOrigin(request::getHeader);
  }

  // The same, for whoever holds the request's headers in another form (the container's WebSocket handshake)
  public static boolean foreignOrigin(java.util.function.Function<String,String> request)
  {
    String site=request.apply("Sec-Fetch-Site");
    if (site!=null) return !"same-origin".equals(site) && !"none".equals(site);
    String origin=request.apply("Origin");
    if (origin==null) return false;
    String from;
    try
    {
      from=java.net.URI.create(origin).getHost();
    }catch (IllegalArgumentException e) {return true;}
    if (from==null) return true;
    for (String name:new String[]{"Host","X-Forwarded-Host"})
    {
      String own=request.apply(name);
      if (own==null) continue;
      own=own.split(",")[0].trim();
      if (own.startsWith("[")) own=own.substring(0,own.indexOf(']')+1);
      else if (own.contains(":")) own=own.substring(0,own.indexOf(':'));
      if (own.equalsIgnoreCase(from)) return false;
    }
    return true;
  }

  // A file's name as the browser saves it. It is the user's text: in the plain form everything but simple characters
  // is replaced, and the encoded form, which browsers prefer, carries it whole
  static String attachment(String name)
  {
    return "attachment; filename=\""+name.replaceAll("[^A-Za-z0-9 ._()-]","_")+"\"; filename*=UTF-8''"+java.net.URLEncoder.encode(name,java.nio.charset.StandardCharsets.UTF_8).replace("+","%20");
  }

  public static void handle(WebRequest request,WebResponse response,Renderer renderer)
  {
    request.setResponse(response);
    String path=request.getRequestURI();
    WebSession session=null;
    String account=null;
    String command=BeanObject.CMDMenu;
    if (path.length()>1)
    {
      command=path.substring(1);
      int sp=command.indexOf('/');
      if (sp>0)command=command.substring(0,sp);
    }
    // Requests that change something come only from Aether's own pages: scriptlib.js sends every request as a POST.
    // A POST from another site is refused, and a command marked postOnly is not run for a plain address
    String httpMethod=request.getMethod();
    boolean reading="GET".equalsIgnoreCase(httpMethod) || "HEAD".equalsIgnoreCase(httpMethod);
    try
    {
      if (ing.aether.LocalMode.refuses(request))
      {
        System.out.println("WARN: Request '"+command+"' refused: with --local only this computer's own browser is answered");
        response.sendError(403);
        return;
      }
      if (!reading && foreignOrigin(request))
      {
        System.out.println("WARN: Request '"+command+"' refused, sent from another site");
        response.sendError(403);
        return;
      }
      if (reading && Command.getCommand(command)!=null && Command.getCommand(command).isPostOnly())
      {
        response.sendRedirect("/");
        return;
      }
    }catch (IOException e) {return;}
    Command cmd=null;
    BeanObject bean=null;
    do
    {
      if (cmd==null)cmd=Command.getCommand(command);
      if (cmd!=null) 
      {
        command=cmd.getCommand();
        session=request.getSession(cmd.isCreateSession());
        // A login of --local means nothing once the program runs without it
        if (session!=null && !ing.aether.LocalMode.isOn() && ing.aether.LocalMode.isUser((String)session.getAttribute(Aether.SessionAccountID)))
        {
          session.invalidate();
          session=request.getSession(cmd.isCreateSession());
        }
        if (session!=null)
        {
          SessionTracker.sessionCheck(session);
          account=(String)session.getAttribute(Aether.SessionEmail);
        }
        if (cmd.getAccessType()>0 && account==null)
        {
          command=BeanObject.CMDWelcome;
          cmd=Command.getCommand(command);
        }
        // Signed in through Google but with no working Drive grant: send deep links back to
        // welcome, which renders the Drive authorization step. Welcome and logout are
        // accessType 0, so this can neither loop nor strand the user. Restricted to Google
        // logins because a Microsoft/Yahoo account never has a Drive grant to check.
        else if (cmd.getAccessType()>0 && needsDriveAuth(session,account))
        {
          command=BeanObject.CMDWelcome;
          cmd=Command.getCommand(command);
        }
        try
        {
          Class<?>[] parameterType = null;
          bean=(BeanObject)cmd.getBean().getDeclaredConstructor(parameterType).newInstance();
        }catch (ReflectiveOperationException | IllegalArgumentException | SecurityException e)
        {
          bean=new BeanObject();
        }
      }
      if (bean==null) bean=new BeanObject();
      bean.setBeanObjects(request,cmd,session,account);
      
      request.setSignedIn(account!=null);
      String ct=request.getContentType();
      if (ct!=null&&ct.toLowerCase().startsWith("multipart/form-data"))try
        {
          // A multipart form carries everything itself: its fields and its uploads
          Map<String,List<FileUploadParser.MultipartItem>> multipartData=FileUploadParser.parse(request);
          setProperties(bean,multipartData);
        }catch (IOException e)
        {
          System.out.println("WARN: form with uploads of "+request.getRequestURI()+" not read: "+e.getMessage());
          // What stands in the address counts still: whether the page or a part of it is asked for
          setProperties(bean,request);
        }
      else
      {
        setProperties(bean,request);
      }
      
      try
      {
        bean.processRequest();
      }catch (IllegalStateException e)
      {
        // Only swallow this when the session really was invalidated underneath us by a
        // concurrent logout - any other IllegalStateException is a genuine bug worth seeing
        boolean invalidated=false;
        try {if (session!=null) session.getCreationTime();} catch (IllegalStateException ise) {invalidated=true;}
        if (!invalidated) throw e;
        System.out.println("INFO: Request '"+command+"' abandoned, session invalidated by a concurrent logout");
        return;
      }
      cmd=bean.getCommand();
      account=bean.getAccount();
    } while(!cmd.getCommand().equals(command));

    response.setContentType(bean.getContentType());
    if (bean.isPartial())response.setStatus(206);
    if (bean.getContentRange()!=null)response.setHeader("Content-Range",bean.getContentRange());
    if (bean.getContentLength()>=0)response.setHeader("Content-Length",String.valueOf(bean.getContentLength()));
    if (cmd.isPreventCache())
    {
      response.setHeader("Cache-Control","private, no-cache, no-store, must-revalidate, max-age = 0");
      response.setHeader("Pragma","no-cache");
    } else
    {
      response.setHeader("Cache-Control","private, max-age = 14400");
    }
    
    if (bean.getRedirect()!=null)try
    {
      response.sendRedirect(bean.getRedirect());
      return;
    }catch (IOException e){}
    
    request.setAttribute("bean",bean);
    String page="/maintemplate.jsp";  
    boolean ignoreExcept=false;
    if (bean.isAjaxCall())
    {
      page="/dynamic/"+command+".jsp";
      response.setContentType("text/xml; charset=UTF-8");
      response.setCharacterEncoding("UTF-8");
    } else if (!Aether.DEFAULT_TYPE.equals(bean.getContentType()))
    {
      if (bean.getContentDisposition()!=null)
        response.setHeader("Content-Disposition",attachment(bean.getContentDisposition()));
      page="/content/"+command+".jsp";
      ignoreExcept=true;
    }
    try
    {
      renderer.render(page,bean,request,response);
    }catch (EOFException e)
    {
      System.out.println("EOFException Test *************************************************************");
    }catch (IOException e)
    {
      // The browser went away while a file or a page was being sent
      if (e.getCause() instanceof java.util.concurrent.TimeoutException)ignoreExcept=true;
      if (ignoreExcept) return;
      System.out.println("Portal NetTools trapped Exception");
      System.out.println("IP Address: "+request.getRemoteAddr());
      e.printStackTrace(System.out);
    } catch (Exception e)
    {
      if (ignoreExcept && !(e instanceof RuntimeException)) return;
      System.out.println("Portal Catch Exception.");
      e.printStackTrace(System.out);
    }
  }
}
