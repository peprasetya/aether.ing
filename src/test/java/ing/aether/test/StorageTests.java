package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ing.aether.data.GoogleDriveProvider;
import ing.aether.data.TextFile;
import ing.aether.tools.JSON;
import ing.aether.tools.google.Drive;
import ing.aether.tools.google.Token;
import ing.aether.web.AjaxText;

public class StorageTests
{
  /** A Google Drive in memory, with one switch: refuse every change, as Drive does when a permission is missing. */
  public static class FakeDrive extends Drive
  {
    final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
    public final Map<String, byte[]> contents = new HashMap<>();
    public boolean refuse = false;
    // So many of the next calls get no answer
    int silent = 0;
    // What it says about its files ends in the middle, as when a connection breaks
    boolean cut = false;
    int next = 0;

    public FakeDrive()
    {
      super(null);
    }

    public String add(String name, String parent, String type, byte[] content)
    {
      String id = String.format("id%022d", ++next); // as long as Drive's own
      Map<String, Object> f = new HashMap<>();
      f.put("id", id);
      f.put("name", name);
      f.put("mimeType", type);
      f.put("parents", new Object[] { parent });
      f.put("trashed", Boolean.FALSE);
      files.put(id, f);
      put(id, content);
      return id;
    }

    void put(String id, byte[] content)
    {
      contents.put(id, content);
      files.get(id).put("size", String.valueOf(content.length));
      files.get(id).put("md5Checksum", md5(content));
    }

    static String md5(byte[] content)
    {
      try
      {
        StringBuilder hex = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("MD5").digest(content)) hex.append(String.format("%02x", b));
        return hex.toString();
      }
      catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private boolean fails()
    {
      problem = silent > 0 ? "Google Drive did not answer" : null;
      if (silent > 0) silent--;
      return problem != null;
    }

    private String answer(Object value)
    {
      String text = new JSON().toJSON(value);
      return cut ? text.substring(0, text.length() / 2) : text;
    }

    long count(String name) { return files.values().stream().filter(f -> name.equals(f.get("name"))).count(); }

    private String problem;

    @Override public String getProblem() { return problem; }

    @Override public String listDrives(String token) { return "{\"drives\":[]}"; }
    @Override public String changesStartToken() { return "{\"startPageToken\":\"1\"}"; }
    @Override public String changes(String token) { return "{\"newStartPageToken\":\"1\",\"changes\":[]}"; }

    @Override public String list(String query, String token)
    {
      if (fails()) return null;
      if (query.startsWith("name = '")) return answer(Map.of("files", files.values().stream().filter(f -> query.startsWith("name = '" + f.get("name") + "'")).toArray()));
      String parent = query.startsWith("'") ? query.substring(1, query.indexOf("' in parents")) : "";
      List<Object> out = new ArrayList<>();
      for (Map<String, Object> f : files.values()) if ((parent.equals(((Object[]) f.get("parents"))[0]) || "root".equals(parent) && "rootid".equals(((Object[]) f.get("parents"))[0])) && !Boolean.TRUE.equals(f.get("trashed"))) out.add(f);
      return answer(Map.of("files", out.toArray()));
    }

    @Override public String getMetadata(String id)
    {
      if (fails()) return null;
      if ("root".equals(id)) return "{\"id\":\"rootid\",\"mimeType\":\"application/vnd.google-apps.folder\"}";
      if (!files.containsKey(id)) problem = "Google Drive answered 404 (File not found: " + id + ".)";
      return files.containsKey(id) ? answer(files.get(id)) : null;
    }

    @Override public InputStream download(String id) throws java.io.IOException { if (fails()) throw new java.io.IOException("timed out"); return new ByteArrayInputStream(contents.get(id)); }
    @Override public String createFile(String name, String type, String parent) { return refuse || fails() ? null : new JSON().toJSON(files.get(add(name, parent, type, new byte[0]))); }
    @Override public String createFileWithContent(String name, String type, String parent, byte[] content) { return refuse || fails() ? null : new JSON().toJSON(files.get(add(name, parent == null ? "rootid" : parent, type, content))); }
    @Override public String mkdir(String name, String parent) { return refuse || fails() ? null : new JSON().toJSON(files.get(add(name, parent == null ? "rootid" : parent, FOLDER, new byte[0]))); }
    @Override public String trash(String id) { if (refuse || fails()) return null; files.get(id).put("trashed", Boolean.TRUE); return "{}"; }
    @Override public String rename(String id, String name) { if (refuse) return null; files.get(id).put("name", name); return "{}"; }
    @Override public String upload(String id, byte[] content, String type) { if (refuse || fails()) return null; put(id, content); return "{}"; }
  }

  private static final String FOLDER = "application/vnd.google-apps.folder";

  private static void write(GoogleDriveProvider drive, String path, String text) throws Exception
  {
    try (OutputStream os = drive.getOutputStream(path)) { os.write(text.getBytes(StandardCharsets.UTF_8)); }
  }

  private static boolean fails(java.util.concurrent.Callable<?> work)
  {
    try { work.call(); return false; } catch (Exception e) { return true; }
  }

  public static void aSilentGoogleIsAnErrorInTime() throws Exception
  {
    java.lang.reflect.Field limit = Token.class.getDeclaredField("readMillis");
    limit.setAccessible(true);
    int usual = limit.getInt(null);
    java.io.PrintStream console = System.out;
    // Takes every connection and never says a word
    try (java.net.ServerSocket silent = new java.net.ServerSocket(0))
    {
      limit.setInt(null, 300);
      System.setOut(new java.io.PrintStream(OutputStream.nullOutputStream())); // the failures are written there
      Token token = new Token("id", "secret", null);
      String url = "http://127.0.0.1:" + silent.getLocalPort() + "/files/x";
      String[] answers = java.util.concurrent.CompletableFuture.supplyAsync(() -> new String[] { token.httpGet(url), token.httpPatch(url, "{}", "application/json"), token.httpPost(url, "{}", "application/json"), token.getProblem() }).get(5, java.util.concurrent.TimeUnit.SECONDS);
      same(answers[0] + answers[1] + answers[2], "nullnullnull", "no answer");
      same(answers[3], "Google Drive did not answer", "and it says why");
    }
    finally
    {
      System.setOut(console);
      limit.setInt(null, usual);
    }
  }

  // A Google that is silent for a while and then back, or whose answers are cut off: chats and settings are not begun anew
  public static void silenceIsNotTakenForAnEmptyDrive() throws Exception
  {
    String chats = "{\"chatSessions\":[\"all of them\"]}", settings = "{\"providers\":[],\"mine\":true}";
    java.lang.reflect.Method write = ing.aether.tools.ai.AgentWorker.class.getDeclaredMethod("atomicConfigWrite", ing.aether.web.WebSession.class, String.class, java.util.function.BiConsumer.class);
    write.setAccessible(true);
    int stored = 0;
    java.io.PrintStream console = System.out;
    System.setOut(new java.io.PrintStream(OutputStream.nullOutputStream()));
    try
    {
      for (int round = 0; round <= 16; round++)
      {
        // The last round is the one with the cut off answers
        int silent = round < 16 ? round : 0;
        String trouble = round < 16 ? silent + " calls without an answer" : "answers cut off";
        String user = "unit|silent" + round, key = "Google Drive s" + round + "@example.org", project = key + "/mydrive/box";
        FakeDrive fake = new FakeDrive();
        String box = fake.add("box", "rootid", FOLDER, new byte[0]);
        String config = fake.add("aether.ing.json", box, "application/json", chats.getBytes());
        fake.add("aether.ing.setting.json", "rootid", "application/json", settings.getBytes());
        ing.aether.tools.ai.run.RunSession session = new ing.aether.tools.ai.run.RunSession("silent" + round, null);
        session.setAttribute(ing.aether.Aether.SessionAccountID, user);
        session.setAttribute(ing.aether.Aether.SessionEmail, "s@example.org");
        session.setAttribute("workingDirectory", project);
        ing.aether.SessionTracker.setSessionData(session, new HashMap<>());
        ing.aether.SessionTracker.registerProvider(user, key, new GoogleDriveProvider("s@example.org", key, fake, key));
        fake.cut = round == 16;

        fake.silent = silent;
        ing.aether.data.UserSettings.ensureLoaded(user, "s@example.org");
        same(fake.count("aether.ing.setting.json"), 1L, "one settings file, " + trouble);
        fake.silent = silent;
        ing.aether.tools.ai.AITools.ensureProjectFiles(session, project);
        same(new String(fake.contents.get(config)), chats, "the project file after the project was opened, " + trouble);
        fake.silent = silent;
        java.util.function.BiConsumer<ing.aether.web.WebSession, Map<String, Object>> add = (s, c) -> c.put("title", "new");
        try
        {
          write.invoke(null, session, project + "/aether.ing.json", add);
          stored++;
        }
        catch (java.lang.reflect.InvocationTargetException e) {}
        check(new String(fake.contents.get(config)).contains("all of them"), "the chats after one was stored, " + trouble);
        same(fake.count("aether.ing.json"), 1L, "one project file, " + trouble);
      }
    }
    finally { System.setOut(console); }
    check(stored > 0, "without trouble it is stored");
  }

  // The same for files and folders: not written twice, not into another folder, and a full folder is not deleted
  public static void aFailedLookupChangesNothing() throws Exception
  {
    java.io.PrintStream console = System.out;
    System.setOut(new java.io.PrintStream(OutputStream.nullOutputStream()));
    try
    {
      for (boolean known : new boolean[] { false, true }) for (int silent = 0; silent < 8; silent++) for (String what : new String[] { "write", "new", "mkdir", "delete" })
      {
        FakeDrive fake = new FakeDrive();
        String box = fake.add("box", "rootid", FOLDER, new byte[0]);
        fake.add("a.txt", box, "text/plain", "old".getBytes());
        GoogleDriveProvider drive = new GoogleDriveProvider("s@example.org", "Google Drive x", fake, "Google Drive x");
        if (known) check(drive.exists("mydrive/box/a.txt"), "it is there");
        fake.silent = silent;
        try
        {
          if ("write".equals(what)) write(drive, "mydrive/box/a.txt", "new");
          else if ("new".equals(what)) write(drive, "mydrive/box/b.txt", "b");
          else if ("mkdir".equals(what)) drive.mkdir("mydrive/box/sub");
          else drive.delete("mydrive/box", false);
          check(!"delete".equals(what), "a folder with a file in it is not deleted, " + silent + " calls without an answer");
        }
        catch (Exception e) {}
        fake.silent = 0;
        String when = what + ", " + silent + " calls without an answer";
        same(fake.count("a.txt"), 1L, "one a.txt: " + when);
        same(fake.files.values().stream().filter(f -> "rootid".equals(((Object[]) f.get("parents"))[0])).count(), 1L, "nothing new beside the folder: " + when);
        check(!Boolean.TRUE.equals(fake.files.get(box).get("trashed")), "the folder stays: " + when);
        check(drive.exists("mydrive/box/a.txt"), "and the file is found again: " + when);
        check(!drive.exists("mydrive/box/none.txt") && !drive.exists("mydrive/none/a.txt") && !drive.exists("id0000000000000000000099"), "what is not there is not there: " + when);
      }
    }
    finally { System.setOut(console); }
  }

  public static void driveSaysWhenSomethingWasNotStored() throws Exception
  {
    FakeDrive fake = new FakeDrive();
    fake.add("a.txt", "root", "text/plain", "one".getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    fake.refuse = true;
    check(fails(() -> { write(drive, "mydrive/a.txt", "two"); return null; }), "a refused upload is an error");
    check(fails(() -> { write(drive, "mydrive/new.txt", "two"); return null; }), "a refused new file is an error");
    check(fails(() -> { drive.delete("mydrive/a.txt", false); return null; }), "a refused deletion is an error");
    check(fails(() -> { drive.rename("mydrive/a.txt", "b.txt"); return null; }), "a refused rename is an error");
    fake.refuse = false;
    write(drive, "mydrive/a.txt", "two");
    same(new String(fake.contents.values().iterator().next()), "two", "stored");
  }

  public static void driveDeletesIntoTheTrash() throws Exception
  {
    FakeDrive fake = new FakeDrive();
    String id = fake.add("a.txt", "root", "text/plain", "one".getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    drive.delete("mydrive/a.txt", false);
    same(fake.files.get(id).get("trashed"), Boolean.TRUE, "in the trash, not destroyed");
    check(!drive.exists("mydrive/a.txt"), "gone from its folder");
    same(drive.getVersion("mydrive/a.txt"), null, "no version");
  }

  public static void driveVersionsFollowTheContent() throws Exception
  {
    FakeDrive fake = new FakeDrive();
    String folder = fake.add("notes", "root", FOLDER, new byte[0]);
    String id = fake.add("a.txt", folder, "text/plain", "one".getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    String before = drive.getVersion("mydrive/notes/a.txt");
    same(drive.getVersion("mydrive/notes/a.txt"), before, "the same while nothing changes");
    fake.put(id, "changed on the phone".getBytes());
    check(!before.equals(drive.getVersion("mydrive/notes/a.txt")), "another one after a change elsewhere");
    write(drive, "mydrive/notes/a.txt", "mine");
    same(drive.versionAfterWrite("mydrive/notes/a.txt", "mine".getBytes()), drive.getVersion("mydrive/notes/a.txt"), "worked out without asking");
    // Deleted and made anew by somebody else: the remembered id must not hide the new file
    fake.files.get(id).put("trashed", Boolean.TRUE);
    fake.add("a.txt", folder, "text/plain", "second".getBytes());
    same(drive.getVersion("mydrive/notes/a.txt"), FakeDrive.md5("second".getBytes()), "the new file of that name");
    same(drive.getVersion("mydrive/notes"), null, "a folder has none");
  }

  // Drive gives a long folder in pages, and lets two files have one name
  public static void allOfAFolderAndTheFileThatWasMeant() throws Exception
  {
    int[] failing = { -1 };
    FakeDrive fake = new FakeDrive()
    {
      @Override @SuppressWarnings("unchecked") public String list(String query, String token)
      {
        if (!query.contains("in parents")) return super.list(query, token);
        int page = token == null ? 0 : Integer.parseInt(token);
        if (page == failing[0]) return null;
        try
        {
          Object[] all = (Object[]) ((Map<String, Object>) new JSON().parse(new JSON.ReaderSource(new java.io.StringReader(super.list(query, null))))).get("files");
          Map<String, Object> out = new HashMap<>();
          out.put("files", java.util.Arrays.copyOfRange(all, Math.min(all.length, page * 100), Math.min(all.length, page * 100 + 100)));
          if (all.length > page * 100 + 100) out.put("nextPageToken", String.valueOf(page + 1));
          return new JSON().toJSON(out);
        }
        catch (Exception e) { throw new IllegalStateException(e); }
      }
    };
    String box = fake.add("box", "rootid", FOLDER, new byte[0]);
    for (int i = 0; i < 250; i++) fake.add("file " + i, box, "text/plain", ("text " + i).getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    same(drive.listFiles("mydrive/box").size(), 250, "all of the pages");
    same(new String(drive.getInputStream("mydrive/box/file 249").readAllBytes()), "text 249", "the last one");
    failing[0] = 1;
    check(fails(() -> drive.listFiles("mydrive/box")), "a page that fails is an error, not the end of the folder");
    failing[0] = -1;

    fake.add("file 7", box, "text/plain", "another".getBytes());
    drive.listFiles("mydrive/box");
    check(fails(() -> { drive.delete("mydrive/box/file 7", false); return null; }), "which of two is meant is not guessed");
    check(fails(() -> { drive.rename("mydrive/box/file 7", "x"); return null; }), "nor when one is renamed");
    same(fake.files.values().stream().filter(f -> Boolean.TRUE.equals(f.get("trashed"))).count(), 0L, "none is gone");
    drive.delete("mydrive/box/file 8", false);
    check(!drive.exists("mydrive/box/file 8"), "one of its own name is deleted");
  }

  // The page must not hear "written" of a text that lies in the trash
  public static void whatIsInTheTrashIsNotWrittenTo() throws Exception
  {
    FakeDrive fake = new FakeDrive();
    String box = fake.add("box", "rootid", FOLDER, new byte[0]), old = fake.add("a.txt", box, "text/plain", "old".getBytes());
    GoogleDriveProvider drive = new GoogleDriveProvider("u", "Google Drive u", fake, "Google Drive u");
    same(new String(drive.getInputStream("mydrive/box/a.txt").readAllBytes()), "old", "it is known");
    fake.files.get(old).put("trashed", Boolean.TRUE);
    write(drive, "mydrive/box/a.txt", "new");
    same(new String(fake.contents.get(old)), "old", "the one in the trash stays as it is");
    same(new String(drive.getInputStream("mydrive/box/a.txt").readAllBytes()), "new", "a new one has the text");
  }

  // A pipe never ends: opening one, or copying it, would wait for ever. And a copy onto itself emptied the file
  public static void aFolderOnDiskWithOddThingsInIt() throws Exception
  {
    java.nio.file.Path root = java.nio.file.Files.createTempDirectory("aether-odd");
    java.nio.file.Files.createDirectories(root.resolve("box"));
    java.nio.file.Files.write(root.resolve("box/a.txt"), "kept".getBytes());
    if (new ProcessBuilder("mkfifo", root.resolve("box/pipe").toString()).start().waitFor() != 0) return;
    ing.aether.data.LocalFileProvider p = new ing.aether.data.LocalFileProvider("u", root.toString(), "Disk");
    boolean[] ended = { false };
    Thread t = new Thread(() ->
    {
      try { TextFile.read(p, "box/pipe"); } catch (Exception e) {}
      ended[0] = true;
    });
    t.setDaemon(true);
    t.start();
    t.join(4000);
    check(ended[0], "reading a pipe comes to an end");
    try { p.copy("box/a.txt", "box/a.txt"); } catch (Exception e) {}
    same(new String(java.nio.file.Files.readAllBytes(root.resolve("box/a.txt"))), "kept", "a file copied onto itself");
  }

  // Two projects side by side, the first with links into the second: to a folder, to a file, and one in a folder of its own
  static java.nio.file.Path linked() throws Exception
  {
    java.nio.file.Path root = java.nio.file.Files.createTempDirectory("aether-links"), other = root.resolve("other/deep");
    java.nio.file.Files.createDirectories(other);
    java.nio.file.Files.createDirectories(root.resolve("box/sub/real"));
    java.nio.file.Files.write(other.resolve("kept.txt"), "kept".getBytes());
    java.nio.file.Files.write(root.resolve("box/sub/real/a.txt"), "a".getBytes());
    java.nio.file.Files.createSymbolicLink(root.resolve("box/folder"), root.resolve("other"));
    java.nio.file.Files.createSymbolicLink(root.resolve("box/file"), other.resolve("kept.txt"));
    java.nio.file.Files.createSymbolicLink(root.resolve("box/nowhere"), root.resolve("gone"));
    java.nio.file.Files.createSymbolicLink(root.resolve("box/sub/folder"), root.resolve("other"));
    return root;
  }

  // Deletes the links one by one and then the folder with the last one in it
  static void deleteLinks(ing.aether.data.FileProvider p, java.nio.file.Path root) throws Exception
  {
    for (String link : new String[] { "box/folder", "box/file", "box/nowhere" })
    {
      p.delete(link, true);
      check(!java.nio.file.Files.exists(root.resolve(link), java.nio.file.LinkOption.NOFOLLOW_LINKS), link + " is deleted");
      check(java.nio.file.Files.exists(root.resolve("other/deep/kept.txt")), link + " took what it points to with it");
    }
    p.delete("box/sub", true);
    check(!java.nio.file.Files.exists(root.resolve("box/sub")), "a folder goes with all that is in it");
    check(java.nio.file.Files.exists(root.resolve("other/deep/kept.txt")), "a link inside took what it points to with it");
  }

  public static void aDeletedLinkLeavesWhatItPointsTo() throws Exception
  {
    java.nio.file.Path root = linked();
    deleteLinks(new ing.aether.data.LocalFileProvider("u", root.toString(), "Disk"), root);
    // The folder of --local: the links lead out of it. They can be deleted, and nothing beside the folder is in reach
    java.nio.file.Path again = linked();
    ing.aether.data.LocalFolder local = new ing.aether.data.LocalFolder("u", again.resolve("box").toFile(), "Disk");
    for (String path : new String[] { "other", "other/deep", "box/../other", "box/folder/deep", "box/folder/deep/kept.txt" }) check(fails(() -> { local.delete(path, true); return null; }), path + " is out of reach");
    check(java.nio.file.Files.exists(again.resolve("other/deep/kept.txt")), "and stays");
    deleteLinks(local, again);
  }

  // A folder called "files" used to cut the path: deleting files/old.txt asked the storage to delete the project
  public static void theAiReachesFoldersOfAnyName() throws Exception
  {
    java.io.File root = java.nio.file.Files.createTempDirectory("aether-unit").toFile();
    new java.io.File(root, "box/files/read").mkdirs();
    java.io.File old = new java.io.File(root, "box/files/read/old.txt");
    java.nio.file.Files.write(old.toPath(), "one\r\ntwo\r\n".getBytes());
    ing.aether.tools.ai.run.RunSession session = new ing.aether.tools.ai.run.RunSession("unit", null);
    session.setAttribute(ing.aether.Aether.SessionAccountID, "unit|1");
    session.setAttribute(ing.aether.Aether.SessionEmail, "unit@example.org");
    session.setAttribute("workingDirectory", "Disk/box");
    ing.aether.SessionTracker.setSessionData(session, new HashMap<>());
    ing.aether.SessionTracker.registerProvider("unit|1", "Disk", new ing.aether.data.LocalFileProvider("unit@example.org", root.getPath(), "Disk"));
    same(ing.aether.tools.ai.AITools.listFiles(session, "files").size(), 1, "the folder itself is listed, not its parent");
    ing.aether.tools.ai.AITools.patchFile(session, "files/read/old.txt", "one\ntwo", "1\n2");
    same(new String(java.nio.file.Files.readAllBytes(old.toPath())), "1\r\n2\r\n", "an edit across Windows lines");
    ing.aether.tools.ai.AITools.createFile(session, "b.txt", "b");
    check(fails(() -> { ing.aether.tools.ai.AITools.renameFile(session, "b.txt", "files"); return null; }), "a rename does not replace what is there");
    ing.aether.tools.ai.AITools.deleteFile(session, "files/read/old.txt");
    check(!old.exists() && old.getParentFile().exists(), "exactly the file is deleted");
  }

  public static void textKeepsItsEncoding() throws Exception
  {
    byte[] latin = "caf\u00e9 \u20ac\r\n".getBytes("windows-1252");
    TextFile file = TextFile.decode(latin);
    same(file.charset, "windows-1252", "recognised");
    same(new String(TextFile.encode(file.text, file.charset), "ISO-8859-1"), new String(latin, "ISO-8859-1"), "the same bytes again");
    check(fails(() -> TextFile.encode("\u65e5", "windows-1252")), "a character it does not have is an error");
    byte[] wide = "\ufeffhi".getBytes("UTF-16LE");
    same(TextFile.decode(wide).charset, "UTF-16LE", "UTF-16 by its mark");
    same(TextFile.encode(TextFile.decode(wide).text, "UTF-16LE").length, wide.length, "its mark stays");
    same(TextFile.decode(new byte[] { 'P', 'K', 3, 0, 1 }), null, "binary is not text");
    byte[] odd = { 'a', (byte) 0x81, 'b' };
    same(new String(TextFile.encode(TextFile.decode(odd).text, TextFile.decode(odd).charset), "ISO-8859-1"), new String(odd, "ISO-8859-1"), "bytes no table knows survive");
  }

  public static void scriptValuesCannotEndTheScript()
  {
    String out = AjaxText.script(Map.of("t", "a</script><b>]]>\r\n\u0000\u2028\ud83d\ude00\ud83d"));
    check(!out.contains("<") && !out.contains("\r") && !out.contains("\u0000") && !out.contains("\u2028"), out);
    check(out.contains("\ud83d\ude00") && out.endsWith("\\ud83d\"}"), "an emoji stays, half of one is escaped: " + out);
    same(AjaxText.wrap("<ajax><script>x(" + out + ")</script></ajax>").contains("]]>\\r"), false, "the CDATA section is not cut");
  }
}
