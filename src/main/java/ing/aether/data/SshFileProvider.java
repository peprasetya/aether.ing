package ing.aether.data;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import com.jcraft.jsch.*;

/**
 * FileProvider implementation for SSH/SFTP servers (JSch).
 * Authentication is always by the user's Aether key pair from aether.ing.setting.json; passwords are never stored.
 */
public class SshFileProvider implements FileProvider
{
  private final String providerId;   // owner email; must match the session user for PathMap's ownership check
  private final String providerKey;  // registry key and URL library segment, e.g. "SSH myserver"
  private final String displayName;
  private final String host;
  private final int port;
  private final String username;
  private final String privateKey;
  private final String publicKey;
  private final String rootPath;

  public SshFileProvider(String providerId, String providerKey, String displayName, String host, int port, String username, String privateKey, String publicKey, String rootPath)
  {
    this.providerId = providerId;
    this.providerKey = providerKey;
    this.displayName = displayName;
    this.host = host;
    this.port = port > 0 ? port : 22;
    this.username = username;
    this.privateKey = privateKey;
    this.publicKey = publicKey;
    this.rootPath = (rootPath == null || rootPath.trim().isEmpty()) ? "." : rootPath.trim();
  }

  private static int aliveMillis = 15000;
  // A server refuses more channels on one connection than its MaxSessions (OpenSSH: 10). One whose limit is lower is
  // noticed by its refusal (Link.max)
  private static final int CHANNELS = 8;
  private static final int CONNECTIONS = 4;
  private static final long WAIT_MILLIS = 30000;
  // How long a server may leave one question unanswered. Its connection can be alive all the while
  private static long silentMillis = 60000;
  private static long idleMillis = 10 * 60 * 1000L;

  // One connection to the server, with the channels that are open on it
  private static class Link
  {
    final SshFileProvider owner;
    final Session session;
    // Terminals, and when they were opened: whoever opened them ends them
    final Map<ChannelShell, Long> shells = new HashMap<>();
    int used = 0;
    int max = CHANNELS;
    long since = System.currentTimeMillis();

    Link(SshFileProvider owner, Session session)
    {
      this.owner = owner;
      this.session = session;
    }

    int load()
    {
      long now = System.currentTimeMillis();
      shells.entrySet().removeIf(e -> e.getKey().isClosed() || !e.getKey().isConnected() && now - e.getValue() > WAIT_MILLIS);
      return used + shells.size();
    }
  }

  private final List<Link> links = new ArrayList<>();
  private boolean connecting = false;

  // Watched every few seconds: connections nobody uses are closed, and what waits too long for a server is ended
  private static final Set<Link> OPEN = java.util.concurrent.ConcurrentHashMap.newKeySet();
  private static final Set<Waiting> WAITING = java.util.concurrent.ConcurrentHashMap.newKeySet();
  private static java.util.concurrent.ScheduledExecutorService watchdog;

  private static class Waiting
  {
    // When the question was asked; 0 while there is none
    volatile long asked = System.currentTimeMillis();
    private final Runnable end;

    Waiting(Runnable end)
    {
      this.end = end;
      synchronized (SshFileProvider.class)
      {
        if (watchdog == null)
        {
          watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r ->
          {
            Thread t = new Thread(r, "aether-ssh-watchdog");
            t.setDaemon(true);
            return t;
          });
          long every = Math.max(100, Math.min(5000, silentMillis / 4));
          watchdog.scheduleWithFixedDelay(SshFileProvider::watch, every, every, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
      }
      WAITING.add(this);
    }

    void done()
    {
      WAITING.remove(this);
    }
  }

  private static void watch()
  {
    long now = System.currentTimeMillis();
    for (Waiting w : WAITING) if (w.asked > 0 && now - w.asked > silentMillis)
    {
      w.done();
      // On a thread of its own: also the goodbye can hang on a dead connection
      Thread t = new Thread(w.end, "aether-ssh-end");
      t.setDaemon(true);
      t.start();
    }
    for (Link link : OPEN)
    {
      synchronized (link.owner.links)
      {
        if (link.session.isConnected() && (link.load() > 0 || now - link.since <= idleMillis)) continue;
        link.owner.links.remove(link);
        OPEN.remove(link);
      }
      link.session.disconnect();
    }
  }

  // The web application stops
  public static void shutdown()
  {
    synchronized (SshFileProvider.class)
    {
      if (watchdog != null) watchdog.shutdownNow();
      watchdog = null;
    }
    for (Link link : OPEN) link.session.disconnect();
    OPEN.clear();
    WAITING.clear();
  }

  // The user took this server off the list
  @Override
  public void close()
  {
    List<Link> all;
    synchronized (links)
    {
      all = new ArrayList<>(links);
      links.clear();
    }
    for (Link link : all)
    {
      OPEN.remove(link);
      link.session.disconnect();
    }
  }

  private Session connect() throws Exception
  {
    JSch jsch = new JSch();
    jsch.addIdentity(providerKey, privateKey.getBytes(StandardCharsets.UTF_8), publicKey != null ? publicKey.getBytes(StandardCharsets.UTF_8) : null, null);
    Session session = jsch.getSession(username, host, port);
    java.util.Properties config = new java.util.Properties();
    config.put("StrictHostKeyChecking", "no");
    config.put("PreferredAuthentications", "publickey");
    session.setConfig(config);
    // A connection that is dead without saying so ends after four of these: a call on it would wait for ever, and a
    // save keeps its file locked (TextFile.lock) meanwhile
    session.setServerAliveInterval(aliveMillis);
    session.setServerAliveCountMax(3);
    Waiting waiting = new Waiting(session::disconnect);
    try { session.connect(15000); }
    finally { waiting.done(); }
    return session;
  }

  // A connection with room for one channel more, which release() gives back
  private Link link() throws Exception
  {
    long end = System.currentTimeMillis() + WAIT_MILLIS;
    synchronized (links)
    {
      while (true)
      {
        for (Link link : links) if (link.session.isConnected() && link.load() < link.max)
        {
          link.used++;
          return link;
        }
        links.removeIf(link -> !link.session.isConnected());
        if (!connecting && links.size() < CONNECTIONS) break;
        long left = end - System.currentTimeMillis();
        if (left <= 0) throw new IOException(displayName + " is busy with too many requests at once");
        links.wait(Math.min(left, 1000));
      }
      connecting = true;
    }
    Link made = null;
    try
    {
      made = new Link(this, connect());
      return made;
    }
    finally
    {
      synchronized (links)
      {
        connecting = false;
        if (made != null)
        {
          made.used = 1;
          links.add(made);
          OPEN.add(made);
        }
        links.notifyAll();
      }
    }
  }

  private void release(Link link)
  {
    synchronized (links)
    {
      link.used--;
      link.since = System.currentTimeMillis();
      links.notifyAll();
    }
  }

  // Whether the server takes fewer channels than was thought: then it is worth trying again
  private boolean isFull(Link link)
  {
    synchronized (links)
    {
      int others = link.load() - 1;
      if (!link.session.isConnected() || others < 1) return false;
      link.max = Math.min(link.max, others);
      return true;
    }
  }

  // One SFTP channel, open for one operation
  private class Line implements AutoCloseable
  {
    Link link;
    ChannelSftp ch;
    private Waiting waiting;
    private boolean closed = false;

    Line() throws Exception
    {
      for (int attempt = 1; ; attempt++)
      {
        Link on = link();
        Waiting limit = null;
        try
        {
          ChannelSftp channel = (ChannelSftp) on.session.openChannel("sftp");
          limit = new Waiting(channel::disconnect);
          channel.connect(10000);
          link = on;
          ch = channel;
          waiting = limit;
          return;
        }
        catch (Exception e)
        {
          if (limit != null) limit.done();
          boolean again = attempt < CHANNELS && isFull(on);
          release(on);
          if (!again) throw e;
        }
      }
    }

    // The server has answered, and is asked the next question
    void next()
    {
      waiting.asked = System.currentTimeMillis();
    }

    // Nothing is asked of the server: whoever reads a stream takes their time
    void rest()
    {
      waiting.asked = 0;
    }

    @Override
    public synchronized void close()
    {
      if (closed) return;
      closed = true;
      waiting.done();
      try { ch.disconnect(); } finally { release(link); }
    }
  }

  private ChannelExec openExec(Link link, String cwdSuffix, String command) throws Exception
  {
    ChannelExec ch = (ChannelExec) link.session.openChannel("exec");
    // Not "cd ... && command": of several commands only the first would depend on it, the others ran in the home folder
    ch.setCommand("cd " + quote(remote(cwdSuffix)) + " || exit 1\n" + command);
    return ch;
  }

  private static String quote(String text)
  {
    return "'" + text.replace("'", "'\\''") + "'";
  }

  // Remote path under the configured root; traversal segments are rejected outright
  private String remote(String path)
  {
    if (path == null || path.isEmpty()) return rootPath;
    for (String seg : path.split("/")) if ("..".equals(seg)) throw new SecurityException("Path traversal not allowed: " + path);
    return rootPath.endsWith("/") ? rootPath + path : rootPath + "/" + path;
  }

  // The same for JSch, which reads * and ? as "any file like this" and a backslash as an escape: the first match would be
  // overwritten or deleted instead
  private String sftp(String path)
  {
    return literal(remote(path));
  }

  private static String literal(String remotePath)
  {
    return remotePath.replaceAll("([\\\\*?])", "\\\\$1");
  }

  // Public resolution for callers that need the remote absolute path (terminal cd); keeps the traversal guard
  public String resolveRemote(String subPath)
  {
    return remote(subPath);
  }

  // Interactive shell channel with a PTY; the caller connects and manages the channel lifecycle
  public ChannelShell openShell(int cols, int rows) throws Exception
  {
    Link link = link();
    try
    {
      ChannelShell ch = (ChannelShell) link.session.openChannel("shell");
      ch.setPtyType("xterm-256color", cols > 0 ? cols : 80, rows > 0 ? rows : 24, 0, 0);
      synchronized (links) { link.shells.put(ch, System.currentTimeMillis()); }
      return ch;
    }
    finally { release(link); }
  }

  // Run one command in the given directory (relative to the provider root); returns exit code plus capped stdout/stderr
  public String exec(String cwdSuffix, String command, int timeoutSeconds, int maxBytes) throws Exception
  {
    Link link = link();
    ChannelExec ch = null;
    try
    {
      ch = openExec(link, cwdSuffix, command);
      ByteArrayOutputStream stdout = new ByteArrayOutputStream();
      ByteArrayOutputStream stderr = new ByteArrayOutputStream();
      ch.setErrStream(stderr, true);
      InputStream in = ch.getInputStream();
      ch.connect(10000);

      long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
      byte[] buf = new byte[4096];
      boolean timedOut = false;
      while (true)
      {
        while (in.available() > 0)
        {
          int n = in.read(buf, 0, buf.length);
          if (n < 0) break;
          if (stdout.size() < maxBytes * 2) stdout.write(buf, 0, n);
        }
        if (ch.isClosed() && in.available() == 0) break;
        if (System.currentTimeMillis() > deadline) { timedOut = true; break; }
        Thread.sleep(50);
      }

      StringBuilder sb = new StringBuilder();
      sb.append(new String(stdout.toByteArray(), StandardCharsets.UTF_8));
      if (stderr.size() > 0) sb.append("\n--- stderr ---\n").append(new String(stderr.toByteArray(), StandardCharsets.UTF_8));
      String output = capOutput(sb.toString(), maxBytes);

      if (timedOut) return "Timed out after " + timeoutSeconds + "s (the command was killed with the channel). Partial output:\n" + output;
      return "Exit code: " + ch.getExitStatus() + "\n" + output;
    }
    finally { endExec(link, ch); }
  }

  private void endExec(Link link, ChannelExec ch)
  {
    try { if (ch != null) ch.disconnect(); } finally { release(link); }
  }

  // What a command prints, from the start up to maxBytes, without its error output; null when the server ran nothing
  public String output(String cwdSuffix, String command, int timeoutSeconds, int maxBytes) throws Exception
  {
    Link link = link();
    ChannelExec ch = null;
    try
    {
      ch = openExec(link, cwdSuffix, command);
      ByteArrayOutputStream stdout = new ByteArrayOutputStream();
      InputStream in = ch.getInputStream();
      ch.connect(10000);
      long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
      byte[] buf = new byte[16384];
      while (System.currentTimeMillis() < deadline && stdout.size() < maxBytes)
      {
        while (in.available() > 0 && stdout.size() < maxBytes)
        {
          int n = in.read(buf, 0, buf.length);
          if (n < 0) break;
          stdout.write(buf, 0, n);
        }
        if (ch.isClosed() && in.available() == 0) break;
        Thread.sleep(20);
      }
      if (stdout.size() == 0 && ch.isClosed() && ch.getExitStatus() != 0) return null;
      return new String(stdout.toByteArray(), StandardCharsets.UTF_8);
    }
    finally { endExec(link, ch); }
  }

  // Head + tail capping so huge outputs cannot flood the model context
  private static String capOutput(String s, int maxBytes)
  {
    if (s.length() <= maxBytes) return s;
    int head = Math.min(2048, maxBytes / 2);
    int tail = maxBytes - head;
    return s.substring(0, head) + "\n[... " + (s.length() - head - tail) + " chars truncated ...]\n" + s.substring(s.length() - tail);
  }

  @Override
  public String getProviderId() {return providerId;}

  @Override
  public String getScheme() {return "ssh";}

  @Override
  public String getRootDisplayName() {return displayName;}

  @Override
  public FileItem getFileItem(String path) throws Exception
  {
    if (path == null || path.isEmpty()) return new FileItem(displayName, remote(""), "", FileItem.TYPEDIRECTORY);
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try
    {
      SftpATTRS attrs = ch.stat(sftp(path));
      String name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
      return toFileItem(name, path, attrs);
    }
    catch (SftpException e)
    {
      if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
      throw e;
    }
    finally { line.close(); }
  }

  // A long listing counts as answered with every name that comes
  private static List<ChannelSftp.LsEntry> list(Line line, String remotePath) throws Exception
  {
    List<ChannelSftp.LsEntry> entries = new ArrayList<>();
    line.next();
    line.ch.ls(literal(remotePath), entry ->
    {
      line.next();
      entries.add(entry);
      return ChannelSftp.LsEntrySelector.CONTINUE;
    });
    return entries;
  }

  @Override
  public List<FileItem> listFiles(String path) throws Exception
  {
    Line line = new Line();
    try
    {
      List<FileItem> items = new ArrayList<>();
      for (ChannelSftp.LsEntry entry : list(line, remote(path)))
      {
        String name = entry.getFilename();
        if (name.startsWith(".")) continue;
        String subPath = (path == null || path.isEmpty()) ? name : path + "/" + name;
        items.add(toFileItem(name, subPath, entry.getAttrs()));
      }
      return items;
    }
    finally { line.close(); }
  }

  @Override
  public String realPath(String path) throws Exception
  {
    try (Line line = new Line())
    {
      String root = line.ch.realpath(literal(rootPath));
      line.next();
      String real;
      try { real = line.ch.realpath(sftp(path)); }
      catch (SftpException e)
      {
        // Not there yet: where its folder is
        if (path == null || path.isEmpty()) throw e;
        int slash = path.lastIndexOf('/');
        String folder = realPath(slash < 0 ? "" : path.substring(0, slash));
        return folder == null ? null : (folder.isEmpty() ? "" : folder + "/") + path.substring(slash + 1);
      }
      if (real.equals(root)) return "";
      if (!root.endsWith("/")) root += "/";
      return real.startsWith(root) ? real.substring(root.length()) : null;
    }
  }

  // SFTP has no change feed, but a folder's modified time moves whenever something is added, removed or renamed
  // in it. So each tick asks only for that time, on one channel, and the explorer lists a folder again only when:
  // - it is seen for the first time, or its time moved (or it cannot be asked: gone or offline);
  // - its time moved on the previous call: the time counts whole seconds, and a second change within the same
  //   second would otherwise never show;
  // - it was not listed for RELIST_MILLIS: a safety net for servers that do not keep folder times
  private static final long RELIST_MILLIS = 5 * 60 * 1000L;

  @Override
  @SuppressWarnings("unchecked")
  public Set<String> changedFolders(Set<String> folders, Map<String, Object> state) throws Exception
  {
    Map<String, long[]> seen = (Map<String, long[]>) state.get("folderTimes"); // folder -> { modified time, last listing, settle }
    if (seen == null)
    {
      seen = new HashMap<>();
      state.put("folderTimes", seen);
    }
    seen.keySet().retainAll(folders);
    Set<String> changed = new HashSet<>();
    long now = System.currentTimeMillis();
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try
    {
      for (String folder : folders)
      {
        long time;
        line.next();
        try
        {
          time = ch.stat(sftp(folder)).getMTime();
        } catch (SftpException e)
        {
          seen.remove(folder);
          changed.add(folder);
          continue;
        }
        long[] known = seen.get(folder);
        boolean moved = known == null || known[0] != time;
        if (moved || known[2] == 1 || now - known[1] > RELIST_MILLIS)
        {
          changed.add(folder);
          seen.put(folder, new long[] { time, now, moved ? 1 : 0 });
        }
      }
    }
    finally { line.close(); }
    return changed;
  }

  @Override
  public boolean exists(String path) throws Exception
  {
    if (path == null || path.isEmpty()) return true;
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { ch.stat(sftp(path)); return true; }
    catch (SftpException e)
    {
      if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return false;
      throw e;
    }
    finally { line.close(); }
  }

  @Override
  public boolean isDirectory(String path) throws Exception
  {
    if (path == null || path.isEmpty()) return true;
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { return ch.stat(sftp(path)).isDir(); }
    catch (SftpException e)
    {
      if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return false;
      throw e;
    }
    finally { line.close(); }
  }

  @Override
  public void createFile(String path) throws Exception
  {
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { try (OutputStream os = ch.put(sftp(path), ChannelSftp.OVERWRITE)) {} }
    finally { line.close(); }
  }

  @Override
  public void mkdir(String path) throws Exception
  {
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { ch.mkdir(remote(path)); }
    finally { line.close(); }
  }

  @Override
  public InputStream getInputStream(String path) throws Exception
  {
    Line line = new Line();
    try { return new LineInputStream(line.ch.get(sftp(path)), line); }
    catch (Exception e) { line.close(); throw e; }
  }

  @Override
  public InputStream getInputStream(String path, long offset, long length) throws Exception
  {
    Line line = new Line();
    try { return new LineInputStream(new LimitedInputStream(line.ch.get(sftp(path), null, offset), length), line); }
    catch (Exception e) { line.close(); throw e; }
  }

  @Override
  public OutputStream getOutputStream(String path) throws Exception
  {
    Line line = new Line();
    try { return new LineOutputStream(line.ch.put(sftp(path), ChannelSftp.OVERWRITE), line); }
    catch (Exception e) { line.close(); throw e; }
  }

  // A text that replaces another one is stored in the home folder first, where no program watches for changes. The server then copies it over by itself: a connection
  // that breaks off leaves the old text or the new one, not half of one, and the file keeps its owner, rights and links.
  // Where that does not work (only SFTP, or no new files at home), it is written over the old one as ever
  @Override
  public void write(String path, byte[] content) throws Exception
  {
    String part = null;
    try (Line line = new Line())
    {
      boolean there = true;
      try { there = line.ch.stat(sftp(path)).getSize() > 0; }
      catch (SftpException e) { if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e; there = false; }
      line.next();
      if (there)
      {
        String name = line.ch.getHome() + "/.aether-" + UUID.randomUUID() + ".part";
        OutputStream os = null;
        try { os = line.ch.put(literal(name), ChannelSftp.OVERWRITE); } catch (SftpException e) {}
        if (os != null)
        {
          part = name;
          line.next();
          // It may be a file that only its owner can read
          line.ch.chmod(0600, literal(name));
          try (OutputStream out = new LineOutputStream(os, line)) { out.write(content); }
        }
      }
    }
    catch (Exception e)
    {
      if (part != null) discard(part);
      throw e;
    }
    if (part != null)
    {
      String said = null;
      try { said = output("", "cat " + quote(part) + " > " + quote(remote(path)) + " && printf stored", 60, 100); }
      catch (Exception e) { System.out.println("WARN: " + displayName + " did not copy a file by itself: " + e.getMessage()); }
      if ("stored".equals(said))
      {
        discard(part);
        return;
      }
    }
    try (OutputStream os = getOutputStream(path)) { os.write(content); }
    finally { if (part != null) discard(part); }
  }

  private void discard(String part)
  {
    try (Line line = new Line()) { line.ch.rm(literal(part)); }
    catch (Exception e) { System.out.println("WARN: " + displayName + " keeps a file that is not needed any more, " + part + ": " + e.getMessage()); }
  }

  @Override
  public void delete(String path, boolean recursive) throws Exception
  {
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try
    {
      String rp = remote(path);
      // Not stat: a link goes, the folder it points to stays
      SftpATTRS attrs = ch.lstat(literal(rp));
      if (attrs.isDir())
      {
        if (recursive) deleteRecursive(line, rp);
        else ch.rmdir(literal(rp));
      }
      else ch.rm(literal(rp));
    }
    finally { line.close(); }
  }

  private void deleteRecursive(Line line, String rp) throws Exception
  {
    ChannelSftp ch = line.ch;
    for (ChannelSftp.LsEntry entry : list(line, rp))
    {
      String name = entry.getFilename();
      if (".".equals(name) || "..".equals(name)) continue;
      line.next();
      if (entry.getAttrs().isDir()) deleteRecursive(line, rp + "/" + name);
      else ch.rm(literal(rp + "/" + name));
    }
    ch.rmdir(literal(rp));
  }

  @Override
  public void rename(String path, String newName) throws Exception
  {
    String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
    String destSub = parent.isEmpty() ? newName : parent + "/" + newName;
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { ch.rename(sftp(path), sftp(destSub)); }
    finally { line.close(); }
  }

  @Override
  public void move(String src, String dest) throws Exception
  {
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try { ch.rename(sftp(src), sftp(dest)); }
    finally { line.close(); }
  }

  @Override
  public void copy(String src, String dest) throws Exception
  {
    // Writing would empty it before it is read
    if (remote(src).equals(remote(dest))) throw new IOException("that is the same file");
    // Streams over two independent channels; SFTP has no server-side copy
    try (InputStream is = getInputStream(src); OutputStream os = getOutputStream(dest)) { is.transferTo(os); }
  }

  @Override
  public List<FileItem> search(String query, String rootPathArg) throws Exception
  {
    List<FileItem> results = new ArrayList<>();
    Line line = new Line();
    try { searchWalk(line, rootPathArg == null ? "" : rootPathArg, query.toLowerCase(), results, 0); }
    finally { line.close(); }
    return results;
  }

  private void searchWalk(Line line, String path, String query, List<FileItem> results, int depth) throws Exception
  {
    if (depth > 4 || results.size() >= 200) return;
    for (ChannelSftp.LsEntry entry : list(line, remote(path)))
    {
      String name = entry.getFilename();
      if (name.startsWith(".")) continue;
      String subPath = path.isEmpty() ? name : path + "/" + name;
      if (name.toLowerCase().contains(query)) results.add(toFileItem(name, subPath, entry.getAttrs()));
      if (results.size() >= 200) return;
      if (entry.getAttrs().isDir()) searchWalk(line, subPath, query, results, depth + 1);
    }
  }

  @Override
  public Map<String, Object> getAttributes(String path) throws Exception
  {
    Line line = new Line();
    ChannelSftp ch = line.ch;
    try
    {
      SftpATTRS attrs = ch.stat(sftp(path));
      Map<String, Object> map = new HashMap<>();
      map.put("size", attrs.getSize());
      map.put("lastModified", attrs.getMTime() * 1000L);
      map.put("permissions", attrs.getPermissionsString());
      map.put("rootPath", rootPath);
      return map;
    }
    finally { line.close(); }
  }

  @Override
  public void setAttribute(String path, String attr, Object value) throws Exception
  {
    if ("lastModified".equals(attr))
    {
      Line line = new Line();
    ChannelSftp ch = line.ch;
      try { ch.setMtime(sftp(path), (int) (((Long) value) / 1000L)); }
      finally { line.close(); }
    }
  }

  @Override
  public String getIcon(FileItem item)
  {
    if (item.getType() == FileItem.TYPEVOLUMES) return "/images/folder-remote.svg";
    if (item.getType() == FileItem.TYPEDIRECTORY) return "/images/folder.svg";
    String name = item.getName().toLowerCase();
    if (name.endsWith(".mp4") || name.endsWith(".m4v") || name.endsWith(".mkv") || name.endsWith(".avi")) return "/images/video-x-generic.svg";
    if (ing.aether.tools.ai.MediaWorker.isAudioPath(name)) return "/images/audio-x-generic.svg";
    if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".gif") || name.endsWith(".svg")) return "/images/image-x-generic.svg";
    if (name.endsWith(".zip") || name.endsWith(".tar") || name.endsWith(".gz") || name.endsWith(".7z")) return "/images/package-x-generic.svg";
    return "/images/text-x-generic.svg";
  }

  @Override
  public String getThumbnail(FileItem item) {return null;}

  @Override
  public List<String> getParentIds(String path) throws Exception
  {
    if (path == null || path.isEmpty()) return Collections.emptyList();
    List<String> parents = new ArrayList<>();
    String[] segments = path.split("/");
    StringBuilder current = new StringBuilder();
    for (int i = 0; i < segments.length - 1; i++)
    {
      if (current.length() > 0) current.append("/");
      current.append(segments[i]);
      parents.add(current.toString());
    }
    return parents;
  }

  @Override
  public boolean supportsRandomAccess() {return true;}

  @Override
  public boolean supportsSearch() {return true;}

  @Override
  public boolean supportsPermissions() {return false;}

  @Override
  public boolean isReadOnly() {return false;}

  private FileItem toFileItem(String name, String subPath, SftpATTRS attrs)
  {
    short type = attrs.isDir() ? FileItem.TYPEDIRECTORY : FileItem.TYPEFILE;
    FileItem item = new FileItem(name, remote(subPath), subPath, type);
    item.setSize(attrs.getSize());
    item.setProviderId(providerId);
    item.setAttribute("lastModified", attrs.getMTime() * 1000L);
    String lower = name.toLowerCase();
    if (lower.endsWith(".java")) item.setMimeType("text/x-java");
    else if (lower.endsWith(".jsp")) item.setMimeType("text/html");
    else if (lower.endsWith(".css")) item.setMimeType("text/css");
    else if (lower.endsWith(".js")) item.setMimeType("application/javascript");
    else if (lower.endsWith(".py")) item.setMimeType("text/x-python");
    else if (lower.endsWith(".sh")) item.setMimeType("application/x-sh");
    else if (lower.endsWith(".txt")) item.setMimeType("text/plain");
    else if (lower.endsWith(".md")) item.setMimeType("text/markdown");
    else if (lower.endsWith(".json")) item.setMimeType("application/json");
    else if (lower.endsWith(".mp4")) item.setMimeType("video/mp4");
    return item;
  }

  // Closes the SFTP channel together with the stream it serves
  private static class LineInputStream extends FilterInputStream
  {
    private final Line line;

    LineInputStream(InputStream in, Line line)
    {
      super(in);
      this.line = line;
      line.rest();
    }

    @Override
    public int read() throws IOException
    {
      line.next();
      try { return in.read(); } finally { line.rest(); }
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException
    {
      line.next();
      try { return in.read(b, off, len); } finally { line.rest(); }
    }

    @Override
    public void close() throws IOException
    {
      line.next();
      try { in.close(); } finally { line.close(); }
    }
  }

  private static class LineOutputStream extends FilterOutputStream
  {
    private final Line line;
    // The server refused a part (disk full). JSch would wait for ever for its answers to the others when it closes the file
    private boolean failed = false;
    private boolean closed = false;

    LineOutputStream(OutputStream out, Line line)
    {
      super(out);
      this.line = line;
      line.rest();
    }

    @Override
    public void write(int b) throws IOException
    {
      write(new byte[] { (byte) b }, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException
    {
      if (failed) throw new IOException("the server did not take the file");
      boolean done = false;
      // In pieces: each is an answer of the server on a slow connection
      try
      {
        for (int at = 0; at < len; at += 32768)
        {
          line.next();
          out.write(b, off + at, Math.min(32768, len - at));
        }
        done = true;
      }
      finally
      {
        failed = !done;
        line.rest();
      }
    }

    @Override
    public void flush() {}

    @Override
    public void close() throws IOException
    {
      if (closed) return;
      closed = true;
      line.next();
      try { if (!failed) out.close(); } finally { line.close(); }
    }
  }

  // Caps a ranged read at the requested length
  private static class LimitedInputStream extends FilterInputStream
  {
    private long remaining;

    LimitedInputStream(InputStream in, long limit)
    {
      super(in);
      this.remaining = limit;
    }

    @Override
    public int read() throws IOException
    {
      if (remaining <= 0) return -1;
      int b = super.read();
      if (b != -1) remaining--;
      return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException
    {
      if (remaining <= 0) return -1;
      int n = super.read(b, off, (int) Math.min(len, remaining));
      if (n > 0) remaining -= n;
      return n;
    }
  }
}
