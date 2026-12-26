package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import ing.aether.data.FileProvider;
import ing.aether.data.FileSearch;
import ing.aether.data.GoogleDriveProvider;
import ing.aether.data.LocalFileProvider;
import ing.aether.data.SshFileProvider;
import ing.aether.data.TextFile;

public class SearchTests
{
  private static Path project() throws Exception
  {
    Path root = Files.createTempDirectory("aether-search");
    for (String dir : new String[] { "box/src/deep er", "box/node_modules/x", "box/.git" }) Files.createDirectories(root.resolve(dir));
    Files.write(root.resolve("box/src/Server.java"), "class Server\n{\n  // it's a Kettle [1]\n}\n".getBytes());
    Files.write(root.resolve("box/src/deep er/server notes.md"), "one\r\nKETTLE of soup\r\n".getBytes());
    Files.write(root.resolve("box/node_modules/x/server.js"), "kettle".getBytes());
    Files.write(root.resolve("box/.git/server"), "kettle".getBytes());
    Files.write(root.resolve("box/blob.bin"), new byte[] { 'k', 'e', 't', 't', 'l', 'e', 0 });
    Files.write(root.resolve("box/a'b $x*.txt"), "odd kettle\n".getBytes());
    return root;
  }

  private static String names(FileSearch.Result r)
  {
    return r.hits.stream().map(h -> h.path + (h.directory ? "/" : "")).collect(Collectors.joining("|"));
  }

  private static String lines(FileSearch.Result r)
  {
    return r.hits.stream().map(h -> h.path + ":" + h.line + ":" + h.text).collect(Collectors.joining("|"));
  }

  private static void search(FileProvider p) throws Exception
  {
    same(names(FileSearch.names(p, "box", "SERVER")), "box/src/Server.java|box/src/deep er/server notes.md", "names, capitals ignored, without node_modules and .git");
    same(names(FileSearch.names(p, "box", "deep notes")), "box/src/deep er/server notes.md", "every word somewhere in the path");
    same(names(FileSearch.names(p, "box", "deep er")).split("\\|")[0], "box/src/deep er/", "folders too");
    same(names(FileSearch.names(p, "box", "$x*")), "box/a'b $x*.txt", "characters a shell would read");
    same(lines(FileSearch.text(p, "box", "kettle")), "box/a'b $x*.txt:1:odd kettle|box/src/deep er/server notes.md:2:KETTLE of soup|box/src/Server.java:3:// it's a Kettle [1]", "lines");
    same(lines(FileSearch.text(p, "box", "it's a kettle [1]")), "box/src/Server.java:3:// it's a Kettle [1]", "a quote and brackets");
    same(FileSearch.text(p, "box", "no such words").hits.size(), 0, "nothing");
  }

  public static void localFolder() throws Exception
  {
    search(new LocalFileProvider("u", project().toString(), "Disk"));
  }

  // A real SSH server, started for this test by the current user on a port of its own
  public static void sshServer() throws Exception
  {
    File sshd = new File("/usr/sbin/sshd");
    if (!sshd.exists())
    {
      System.out.println("        (no sshd here: skipped)");
      return;
    }
    Path work = Files.createTempDirectory("aether-sshd");
    int port;
    try (java.net.ServerSocket s = new java.net.ServerSocket(0)) { port = s.getLocalPort(); }
    for (String key : new String[] { "host", "user" }) new ProcessBuilder("ssh-keygen", "-q", "-t", "rsa", "-b", "2048", "-m", "PEM", "-N", "", "-f", work.resolve(key).toString()).inheritIO().start().waitFor();
    Files.copy(work.resolve("user.pub"), work.resolve("keys"));
    Files.write(work.resolve("config"), ("Port " + port + "\nListenAddress 127.0.0.1\nHostKey " + work.resolve("host") + "\nAuthorizedKeysFile " + work.resolve("keys") + "\nStrictModes no\nUsePAM no\nPasswordAuthentication no\nPidFile none\nSubsystem sftp internal-sftp\n").getBytes());
    Process server = new ProcessBuilder(sshd.getPath(), "-D", "-e", "-f", work.resolve("config").toString()).redirectErrorStream(true).redirectOutput(work.resolve("log").toFile()).start();
    try
    {
      Thread.sleep(700);
      SshFileProvider p = new SshFileProvider("u", "SSH test", "SSH test", "127.0.0.1", port, System.getProperty("user.name"), new String(Files.readAllBytes(work.resolve("user"))), new String(Files.readAllBytes(work.resolve("user.pub"))), project().toString());
      search(p);
      String before = p.getVersion("box/src/Server.java");
      check(before != null, "a version");
      byte[] stored = TextFile.write(p, "box/src/Server.java", "changed\n", TextFile.UTF8);
      String after = p.versionAfterWrite("box/src/Server.java", stored);
      check(!after.equals(before) && after.equals(p.getVersion("box/src/Server.java")), "it follows the content");
      same(p.getVersion("box/src/none"), null, "none for a file that is not there");
      same(p.getVersion("box/src"), null, "none for a folder");
      Path links = StorageTests.linked();
      StorageTests.deleteLinks(new SshFileProvider("u", "SSH links", "SSH links", "127.0.0.1", port, System.getProperty("user.name"), new String(Files.readAllBytes(work.resolve("user"))), new String(Files.readAllBytes(work.resolve("user.pub"))), links.toString()), links);
      deadLine(port, work);
      manyAndSilent(port, work);
    }
    finally
    {
      server.destroy();
      server.waitFor(5, TimeUnit.SECONDS);
    }
  }

  /** Passes everything on to a port of this computer until it is told to be silent: a line that is dead without saying so. */
  static class Relay implements AutoCloseable
  {
    final java.net.ServerSocket entry = new java.net.ServerSocket(0);
    volatile boolean silent = false;

    Relay(int port) throws Exception
    {
      thread(() ->
      {
        while (true)
        {
          java.net.Socket a = entry.accept(), b = new java.net.Socket("127.0.0.1", port);
          thread(() -> pass(a, b));
          thread(() -> pass(b, a));
        }
      });
    }

    private Object pass(java.net.Socket from, java.net.Socket to) throws Exception
    {
      byte[] part = new byte[8192];
      for (int n; (n = from.getInputStream().read(part)) >= 0; )
      {
        while (silent) Thread.sleep(20);
        to.getOutputStream().write(part, 0, n);
      }
      to.close();
      return null;
    }

    private static void thread(java.util.concurrent.Callable<?> work)
    {
      Thread t = new Thread(() -> { try { work.call(); } catch (Exception e) {} });
      t.setDaemon(true);
      t.start();
    }

    @Override public void close() throws Exception { entry.close(); }
  }

  // Calls on a dead line end as errors, never as "no such file", and the next one gets a new connection
  private static void deadLine(int port, Path work) throws Exception
  {
    java.lang.reflect.Field alive = SshFileProvider.class.getDeclaredField("aliveMillis");
    alive.setAccessible(true);
    int usual = alive.getInt(null);
    Path root = project();
    Files.write(root.resolve("box/large.txt"), new byte[6 * 1024 * 1024]);
    try (Relay relay = new Relay(port))
    {
      alive.setInt(null, 250);
      SshFileProvider far = new SshFileProvider("u", "SSH far", "SSH far", "127.0.0.1", relay.entry.getLocalPort(), System.getProperty("user.name"), new String(Files.readAllBytes(work.resolve("user"))), new String(Files.readAllBytes(work.resolve("user.pub"))), root.toString());
      check(far.getVersion("box/large.txt") != null, "the line works");
      Thread.sleep(1500);
      check(far.getVersion("box/large.txt") != null, "a quiet connection stays");
      java.io.InputStream in = far.getInputStream("box/large.txt");
      in.read(new byte[1000]);
      relay.silent = true;
      check(endsAsError(() -> in.readAllBytes().length), "in the middle of a file");
      check(endsAsError(() -> far.getVersion("box/large.txt")), "at the next call");
      relay.silent = false;
      check(far.getVersion("box/large.txt") != null, "a new connection");
    }
    finally { alive.setInt(null, usual); }
  }

  private static SshFileProvider ssh(int port, Path work, Path root) throws Exception
  {
    return new SshFileProvider("u", "SSH more", "SSH more", "127.0.0.1", port, System.getProperty("user.name"), new String(Files.readAllBytes(work.resolve("user"))), new String(Files.readAllBytes(work.resolve("user.pub"))), root.toString());
  }

  private static Object field(String name, Object value) throws Exception
  {
    java.lang.reflect.Field f = SshFileProvider.class.getDeclaredField(name);
    f.setAccessible(true);
    Object before = f.get(null);
    if (value != null) f.set(null, value);
    return before;
  }

  // A server is asked by many at once, by nobody for a while, and may stop answering without its line being dead
  private static void manyAndSilent(int port, Path work) throws Exception
  {
    Path root = project();
    // To the SFTP client these are patterns: the wrong file was read, written and deleted
    String[] names = { "a?.txt", "ab.txt", "*", "back\\slash.txt", "[x].txt", "x.txt" };
    SshFileProvider p = ssh(port, work, root);
    for (String name : names) TextFile.write(p, "box/" + name, "in " + name, TextFile.UTF8);
    for (String name : names) same(new String(Files.readAllBytes(root.resolve("box").resolve(name))), "in " + name, "written");
    for (String name : names) same(TextFile.read(p, "box/" + name).text, "in " + name, "read");
    p.delete("box/a?.txt", false);
    p.delete("box/*", false);
    check(Files.exists(root.resolve("box/ab.txt")) && Files.exists(root.resolve("box/x.txt")) && !Files.exists(root.resolve("box/a?.txt")) && !Files.exists(root.resolve("box/*")), "exactly these are deleted");

    // More at once than a server lets through one connection
    java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(40);
    List<java.util.concurrent.Future<Object>> all = new java.util.ArrayList<>();
    for (int i = 0; i < 80; i++)
    {
      int n = i;
      all.add(pool.submit(() ->
      {
        TextFile.write(p, "box/many" + n, "number " + n, TextFile.UTF8);
        try (java.io.InputStream in = p.getInputStream("box/many" + n)) { return new String(in.readAllBytes()); }
      }));
    }
    for (int i = 0; i < all.size(); i++) same(all.get(i).get(60, TimeUnit.SECONDS), "number " + i, "one of many at once");
    pool.shutdown();

    java.util.Collection<?> open = (java.util.Collection<?>) field("OPEN", null);
    long idle = (Long) field("idleMillis", 100L), silent = (Long) field("silentMillis", 1500L);
    try (Relay relay = new Relay(port))
    {
      for (int i = 0; i < 100 && !open.isEmpty(); i++) Thread.sleep(200);
      check(open.isEmpty(), "connections nobody uses are closed: " + open.size());
      same(TextFile.read(p, "box/ab.txt").text, "in ab.txt", "and opened again");
      field("idleMillis", idle);
      SshFileProvider far = ssh(relay.entry.getLocalPort(), work, root);
      check(far.getVersion("box/ab.txt") != null, "the line works");
      relay.silent = true;
      check(endsAsError(() -> TextFile.write(far, "box/ab.txt", "lost", TextFile.UTF8)), "a write that gets no answer ends");
      relay.silent = false;
      check(far.getVersion("box/ab.txt") != null, "and the next call works");
      far.close();
    }
    finally
    {
      field("idleMillis", idle);
      field("silentMillis", silent);
    }
    // Disk full or no permission: an error, and the file can be written again afterwards
    java.io.File locked = root.resolve("box/x.txt").toFile();
    locked.setReadOnly();
    for (int i = 0; i < 12; i++) check(endsAsError(() -> TextFile.write(p, "box/x.txt", "no", TextFile.UTF8)), "a write that is refused is an error");
    locked.setWritable(true);
    TextFile.write(p, "box/x.txt", "again", TextFile.UTF8);
    same(new String(Files.readAllBytes(locked.toPath())), "again", "nothing is left locked by them");
    p.close();
  }

  private static boolean endsAsError(java.util.concurrent.Callable<?> work) throws Exception
  {
    java.util.concurrent.CompletableFuture<Object> end = new java.util.concurrent.CompletableFuture<>();
    Relay.thread(() ->
    {
      try { end.complete("came back with " + work.call()); } catch (Exception e) { end.complete(e); }
      return null;
    });
    // The connection itself may take its 15 seconds to give up
    Object is = end.get(20, TimeUnit.SECONDS);
    return is instanceof Exception;
  }

  public static void driveStaysBelowTheFolder() throws Exception
  {
    StorageTests.FakeDrive fake = new StorageTests.FakeDrive()
    {
      @Override public String list(String query, String token)
      {
        if (!query.startsWith("name contains") && !query.startsWith("fullText contains")) return super.list(query, token);
        String word = query.replaceAll("^\\w+ contains '", "").replaceAll("' and trashed.*$", "").replace("\"", "").toLowerCase();
        List<Object> out = files.values().stream().filter(f -> query.startsWith("name") ? String.valueOf(f.get("name")).toLowerCase().contains(word) : new String(contents.get(f.get("id")), StandardCharsets.UTF_8).toLowerCase().contains(word)).collect(Collectors.toList());
        return new ing.aether.tools.JSON().toJSON(java.util.Map.of("files", out.toArray()));
      }
    };
    String folder = "application/vnd.google-apps.folder";
    String box = fake.add("box", "rootid", folder, new byte[0]), src = fake.add("src", box, folder, new byte[0]), other = fake.add("other", "rootid", folder, new byte[0]);
    fake.add("Server.java", src, "text/plain", "a\nKettle\n".getBytes());
    fake.add("server.md", other, "text/plain", "kettle\n".getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    FileSearch.Result r = FileSearch.names(drive, "mydrive/box", "server");
    same(names(r), src + "/Server.java", "found below the folder only, under the address the explorer uses");
    same(r.hits.get(0).folder, "src", "its folder by name");
    same(names(FileSearch.names(drive, "", "server")).split("\\|").length, 2, "everywhere");
    same(lines(FileSearch.text(drive, "mydrive/box", "kettle")), src + "/Server.java:2:Kettle", "lines");
    try (OutputStream out = drive.getOutputStream(r.hits.get(0).path)) { out.write('x'); }
    same(fake.contents.values().stream().filter(c -> c.length == 1).count(), 1L, "the address leads back to the file");
  }
}
