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
    }
    finally
    {
      server.destroy();
      server.waitFor(5, TimeUnit.SECONDS);
    }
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
