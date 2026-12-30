package ing.aether.server;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.DropboxProvider;
import ing.aether.data.GoogleDriveProvider;
import ing.aether.data.LocalFileProvider;
import ing.aether.data.UserSettings;
import ing.aether.test.StorageTests.FakeDrive;
import ing.aether.tools.JSON;
import ing.aether.web.SessionStore;
import ing.aether.web.WebSession;

/**
 * Tests only: Aether's own server with logins that need no Google. Every user sees one folder of the disk as the
 * storage "Projects". Commands on stdin, one answer line each:
 *   login (user) (folder) [admin]   -> LOGIN (session id); the user is allowed, or an administrator, from then on
 *   provider (address)              -> who signs people in instead of Google: the address of its configuration. As
 *                                      provider M the same without the question for a Drive that follows a Google login
 *   drive (user) (open|full)        -> the user's settings have a place from now on, a Google Drive in memory. While it is
 *                                      full it takes no change
 *   settings (user)                 -> what that Drive has of the settings
 *   dropbox (address)               -> who plays Dropbox, so that one can be connected. "off" for nobody again
 *   tokens (account id)             -> what the user's encrypted file has: what is left of the tokens after a restart
 *   end (session id)                -> true, as when a login expires
 * Who has signed in is written down in test-users: a server that is started again on the same data knows their storages.
 *   wake                            -> how many schedules there are; all of them are due now
 */
public class TestServer
{
  private static Map<String, Map<String, Object>> users;
  // The data of everybody who signed in: Aether forgets it after their last logout and has it from their Google Drive again
  private static final Map<String, Map<String, Object>> kept = new HashMap<>();
  private static final Map<String, FakeDrive> drives = new HashMap<>();
  // Where the configuration of Google's sign-in is, for a server that was set up as people do it
  private static volatile String google;

  @SuppressWarnings("unchecked")
  public static void main(String[] args) throws Exception
  {
    URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler()
    {
      @Override protected URLConnection openConnection(URL url) throws IOException
      {
        if (google == null || !List.of("accounts.google.com", "www.googleapis.com").contains(url.getHost())) throw new IOException("the tests go to no other server: " + url.getHost());
        return (url.getPath().endsWith("/openid-configuration") ? java.net.URI.create(google) : java.net.URI.create(google).resolve(url.getFile())).toURL().openConnection();
      }
    });
    Field field = SessionTracker.class.getDeclaredField("jsonMap");
    field.setAccessible(true);
    users = (Map<String, Map<String, Object>>) field.get(null);
    // Before the first request can come
    File known = new File("test-users");
    if (known.exists()) for (String line : java.nio.file.Files.readAllLines(known.toPath())) storage(line.split(" ")[0], line.split(" ")[1], new HashMap<>());
    Main.run(null, new String[] { "--webapp", args[0], "--port", args[1] });
    // There is no Google Drive the storages could come back from when nobody is signed in for a moment
    for (String id : kept.keySet()) SessionTracker.pinUser(id);
    System.out.println("TEST-READY");
    BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
    for (String line; (line = in.readLine()) != null; )
    {
      String[] word = line.trim().split(" ");
      if ("login".equals(word[0])) System.out.println("TEST-ANSWER " + login(word[1], word[2], word.length > 3));
      else if ("end".equals(word[0]))
      {
        WebSession session = SessionStore.find("aether_session=" + word[1]);
        if (session != null) session.invalidate();
        System.out.println("TEST-ANSWER " + (session != null));
      }
      else if ("wake".equals(word[0])) System.out.println("TEST-ANSWER " + wake());
      else if ("provider".equals(word[0])) System.out.println("TEST-ANSWER " + provider(word[1]));
      else if ("drive".equals(word[0])) System.out.println("TEST-ANSWER " + drive(word[1], "full".equals(word[2])));
      else if ("dropbox".equals(word[0])) System.out.println("TEST-ANSWER " + dropbox(word[1]));
      else if ("tokens".equals(word[0])) System.out.println("TEST-ANSWER " + new JSON().toJSON(SessionTracker.loadUserJsonData(line.trim().substring(7))));
      else if ("settings".equals(word[0])) System.out.println("TEST-ANSWER " + new String(drives.get(word[1]).contents.get(kept.get("test|" + word[1]).get(UserSettings.KEY_SETTINGS_FILE_ID)), StandardCharsets.UTF_8));
    }
    System.exit(0);
  }

  @SuppressWarnings("unchecked")
  private static int wake() throws Exception
  {
    Class<?> scheduler = ing.aether.tools.ai.run.Scheduler.class;
    Field wakes = scheduler.getDeclaredField("wakes");
    wakes.setAccessible(true);
    java.util.List<Map<String, Object>> list = (java.util.List<Map<String, Object>>) wakes.get(null);
    for (Map<String, Object> w : list) w.put("next", System.currentTimeMillis() - 1000);
    java.lang.reflect.Method tick = scheduler.getDeclaredMethod("tick");
    tick.setAccessible(true);
    kept.forEach(users::putIfAbsent);
    tick.invoke(null);
    return list.size();
  }

  private static boolean drive(String user, boolean full)
  {
    String id = "test|" + user, email = user + "@example.org", key = "Google Drive " + email;
    FakeDrive drive = drives.get(user);
    if (drive == null)
    {
      drives.put(user, drive = new FakeDrive());
      Map<String, Object> data = kept.get(id);
      data.put(UserSettings.KEY_SETTINGS_FILE_ID, drive.add(UserSettings.SETTINGS_FILENAME, "rootid", "application/json", new JSON().toJSON(data.get(UserSettings.KEY_SETTINGS)).getBytes(StandardCharsets.UTF_8)));
      SessionTracker.registerProvider(id, key, new GoogleDriveProvider(email, key, drive, key));
    }
    drive.refuse = full;
    return full;
  }

  // The administrator's Dropbox app, but at another address than Dropbox's
  private static boolean dropbox(String address)
  {
    boolean on = !"off".equals(address);
    Aether.setProperty(DropboxProvider.PROPERTY, !on ? new HashMap<>() : Map.of(DropboxProvider.KEY_APP_KEY, "test", DropboxProvider.KEY_APP_SECRET, "test", DropboxProvider.KEY_API_URL, address, DropboxProvider.KEY_CONTENT_URL, address, DropboxProvider.KEY_AUTHORIZE_URL, address + "/oauth2/authorize"));
    return on;
  }

  private static boolean provider(String configuration) throws Exception
  {
    google = configuration;
    Field providers = ing.aether.beans.AuthOpenIDBean.class.getDeclaredField("openIds");
    Field until = ing.aether.beans.AuthOpenIDBean.class.getDeclaredField("configCheck");
    providers.setAccessible(true);
    until.setAccessible(true);
    List<Object> list = new ArrayList<>();
    for (char code : new char[] { 'G', 'M' }) list.add(new ing.aether.tools.OpenID(code, null, configuration, "test", "test", "openid email profile drive", "", ""));
    providers.set(null, list);
    until.set(null, Long.MAX_VALUE);
    return true;
  }

  private static void allow(String list, String email)
  {
    if (Aether.isListed(list, email)) return;
    List<Object> people = new ArrayList<>();
    if (Aether.getProperties(list) != null) people.addAll(Arrays.asList(Aether.getProperties(list)));
    people.add(email);
    Aether.setProperties(list, people.toArray());
  }

  private static String login(String user, String folder, boolean admin) throws IOException
  {
    String id = "test|" + user, email = user + "@example.org";
    allow(admin ? Aether.PropAdmin : Aether.PropAllowedUsers, email);
    storage(user, folder, null);
    java.nio.file.Files.write(new File("test-users").toPath(), List.of(user + " " + folder), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    WebSession session = SessionStore.create();
    session.setAttribute(Aether.SessionEmail, email);
    session.setAttribute(Aether.SessionAccountID, id);
    session.setAttribute(Aether.SessionLoginProvider, "M");
    return session.getId();
  }

  private static void storage(String user, String folder, Map<String, Object> data)
  {
    String id = "test|" + user;
    if (kept.containsKey(id)) users.putIfAbsent(id, kept.get(id));
    if (!users.containsKey(id))
    {
      Map<String, Object> settings = new HashMap<>();
      settings.put("providers", new ArrayList<Object>());
      if (data == null) data = SessionTracker.loadUserJsonData(id);
      data.put(UserSettings.KEY_SETTINGS, settings);
      data.put(UserSettings.KEY_SETTINGS_FILE_ID, "no-drive");
      users.put(id, data);
      kept.put(id, data);
    }
    SessionTracker.registerProvider(id, "Projects", new LocalFileProvider(user + "@example.org", new File(folder).getAbsolutePath(), "Projects"));
  }
}
