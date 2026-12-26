package ing.aether.data;

import java.util.*;
import java.util.concurrent.*;

import ing.aether.tools.JSON;

import ing.aether.Aether;
import ing.aether.socket.AetherWebSocket;
import ing.aether.web.WebSession;
import ing.aether.web.WebSocket;

/**
 * Keeps the explorers up to date without reloading the tree. Every open explorer reports the folders it shows
 * expanded (WebSocket "tree_watch"); this service lists those folders, remembers what it saw, and when a folder
 * changes sends only the difference ("tree_change": items added and removed) to all explorers of that user, who
 * patch the matching rows in place.
 *
 * What triggers a new listing:
 * - Google Drive: the changes feed, asked every tick, names the folders that changed.
 * - Local disk: Java's watch service, asked every tick.
 * - SSH / SFTP (and any provider without a feed): every watched folder is listed again each tick and compared.
 * - Aether's own operations (explorer rename, move, delete, new; AI file tools): refresh(...) right after.
 *
 * Users with no visible explorer are skipped; their next tick after coming back catches up from the last listing.
 * Listing runs on background threads, one for each user that is asked for (see locked), so a slow server of one user
 * does not hold up the explorers of the others and a user's remembered listings need no further locking.
 */
public class TreeWatcher
{
  private static final long TICK_SECONDS = 10;
  private static final int MAX_FOLDERS = 60;
  // Listings outlive a dropped socket for a while: a phone that slept reconnects and is sent what changed meanwhile
  private static final long KEEP_MILLIS = 15 * 60 * 1000L;

  private static class Watch
  {
    final WebSocket ws;
    final WebSession http;
    final String issSubId;
    volatile Set<String> folders;

    Watch(WebSocket ws, WebSession http, String issSubId, Set<String> folders)
    {
      this.ws = ws;
      this.http = http;
      this.issSubId = issSubId;
      this.folders = folders;
    }
  }

  // One entry per open explorer socket
  private static final Map<String, Watch> watches = new ConcurrentHashMap<>();
  // issSubId -> folder path -> item path -> item, the last listing each user was sent
  private static final Map<String, Map<String, Map<String, Map<String, Object>>>> listings = new ConcurrentHashMap<>();
  // Change-feed position or watch service of each provider instance
  private static final Map<FileProvider, Map<String, Object>> feedState = Collections.synchronizedMap(new WeakHashMap<>());
  private static final String ASKED = "asked";
  // issSubId -> last time the user had an explorer open
  private static final Map<String, Long> lastSeen = new ConcurrentHashMap<>();
  // One lock per user: the listings of a user are read and written by one thread at a time
  private static final Map<String, Object> locks = new ConcurrentHashMap<>();
  // Users whose tick is still listing (a slow SSH server): they are skipped until it is done
  private static final Set<String> polling = ConcurrentHashMap.newKeySet();
  // The clock, and the threads that ask the storages: as many as are waiting for one, so that a slow server delays
  // nobody else. A user has one at a time (see polling)
  private static volatile ScheduledExecutorService clock;
  private static volatile ExecutorService worker;
  private static volatile boolean stopped = false;

  // Null once the web application is stopping
  private static ExecutorService worker()
  {
    if (worker != null || stopped) return worker;
    synchronized (TreeWatcher.class)
    {
      if (worker == null && !stopped)
      {
        ThreadFactory threads = r ->
        {
          Thread t = new Thread(r, "aether-tree-watcher");
          t.setDaemon(true);
          return t;
        };
        clock = Executors.newSingleThreadScheduledExecutor(threads);
        clock.scheduleWithFixedDelay(TreeWatcher::tick, TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
        worker = Executors.newCachedThreadPool(threads);
      }
    }
    return worker;
  }

  private static void locked(String issSubId, Runnable work)
  {
    synchronized (locks.computeIfAbsent(issSubId, k -> new Object()))
    {
      work.run();
    }
  }

  // The web application stops (also on every hot redeploy): end the threads and the local watch services, which
  // would otherwise live on and keep the old classes loaded
  public static void shutdown()
  {
    ExecutorService w;
    ScheduledExecutorService c;
    synchronized (TreeWatcher.class)
    {
      stopped = true;
      w = worker;
      worker = null;
      c = clock;
      clock = null;
    }
    if (c != null) c.shutdownNow();
    if (w != null) w.shutdownNow();
    watches.clear();
    List<Map<String, Object>> states;
    synchronized (feedState)
    {
      states = new ArrayList<>(feedState.values());
      feedState.clear();
    }
    for (Map<String, Object> state : states) end(state);
  }

  private static void end(Map<String, Object> state)
  {
    for (Object o : state.values()) if (o instanceof AutoCloseable) try { ((AutoCloseable) o).close(); } catch (Exception e) {}
  }

  // The folders one explorer shows expanded, as full paths ("<provider>/<path>", or just "<provider>")
  public static void watch(WebSocket ws, WebSession http, Object folders)
  {
    String issSubId;
    try
    {
      issSubId = (String) http.getAttribute(Aether.SessionAccountID);
    } catch (IllegalStateException e)
    {
      return;
    }
    if (issSubId == null) return;
    Set<String> set = new LinkedHashSet<>();
    Collection<?> list = folders instanceof Object[] ? Arrays.asList((Object[]) folders) : folders instanceof Collection ? (Collection<?>) folders : Collections.emptyList();
    for (Object o : list) if (o != null && set.size() < MAX_FOLDERS) set.add(o.toString());
    boolean reconnected = !watches.containsKey(ws.getId()) && listings.containsKey(issSubId);
    watches.put(ws.getId(), new Watch(ws, http, issSubId, set));
    lastSeen.put(issSubId, System.currentTimeMillis());
    // A folder seen for the first time is listed now, so the first change can already be compared; a socket
    // that comes back is sent what changed while it was away
    ExecutorService w = worker();
    if (w == null) return;
    try
    {
      w.execute(() -> locked(issSubId, () ->
      {
        if (reconnected) poll(issSubId);
        else baseline(issSubId);
      }));
    } catch (RejectedExecutionException e) {}
  }

  public static void unwatch(WebSocket ws)
  {
    watches.remove(ws.getId());
  }

  // After Aether itself changed files: compare the given folders now (all watched folders of the user when none
  // are given) instead of at the next tick. Waits a moment so the change reaches the explorers before the
  // request that made it answers
  public static void refresh(WebSession http, Collection<String> folders)
  {
    String issSubId;
    try
    {
      issSubId = (String) http.getAttribute(Aether.SessionAccountID);
    } catch (IllegalStateException e)
    {
      return;
    }
    if (issSubId == null || !listings.containsKey(issSubId)) return;
    Set<String> only = folders == null || folders.isEmpty() ? null : new HashSet<>(folders);
    ExecutorService w = worker();
    if (w == null) return;
    try
    {
      Future<?> f = w.submit(() -> locked(issSubId, () -> compare(issSubId, only)));
      f.get(8, TimeUnit.SECONDS);
    } catch (Exception e) {}
  }

  public static void refresh(WebSession http, String folder)
  {
    refresh(http, folder == null ? null : Collections.singletonList(folder));
  }

  // The folder that holds a full path: "<provider>/a/b.txt" -> "<provider>/a"; a top-level item -> "<provider>"
  public static String parentOf(String fullPath)
  {
    if (fullPath == null) return null;
    int slash = fullPath.lastIndexOf('/');
    return slash > 0 ? fullPath.substring(0, slash) : fullPath;
  }

  private static void tick()
  {
    try
    {
      Set<String> users = new HashSet<>();
      for (Watch w : watches.values())
      {
        if (!w.ws.isOpen())
        {
          watches.remove(w.ws.getId());
          continue;
        }
        if (AetherWebSocket.isVisible(w.ws)) users.add(w.issSubId);
      }
      // Forget the listings of users who closed every explorer a while ago
      long now = System.currentTimeMillis();
      for (Watch w : watches.values()) lastSeen.put(w.issSubId, now);
      lastSeen.entrySet().removeIf(e -> now - e.getValue() > KEEP_MILLIS);
      listings.keySet().retainAll(lastSeen.keySet());
      // The watch services of storages nobody looks at any more
      List<Map<String, Object>> unused = new ArrayList<>();
      synchronized (feedState)
      {
        feedState.values().removeIf(state -> now - (Long) state.getOrDefault(ASKED, now) > KEEP_MILLIS && unused.add(state));
      }
      for (Map<String, Object> state : unused) end(state);
      ExecutorService w = worker;
      if (w == null) return;
      for (String user : users)
      {
        if (!polling.add(user)) continue;
        try
        {
          w.execute(() ->
          {
            try
            {
              locked(user, () -> poll(user));
            } catch (Throwable t)
            {
              System.out.println("WARN: TreeWatcher poll failed: " + t);
            } finally
            {
              polling.remove(user);
            }
          });
        } catch (RejectedExecutionException e)
        {
          polling.remove(user);
        }
      }
    } catch (Throwable t)
    {
      System.out.println("WARN: TreeWatcher tick failed: " + t);
    }
  }

  // Folders of one user, grouped by provider, with an WebSession that may open them
  private static class Scope
  {
    WebSession http;
    final Map<FileProvider, Map<String, String>> byProvider = new LinkedHashMap<>(); // provider -> full path -> provider path
  }

  private static Scope scope(String issSubId)
  {
    Scope scope = new Scope();
    Set<String> folders = new LinkedHashSet<>();
    for (Watch w : watches.values())
    {
      if (!issSubId.equals(w.issSubId) || !w.ws.isOpen()) continue;
      folders.addAll(w.folders);
      if (scope.http == null) scope.http = w.http;
    }
    if (scope.http == null) return scope;
    for (String folder : folders)
    {
      try
      {
        PathMap pm = new PathMap("x/" + folder, scope.http);
        if (pm.getProvider() == null) continue;
        scope.byProvider.computeIfAbsent(pm.getProvider(), k -> new LinkedHashMap<>()).put(folder, pm.getSuffix() == null ? "" : pm.getSuffix());
      } catch (IllegalStateException e)
      {
        return new Scope();
      }
    }
    return scope;
  }

  private static Map<String, Map<String, Map<String, Object>>> listingsOf(String issSubId)
  {
    return listings.computeIfAbsent(issSubId, k -> new HashMap<>());
  }

  // First sight of a folder: remember its content without telling anyone; forget folders nobody shows any more
  private static void baseline(String issSubId)
  {
    Scope scope = scope(issSubId);
    Map<String, Map<String, Map<String, Object>>> known = listingsOf(issSubId);
    Set<String> watched = new HashSet<>();
    for (Map.Entry<FileProvider, Map<String, String>> e : scope.byProvider.entrySet())
    {
      for (Map.Entry<String, String> f : e.getValue().entrySet())
      {
        watched.add(f.getKey());
        if (known.containsKey(f.getKey())) continue;
        Map<String, Map<String, Object>> items = list(e.getKey(), f.getKey(), f.getValue());
        if (items != null) known.put(f.getKey(), items);
      }
    }
    known.keySet().retainAll(watched);
  }

  // One tick for one user: ask each provider which folders changed, list those again and send the differences
  private static void poll(String issSubId)
  {
    baseline(issSubId);
    Scope scope = scope(issSubId);
    List<Map<String, Object>> changes = new ArrayList<>();
    for (Map.Entry<FileProvider, Map<String, String>> e : scope.byProvider.entrySet())
    {
      FileProvider provider = e.getKey();
      Map<String, String> folders = e.getValue();
      Set<String> changedPaths;
      try
      {
        Map<String, Object> state = feedState.computeIfAbsent(provider, k -> new ConcurrentHashMap<>());
        state.put(ASKED, System.currentTimeMillis());
        changedPaths = provider.changedFolders(new HashSet<>(folders.values()), state);
      } catch (Exception ex)
      {
        System.out.println("WARN: TreeWatcher change check failed: " + ex.getMessage());
        continue;
      }
      for (Map.Entry<String, String> f : folders.entrySet())
      {
        if (changedPaths != null && !changedPaths.contains(f.getValue())) continue;
        diff(issSubId, provider, f.getKey(), f.getValue(), changes);
      }
    }
    send(issSubId, changes);
  }

  // Aether's own changes: list the named folders (or every watched one) again right away
  private static void compare(String issSubId, Set<String> only)
  {
    baseline(issSubId);
    Scope scope = scope(issSubId);
    List<Map<String, Object>> changes = new ArrayList<>();
    for (Map.Entry<FileProvider, Map<String, String>> e : scope.byProvider.entrySet())
    {
      for (Map.Entry<String, String> f : e.getValue().entrySet())
      {
        if (only != null && !only.contains(f.getKey())) continue;
        diff(issSubId, e.getKey(), f.getKey(), f.getValue(), changes);
      }
    }
    send(issSubId, changes);
  }

  private static void diff(String issSubId, FileProvider provider, String folder, String providerPath, List<Map<String, Object>> changes)
  {
    Map<String, Map<String, Map<String, Object>>> known = listingsOf(issSubId);
    Map<String, Map<String, Object>> before = known.get(folder);
    Map<String, Map<String, Object>> now = list(provider, folder, providerPath);
    if (now == null) return;
    known.put(folder, now);
    if (before == null) return;
    for (Map.Entry<String, Map<String, Object>> old : before.entrySet())
    {
      Map<String, Object> current = now.get(old.getKey());
      if (current != null && current.get("type").equals(old.getValue().get("type"))) continue;
      Map<String, Object> c = new HashMap<>();
      c.put("op", "remove");
      c.put("parent", folder);
      c.put("path", old.getKey());
      changes.add(c);
    }
    for (Map.Entry<String, Map<String, Object>> item : now.entrySet())
    {
      Map<String, Object> old = before.get(item.getKey());
      if (old != null && old.get("type").equals(item.getValue().get("type"))) continue;
      Map<String, Object> c = new HashMap<>();
      c.put("op", "add");
      c.put("parent", folder);
      c.put("item", item.getValue());
      changes.add(c);
    }
  }

  // A folder's items the way the explorer shows them (paths and ids qualified with the provider name, as in
  // BrowseBean); null when the folder cannot be listed (gone, offline), which leaves the last listing in place
  private static Map<String, Map<String, Object>> list(FileProvider provider, String folder, String providerPath)
  {
    int slash = folder.indexOf('/');
    String lib = slash > 0 ? folder.substring(0, slash) : folder;
    try
    {
      List<FileItem> items = provider.listFiles(providerPath);
      Map<String, Map<String, Object>> out = new LinkedHashMap<>();
      if (items != null) for (FileItem item : items)
      {
        String itemPath = item.getPath();
        String path = (itemPath.startsWith(lib + "/") || itemPath.equals(lib)) ? itemPath : lib + "/" + itemPath;
        String rawId = item.getId();
        String id = rawId == null ? path : (rawId.startsWith(lib + "/") || rawId.equals(lib)) ? rawId : lib + "/" + rawId;
        item.setPath(path);
        item.setId(id);
        Map<String, Object> m = new HashMap<>();
        m.put("name", item.getName());
        m.put("path", path);
        m.put("id", id);
        m.put("type", (int) item.getType());
        m.put("icon", provider.getIcon(item));
        if (item.getType() != FileItem.TYPEFILE)
        {
          String gdpPath = path.startsWith(lib + "/") ? path.substring(lib.length() + 1) : path;
          m.put("pinnable", item.getType() == FileItem.TYPEDIRECTORY && provider.isPinnable(gdpPath));
        }
        out.put(path, m);
      }
      return out;
    } catch (Exception e)
    {
      System.out.println("WARN: TreeWatcher could not list " + folder + ": " + e.getMessage());
      return null;
    }
  }

  private static void send(String issSubId, List<Map<String, Object>> changes)
  {
    if (changes.isEmpty()) return;
    Map<String, Object> msg = new HashMap<>();
    msg.put("type", "tree_change");
    msg.put("changes", changes);
    String text = new JSON().toJSON(msg);
    for (WebSocket s : AetherWebSocket.socketsOfUser(issSubId)) AetherWebSocket.sendRaw(s, text);
  }
}
