package ing.aether.server;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.LocalFileProvider;
import ing.aether.data.UserSettings;
import ing.aether.web.SessionStore;
import ing.aether.web.WebSession;

/**
 * Tests only: Aether's own server with logins that need no Google. Every user sees one folder of the disk as the
 * storage "Projects". Commands on stdin, one answer line each:
 *   login (user) (folder) [admin]   -> LOGIN (session id)
 *   end (session id)                -> ENDED, as when a login expires
 */
public class TestServer
{
  private static Map<String, Map<String, Object>> users;

  @SuppressWarnings("unchecked")
  public static void main(String[] args) throws Exception
  {
    Main.run(null, new String[] { "--webapp", args[0], "--port", args[1] });
    Field field = SessionTracker.class.getDeclaredField("jsonMap");
    field.setAccessible(true);
    users = (Map<String, Map<String, Object>>) field.get(null);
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
    }
    System.exit(0);
  }

  private static String login(String user, String folder, boolean admin)
  {
    String id = "test|" + user, email = user + "@example.org";
    if (!users.containsKey(id))
    {
      Map<String, Object> settings = new HashMap<>();
      settings.put("providers", new ArrayList<Object>());
      Map<String, Object> data = SessionTracker.loadUserJsonData(id);
      data.put(UserSettings.KEY_SETTINGS, settings);
      data.put(UserSettings.KEY_SETTINGS_FILE_ID, "no-drive");
      users.put(id, data);
    }
    WebSession session = SessionStore.create();
    session.setAttribute(Aether.SessionEmail, email);
    session.setAttribute(Aether.SessionAccountID, id);
    session.setAttribute(Aether.SessionLoginProvider, "M");
    if (admin) session.setAttribute(Aether.SessionAdmin, Boolean.TRUE);
    SessionTracker.registerProvider(id, "Projects", new LocalFileProvider(email, new File(folder).getAbsolutePath(), "Projects"));
    return session.getId();
  }
}
