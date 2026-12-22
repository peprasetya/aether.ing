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
  static class FakeDrive extends Drive
  {
    final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
    final Map<String, byte[]> contents = new HashMap<>();
    boolean refuse = false;
    int next = 0;

    FakeDrive()
    {
      super(null);
    }

    String add(String name, String parent, String type, byte[] content)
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

    @Override public String listDrives(String token) { return "{\"drives\":[]}"; }

    @Override public String list(String query, String token)
    {
      String parent = query.startsWith("'") ? query.substring(1, query.indexOf("' in parents")) : "";
      List<Object> out = new ArrayList<>();
      for (Map<String, Object> f : files.values()) if ((parent.equals(((Object[]) f.get("parents"))[0]) || "root".equals(parent) && "rootid".equals(((Object[]) f.get("parents"))[0])) && !Boolean.TRUE.equals(f.get("trashed"))) out.add(f);
      return new JSON().toJSON(Map.of("files", out.toArray()));
    }

    @Override public String getMetadata(String id)
    {
      if ("root".equals(id)) return "{\"id\":\"rootid\",\"mimeType\":\"application/vnd.google-apps.folder\"}";
      return files.containsKey(id) ? new JSON().toJSON(files.get(id)) : null;
    }

    @Override public InputStream download(String id) { return new ByteArrayInputStream(contents.get(id)); }
    @Override public String createFile(String name, String type, String parent) { return refuse ? null : new JSON().toJSON(files.get(add(name, parent, type, new byte[0]))); }
    @Override public String trash(String id) { if (refuse) return null; files.get(id).put("trashed", Boolean.TRUE); return "{}"; }
    @Override public String rename(String id, String name) { if (refuse) return null; files.get(id).put("name", name); return "{}"; }
    @Override public String upload(String id, byte[] content, String type) { if (refuse) return null; put(id, content); return "{}"; }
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
