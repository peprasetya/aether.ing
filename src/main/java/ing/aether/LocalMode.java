package ing.aether;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;

import ing.aether.data.LocalFolder;
import ing.aether.web.WebRequest;
import ing.aether.web.WebSession;

/**
 * Aether for the person at this computer:  java -jar aether.war --local (folder)  works on one folder of the disk,
 * without Google and without setting anything up. Whoever opens it can change those files, so it is guarded twice.
 * It listens to this computer only and answers no request that came through a proxy or under another host's name
 * (a web page can point its own name at 127.0.0.1). And a browser is let in by the key that is printed where the
 * program was started, which other users and programs of the computer do not see.
 */
public class LocalMode
{
  public static final String USER = "local|this-computer";
  public static final String EMAIL = "you@this-computer";
  public static final String STORAGE = "This computer";

  private static volatile File folder;
  private static volatile String key;

  public static boolean isOn()
  {
    return folder != null;
  }

  public static boolean isUser(String issSubId)
  {
    return USER.equals(issSubId);
  }

  // Null when all is well, else what is wrong
  public static String start(File wanted, String host) throws IOException
  {
    if (!InetAddress.getByName(host).isLoopbackAddress()) return "--local is for this computer only: leave out --host.";
    if (!wanted.isDirectory()) return "There is no folder " + wanted.getAbsolutePath() + ".";
    byte[] random = new byte[24];
    new SecureRandom().nextBytes(random);
    StringBuilder hex = new StringBuilder();
    for (byte b : random) hex.append(String.format("%02x", b));
    key = hex.toString();
    folder = wanted.getCanonicalFile();
    return null;
  }

  public static String address(int port)
  {
    return "http://localhost:" + port + "/local?key=" + key;
  }

  // A request that did not come straight from a browser of this computer
  public static boolean refuses(WebRequest request)
  {
    if (!isOn()) return false;
    for (String header : new String[] { "Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto", "X-Real-IP", "CF-Connecting-IP", "Via" }) if (request.getHeader(header) != null) return true;
    String host = request.getHeader("Host");
    if (host == null || !host.toLowerCase().matches("(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?")) return true;
    try
    {
      return !InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
    }
    catch (IOException e)
    {
      return true;
    }
  }

  public static boolean opens(String given)
  {
    return isOn() && given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
  }

  public static void login(WebSession session)
  {
    session.setAttribute(Aether.SessionEmail, EMAIL);
    session.setAttribute(Aether.SessionAccountID, USER);
    session.setAttribute(Aether.SessionLoginProvider, "L");
    session.setAttribute(Aether.SessionAdmin, Boolean.TRUE);
    SessionTracker.sessionCheck(session);
    // The folder is a project of its own: the AI can start working in it at once
    if (session.getAttribute("workingDirectory") == null) session.setAttribute("workingDirectory", STORAGE + "/" + folder.getName());
  }

  // Called when the user's data is loaded, after every restart
  public static void registerStorage(String issSubId)
  {
    if (isOn() && isUser(issSubId)) SessionTracker.registerProvider(issSubId, STORAGE, new LocalFolder(EMAIL, folder, STORAGE));
  }

  // The settings lie beside aether.json: here the computer is the user's own. They can hold an SSH key
  public static File settingsFile()
  {
    return new File(ing.aether.tools.VibedCrypto.dataDir(), ing.aether.data.UserSettings.SETTINGS_FILENAME);
  }
}
