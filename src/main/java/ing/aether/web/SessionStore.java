package ing.aether.web;

import java.io.File;
import java.io.StringReader;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.tools.JSON;
import ing.aether.tools.VibedCrypto;

/**
 * Aether's own browser sessions, the same in a container and alone: the container's sessions are not used.
 *
 * A session is found by the "aether_session" cookie, a random id the browser cannot guess. Everything a
 * session holds lives in memory only, with one exception: who is logged in (LOGIN_ATTRIBUTES). Those few values
 * are written, encrypted with the server's key, to aether.sessions.vibed beside the other .vibed files, so a
 * restart does not log anyone out. The file is rewritten when a login attribute changes and when the server stops.
 */
public class SessionStore
{
  public static final String COOKIE = "aether_session";
  // Seconds without a request after which a session ends
  public static final int MAX_INACTIVE_SECONDS = 480 * 60;
  // A session nobody has logged in to (any visitor without a cookie gets one) ends much sooner, and only so many
  // of them are kept: a flood of requests without a cookie cannot fill the memory
  public static final int ANONYMOUS_INACTIVE_SECONDS = 10 * 60;
  public static final int MAX_ANONYMOUS = 10000;
  private static final long SWEEP_MINUTES = 5;
  private static final String FILE = "aether.sessions.vibed";
  private static final String KEY_DOMAIN = "sessions";
  private static final Set<String> LOGIN_ATTRIBUTES = new HashSet<>(Arrays.asList(Aether.SessionEmail, Aether.SessionAccountID, Aether.SessionLoginProvider, Aether.SessionMonitor));

  private static final Map<String, Stored> sessions = new ConcurrentHashMap<>();
  private static final SecureRandom random = new SecureRandom();
  private static final JSON json = new JSON();
  private static final Object fileLock = new Object();
  private static ScheduledExecutorService sweeper;
  private static volatile long lastSaved = 0;
  // How many sessions with a login the last count found: what the map may hold beyond MAX_ANONYMOUS
  private static volatile int loggedInSeen = 0;

  private static class Stored implements WebSession
  {
    final String id;
    final long created;
    volatile long lastAccessed;
    volatile int maxInactive = MAX_INACTIVE_SECONDS;
    volatile boolean valid = true;
    final Map<String, Object> attributes = new ConcurrentHashMap<>();

    Stored(String id, long created, long lastAccessed)
    {
      this.id = id;
      this.created = created;
      this.lastAccessed = lastAccessed;
    }

    private void check()
    {
      if (!valid) throw new IllegalStateException("Session " + id.substring(0, 8) + "… was invalidated");
    }

    boolean loggedIn()
    {
      return attributes.get(Aether.SessionAccountID) != null;
    }

    // Signed in once, but not, or no longer, one of those who may
    boolean refused()
    {
      return loggedIn() && !Aether.isAllowed((String) attributes.get(Aether.SessionEmail));
    }

    boolean expired(long now)
    {
      if (maxInactive >= 0 && now - lastAccessed > maxInactive * 1000L) return true;
      return !loggedIn() && now - lastAccessed > ANONYMOUS_INACTIVE_SECONDS * 1000L;
    }

    @Override
    public String getId()
    {
      return id;
    }

    @Override
    public Object getAttribute(String name)
    {
      check();
      if (Aether.SessionAdmin.equals(name)) return Aether.isAdmin((String) attributes.get(Aether.SessionAccountID), (String) attributes.get(Aether.SessionEmail));
      return name == null ? null : attributes.get(name);
    }

    @Override
    public void setAttribute(String name, Object value)
    {
      check();
      if (name == null) return;
      if (value == null)
      {
        removeAttribute(name);
        return;
      }
      Object before = attributes.put(name, value);
      if (LOGIN_ATTRIBUTES.contains(name) && !value.equals(before)) save();
    }

    @Override
    public void removeAttribute(String name)
    {
      check();
      if (name == null) return;
      if (attributes.remove(name) != null && LOGIN_ATTRIBUTES.contains(name)) save();
    }

    @Override
    public Enumeration<String> getAttributeNames()
    {
      check();
      return Collections.enumeration(new ArrayList<>(attributes.keySet()));
    }

    @Override
    public long getCreationTime()
    {
      check();
      return created;
    }

    @Override
    public long getLastAccessedTime()
    {
      check();
      return lastAccessed;
    }

    @Override
    public int getMaxInactiveInterval()
    {
      check();
      return maxInactive;
    }

    @Override
    public void setMaxInactiveInterval(int seconds)
    {
      check();
      maxInactive = seconds;
    }

    @Override
    public void invalidate()
    {
      check();
      end(this);
      // A shell would go on, for whoever uses this browser next
      ing.aether.socket.TerminalSocket.closeFor(id);
      save();
    }
  }

  // The listeners still read the session's attributes, so it stops being valid only after them
  private static void end(Stored session)
  {
    if (sessions.remove(session.id) == null) return;
    try
    {
      SessionTracker.sessionDestroyed(session);
    }
    catch (Exception e)
    {
      System.out.println("WARN: session end not fully handled: " + e);
    }
    session.valid = false;
    session.attributes.clear();
  }

  // The session a request's Cookie header names, if it still lives; a request counts as use. Every request and every
  // socket gets its session here, so this is where a login ends whose user may no longer be signed in
  public static WebSession find(String cookieHeader)
  {
    String id = cookieValue(cookieHeader, COOKIE);
    if (id == null) return null;
    Stored session = sessions.get(id);
    if (session == null) return null;
    long now = System.currentTimeMillis();
    if (session.expired(now) || session.refused())
    {
      end(session);
      save();
      return null;
    }
    session.lastAccessed = now;
    return session;
  }

  // The lists of who may sign in have changed: whoever is on none any more is signed out now, in every browser, with the
  // sockets and the terminal that are open
  public static void endRefused()
  {
    boolean ended = false;
    for (Stored session : new ArrayList<>(sessions.values()))
    {
      if (!session.refused()) continue;
      end(session);
      ing.aether.socket.SocketRouter.endSession(session.id);
      ended = true;
    }
    if (ended) save();
  }

  public static boolean alive(WebSession session)
  {
    return session instanceof Stored && ((Stored) session).valid;
  }

  // Whether a login is over, also while what belongs to it is still being put away
  public static boolean ended(WebSession session)
  {
    return session instanceof Stored && sessions.get(((Stored) session).id) != session;
  }

  public static WebSession create()
  {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    StringBuilder id = new StringBuilder();
    for (byte b : bytes) id.append(String.format("%02x", b));
    long now = System.currentTimeMillis();
    Stored session = new Stored(id.toString(), now, now);
    if (sessions.size() >= MAX_ANONYMOUS + loggedInSeen) trim(now);
    sessions.put(session.id, session);
    SessionTracker.sessionCreated(session);
    return session;
  }

  // Too many sessions without a login: the expired ones go, and if that is not enough the tenth that was used
  // longest ago, so the next nine hundred visitors do not each cause a count
  private static synchronized void trim(long now)
  {
    List<Stored> anonymous = new ArrayList<>();
    int loggedIn = 0;
    for (Stored session : new ArrayList<>(sessions.values()))
    {
      if (session.loggedIn()) loggedIn++;
      else if (session.expired(now)) end(session);
      else anonymous.add(session);
    }
    loggedInSeen = loggedIn;
    int surplus = anonymous.size() - (MAX_ANONYMOUS - MAX_ANONYMOUS / 10);
    if (anonymous.size() < MAX_ANONYMOUS || surplus <= 0) return;
    // The times are read once: requests go on changing them while this sorts
    long[][] byUse = new long[anonymous.size()][];
    for (int i = 0; i < byUse.length; i++) byUse[i] = new long[] { anonymous.get(i).lastAccessed, i };
    Arrays.sort(byUse, (x, y) -> Long.compare(x[0], y[0]));
    for (int i = 0; i < surplus; i++) end(anonymous.get((int) byUse[i][1]));
    System.out.println("WARN: more than " + MAX_ANONYMOUS + " sessions without a login, the " + surplus + " used longest ago were ended");
  }

  // The Set-Cookie value for a new session. No Max-Age: it ends with the browser, as the container's cookie did.
  // HttpOnly keeps scripts away from it; SameSite=Lax keeps it off requests that other sites start
  public static String cookie(String id, boolean secure)
  {
    return COOKIE + "=" + id + "; Path=/; HttpOnly; SameSite=Lax" + (secure ? "; Secure" : "");
  }

  public static String cookieValue(String cookieHeader, String name)
  {
    if (cookieHeader == null) return null;
    for (String part : cookieHeader.split(";"))
    {
      String pair = part.trim();
      int eq = pair.indexOf('=');
      if (eq > 0 && pair.substring(0, eq).trim().equals(name))
      {
        String value = pair.substring(eq + 1).trim();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) value = value.substring(1, value.length() - 1);
        return value.isEmpty() ? null : value;
      }
    }
    return null;
  }

  // ---------- start, stop, expiry ----------

  // After the server's key is ready (SessionTracker.init): brings back who was logged in
  public static synchronized void start()
  {
    load();
    if (sweeper != null) return;
    sweeper = Executors.newSingleThreadScheduledExecutor(r ->
    {
      Thread t = new Thread(r, "aether-session-sweeper");
      t.setDaemon(true);
      return t;
    });
    sweeper.scheduleWithFixedDelay(SessionStore::sweep, SWEEP_MINUTES, SWEEP_MINUTES, TimeUnit.MINUTES);
  }

  public static synchronized void stop()
  {
    if (sweeper != null) sweeper.shutdownNow();
    sweeper = null;
    save();
    sessions.clear();
  }

  private static void sweep()
  {
    try
    {
      long now = System.currentTimeMillis();
      boolean ended = false;
      boolean used = false;
      for (Stored session : new ArrayList<>(sessions.values()))
      {
        if (session.expired(now))
        {
          end(session);
          ended = true;
        }
        else if (session.lastAccessed > lastSaved && session.attributes.get(Aether.SessionAccountID) != null) used = true;
      }
      // Also when a login was merely used: the file holds each session's time of last use, and after a crash a
      // session whose time on file is a working day old would be taken for expired
      if (ended || used) save();
    }
    catch (Throwable t)
    {
      System.out.println("WARN: session sweep failed: " + t);
    }
  }

  // ---------- the file ----------

  // Sessions nobody is logged in to are not worth keeping: the browser gets a new one on its next request
  private static void save()
  {
    if (!VibedCrypto.isReady()) return;
    synchronized (fileLock)
    {
      try
      {
        lastSaved = System.currentTimeMillis();
        List<Map<String, Object>> list = new ArrayList<>();
        for (Stored session : sessions.values())
        {
          if (!session.valid || session.attributes.get(Aether.SessionAccountID) == null) continue;
          Map<String, Object> login = new HashMap<>();
          for (String name : LOGIN_ATTRIBUTES)
          {
            Object value = session.attributes.get(name);
            if (value instanceof String || value instanceof Boolean) login.put(name, value);
          }
          Map<String, Object> entry = new HashMap<>();
          entry.put("id", session.id);
          entry.put("created", session.created);
          entry.put("lastAccessed", session.lastAccessed);
          entry.put("maxInactive", session.maxInactive);
          entry.put("login", login);
          list.add(entry);
        }
        VibedCrypto.writeSealedFile(new File(VibedCrypto.dataDir(), FILE), VibedCrypto.serverKey(KEY_DOMAIN), FILE, json.toJSON(list));
      }
      catch (Exception e)
      {
        System.out.println("WARN: logins not saved for the next start: " + e.getMessage());
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static void load()
  {
    if (!VibedCrypto.isReady()) return;
    synchronized (fileLock)
    {
      try
      {
        String text = VibedCrypto.readSealedFile(new File(VibedCrypto.dataDir(), FILE), VibedCrypto.serverKey(KEY_DOMAIN), FILE);
        if (text == null) return;
        Object parsed = json.parse(new JSON.ReaderSource(new StringReader(text)));
        if (!(parsed instanceof Object[])) return;
        long now = System.currentTimeMillis();
        int restored = 0;
        for (Object o : (Object[]) parsed)
        {
          if (!(o instanceof Map)) continue;
          Map<String, Object> entry = (Map<String, Object>) o;
          if (!(entry.get("id") instanceof String) || !(entry.get("login") instanceof Map)) continue;
          String id = (String) entry.get("id");
          if (sessions.containsKey(id)) continue;
          Stored session = new Stored(id, number(entry.get("created"), now), number(entry.get("lastAccessed"), now));
          session.maxInactive = (int) number(entry.get("maxInactive"), MAX_INACTIVE_SECONDS);
          if (session.expired(now)) continue;
          for (Map.Entry<String, Object> e : ((Map<String, Object>) entry.get("login")).entrySet()) if (LOGIN_ATTRIBUTES.contains(e.getKey()) && e.getValue() != null) session.attributes.put(e.getKey(), e.getValue());
          sessions.put(id, session);
          SessionTracker.sessionCreated(session);
          restored++;
        }
        System.out.println("SessionStore: " + restored + " login session(s) restored");
      }
      catch (Exception e)
      {
        System.out.println("WARN: saved logins not readable, everyone logs in again: " + e.getMessage());
      }
    }
  }

  private static long number(Object value, long otherwise)
  {
    return value instanceof Number ? ((Number) value).longValue() : otherwise;
  }
}
