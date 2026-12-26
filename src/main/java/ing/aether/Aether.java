package ing.aether;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import ing.aether.beans.BeanObject;
import ing.aether.tools.JSON;
import ing.aether.web.Resources;
import ing.aether.web.SessionStore;

/**
 * The application itself, with nothing of a servlet container in it: the server configuration (aether.json in
 * the working directory), the names of the session attributes and configuration keys, and start and stop.
 * Whoever hosts Aether calls start once and stop once: Portal inside a servlet container, the launcher when
 * Aether runs alone.
 */
public class Aether
{
  private static final String jsonFile="aether.json";
  // Written by build.sh from the git tag
  public static final String version=readVersion();

  public static final String SessionEmail="LoginEmail";
  public static final String SessionAccountID="LoginID";
  // Which OpenID provider this session signed in with; only 'G' implies a Drive grant
  public static final String SessionLoginProvider="LoginProvider";
  public static final String SessionData="LoginData";
  // Nothing sets it: a session answers it from the list of administrators each time (isAdmin)
  public static final String SessionAdmin="Admin";
  public static final String SessionMonitor="HardwareMonitoring";
  public static final String MediaList="media";
  public static final String ID="id";
  public static final String Progress="progress";
  public static final String Update="last";
  public static final String PropAdmin="Administrators";
  public static final String PropAuth="Authentication";
  public static final String PropOllamaUrl="OllamaUrl";
  public static final String PropApiKey="ApiKey";
  public static final String PropLlmProviders="LlmProviders";
  public static final String PropInternalModel="InternalModel";
  public static final String PropAllowedUsers="AllowedUsers";
  public static final String PropModelFilters="ModelFilters";
  public static final String ROOTFOLDER="root";
  public static final String MULTIPART_FORMDATA_TYPE = "multipart/form-data";
  public static final String DEFAULT_TYPE = "text/html; charset=utf-8";

  private static volatile Map<String, Object> data=new HashMap<>();
  private static final JSON json = new JSON();
  private static Resources resources;
  private static boolean started=false;

  private static String readVersion()
  {
    try (InputStream in=Aether.class.getResourceAsStream("version.txt"))
    {
      if (in!=null) return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim().replaceFirst("^v(?=\\d)","");
    }catch (IOException e) {}
    return "development";
  }

  public static Object[] getProperties(String key)
  {
    return (Object[])data.get(key);
  }
  
  public static void setProperties(String key, Object[] value)
  {
    put(key,value);
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> getProperty(String key)
  {
    return (Map<String, Object>)data.get(key);
  }
  
  public static void setProperty(String key, Map<String, Object> value)
  {
    put(key,value);
  }

  // Every request asks who may be signed in: it reads a whole map, never one that is being changed
  private static synchronized void put(String key, Object value)
  {
    Map<String, Object> next=new HashMap<>(data);
    next.put(key,value);
    data=next;
    // What the server has made for itself is used until the next start all the same
    try { saveData(next); } catch (IOException e) {}
  }

  // What somebody changes in the settings: all of it is stored when this returns. Otherwise nothing has changed, and the
  // exception says why, in words for the page
  public static synchronized void save(Map<String, Object> changes) throws IOException
  {
    Map<String, Object> next=new HashMap<>(data);
    next.putAll(changes);
    try { saveData(next); } catch (IOException e) { throw new IOException("the server cannot write "+jsonFile+" ("+reason(e)+")",e); }
    data=next;
  }

  // Of two who sign in to a new server at the same moment, one becomes the administrator
  public static synchronized void saveFirstAdministrator(String email) throws IOException
  {
    Object[] there=getProperties(PropAdmin);
    if (there==null || there.length==0) save(Map.of(PropAdmin,new Object[]{email}));
  }

  // What the system says about a file it did not write, without the file's name
  public static String reason(IOException e)
  {
    if (e instanceof AccessDeniedException) return "no permission";
    String said=e instanceof FileSystemException ? ((FileSystemException)e).getReason() : e.getMessage();
    return said==null ? e.getClass().getSimpleName() : said;
  }

  // Who may sign in, and stay signed in: the administrators and the people under "Allowed Users" in the settings, nobody
  // else. With --local the printed key lets in, and there is only the person at this computer
  public static boolean isAllowed(String email)
  {
    return LocalMode.isOn() || isListed(PropAdmin,email) || isListed(PropAllowedUsers,email);
  }

  // What a session answers for SessionAdmin. Never remembered: whoever is taken off the list has no administrator's rights
  // from then on, not in a page that is open and not in a run of the AI that goes on
  public static boolean isAdmin(String issSubId, String email)
  {
    return LocalMode.isOn() && LocalMode.isUser(issSubId) || isListed(PropAdmin,email);
  }

  // Whether an address is on a list of aether.json. Capitals do not matter, but only in plain letters: ignoring case, Java
  // takes the Turkish ı for an i, and that would be somebody else's address
  public static boolean isListed(String key, String email)
  {
    Object[] list=getProperties(key);
    if (list==null || email==null) return false;
    for (Object entry:list)
    {
      if (!(entry instanceof String)) continue;
      String address=((String)entry).trim();
      if (address.equals(email) || address.equalsIgnoreCase(email) && (address+email).chars().allMatch(c -> c<128)) return true;
    }
    return false;
  }

  @SuppressWarnings("unchecked")
  public static void reloadProperty()
  {
    try
    {
      File file=new File(jsonFile);
      if (file.exists())
      {
        try (Reader reader=new FileReader(file, StandardCharsets.UTF_8))
        {
          data=(Map<String, Object>)json.parse(new JSON.ReaderSource(reader));
          ing.aether.data.ProviderManager.initialize();
        }
      }
    }catch (IOException e)
    {
      e.printStackTrace(System.out);
    }
  }

  // Never written in place: a crash or a full disk meanwhile would leave an empty file, and with it go the lists and the
  // key all encrypted files need
  private static void saveData(Map<String, Object> next) throws IOException
  {
    try
    {
      ing.aether.tools.VibedCrypto.replace(new File(jsonFile), json.toJSON(next).getBytes(StandardCharsets.UTF_8));
      ing.aether.data.ProviderManager.initialize();
    }catch (IOException e)
    {
      System.out.println("WARN: "+jsonFile+" could not be saved: "+e);
      throw e;
    }
  }

  // The files inside the web application (agents, pages, scripts)
  public static Resources resources()
  {
    return resources;
  }

  public static synchronized void start(Resources webResources)
  {
    if (started) return;
    started=true;
    resources=webResources;
    // The server's key first: everything below reads or writes encrypted files
    SessionTracker.init();
    registerCommands();
    ing.aether.tools.ai.AgentWorker.loadAgents(resources);
    // Runs interrupted by the previous shutdown come back as parked, resumable runs
    ing.aether.tools.ai.run.RunManager.init();
    SessionStore.start();
    ing.aether.tools.ai.run.Scheduler.start();
    System.out.println("Aether Initialize, version: "+version);
  }

  public static synchronized void stop()
  {
    if (!started) return;
    started=false;
    // Logins are written while the user data is still in memory
    ing.aether.tools.ai.run.Scheduler.stop();
    SessionStore.stop();
    SessionTracker.shutdown();
  }

  // The request handlers: every class of ing.aether.beans that carries @CommandRegister. Their names come from
  // beans.list, which build.sh writes; without it (classes compiled by an IDE into a folder) the folder is read
  private static void registerCommands()
  {
    Set<String> names=new HashSet<>();
    try (InputStream in=BeanObject.class.getResourceAsStream("beans.list"))
    {
      if (in!=null)
      {
        BufferedReader reader=new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        for (String line=reader.readLine();line!=null;line=reader.readLine()) if (!line.trim().isEmpty()) names.add(line.trim());
      }
    }catch (IOException e)
    {
      System.out.println("WARN: beans.list not readable: "+e.getMessage());
    }
    if (names.isEmpty())
    {
      java.net.URL own=BeanObject.class.getResource("BeanObject.class");
      if (own!=null && "file".equals(own.getProtocol()))
      {
        try
        {
          String[] files=new File(own.toURI()).getParentFile().list();
          if (files!=null) for (String file:files) if (file.endsWith(".class") && file.indexOf('$')<0) names.add(file.substring(0,file.length()-6));
        }catch (Exception e)
        {
          System.out.println("WARN: beans folder not readable: "+e.getMessage());
        }
      }
    }
    names.add("BeanObject");
    int registered=0;
    for (String name:names)
    {
      try
      {
        Class<?> beanClass=Class.forName("ing.aether.beans."+name);
        if (!BeanObject.class.isAssignableFrom(beanClass)) continue;
        for (CommandRegister annotation:beanClass.getAnnotationsByType(CommandRegister.class))
        {
          Command.register(annotation.value(),beanClass,annotation.accessType(),annotation.createSession(),annotation.preventCache(),annotation.postOnly());
          registered++;
        }
      }catch (ClassNotFoundException|LinkageError e)
      {
        System.out.println("WARN: request handler "+name+" not loaded: "+e);
      }
    }
    if (registered==0) System.out.println("ERROR: no request handlers found: every page will show the welcome screen");
  }
}
