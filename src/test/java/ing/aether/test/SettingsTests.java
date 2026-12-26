package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.GoogleDriveProvider;
import ing.aether.data.UserSettings;
import ing.aether.test.StorageTests.FakeDrive;
import ing.aether.tools.JSON;
import ing.aether.tools.VibedCrypto;

/** aether.json holds the keys, the lists of who may sign in and all settings: whatever happens while it is saved, it stays. */
public class SettingsTests
{
  private interface Test
  {
    void run(Path folder) throws Exception;
  }

  private static void inFolder(Test test) throws Exception
  {
    Path folder = Files.createTempDirectory("aether-settings-");
    try { test.run(folder); }
    finally
    {
      List<Path> all;
      try (Stream<Path> files = Files.walk(folder)) { all = files.sorted(Comparator.reverseOrder()).collect(Collectors.toList()); }
      for (Path file : all) Files.delete(file);
    }
  }

  private static byte[] bytes(String text)
  {
    return text.getBytes(StandardCharsets.UTF_8);
  }

  private static String text(Path file) throws IOException
  {
    return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
  }

  private static String names(Path folder) throws IOException
  {
    try (Stream<Path> files = Files.list(folder)) { return files.map(f -> f.getFileName().toString()).sorted().collect(Collectors.joining(" ")); }
  }

  private static final String CLASSES = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator)).map(p -> new File(p).getAbsolutePath()).collect(Collectors.joining(File.pathSeparator));

  // What such a program of its own says, line by line
  private static List<String> said(Path folder, String... command) throws Exception
  {
    Process program = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
    List<String> lines = new String(program.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.startsWith("WARN: ")).collect(Collectors.toList());
    program.waitFor(20, TimeUnit.SECONDS);
    return lines;
  }

  // A server whose settings are changed: without trouble, then while they cannot be saved, then without trouble again
  public static class Changer
  {
    private static void change(String to)
    {
      String answer = "saved";
      try { Aether.save(Map.of("AllowedUsers", new Object[] { to }, "SearchKey", new Object[] { "key of " + to })); }
      catch (IOException e) { answer = "not saved"; }
      System.out.println(answer + ", " + Aether.getProperties("AllowedUsers")[0] + ", " + Aether.getProperties("SearchKey")[0]);
    }

    public static void main(String[] args) throws Exception
    {
      change("one");
      Path inTheWay = Files.createDirectories(Path.of("aether.json.tmp", "in the way"));
      change("two");
      Aether.setProperty("KeySet", Map.of("KeyID", "0123"));
      System.out.println(Aether.getProperty("KeySet") + " " + text(Path.of("aether.json")).contains("KeySet"));
      Files.delete(inTheWay);
      Files.delete(inTheWay.getParent());
      change("three");
    }
  }

  // Whoever changes something is told whether it is stored. What the server has made for itself it goes on with meanwhile
  public static void whatCannotBeSavedDoesNotCount() throws Exception
  {
    inFolder(folder ->
    {
      List<String> lines = said(folder, System.getProperty("java.home") + "/bin/java", "-cp", CLASSES, Changer.class.getName());
      same(String.join(" / ", lines), "saved, one, key of one / not saved, one, key of one / {KeyID=0123} false / saved, three, key of three", "what is told, and what counts");
      Map<?, ?> left = (Map<?, ?>) new JSON().parse(new JSON.ReaderSource(new StringReader(text(folder.resolve("aether.json")))));
      same(((Object[]) left.get("AllowedUsers"))[0] + " " + left.containsKey("KeySet"), "three true", "all of it is stored in the end");
    });
  }

  // Writes a text of that length in place of the settings
  public static class Writer
  {
    public static void main(String[] args)
    {
      try
      {
        VibedCrypto.replace(new File("aether.json"), bytes("n".repeat(Integer.parseInt(args[0]))));
        System.out.println("saved");
      }
      catch (IOException e) { System.out.println("not saved"); }
    }
  }

  // Where only the file itself can be written, and it has no room for more: as on a full disk, only that the limit of 4096
  // bytes here is one for each file of the program
  public static void aLongerTextWithoutRoomForItLeavesTheOldOneWhole() throws Exception
  {
    inFolder(folder ->
    {
      Path protectedFolder = Files.createDirectory(folder.resolve("protected"));
      Path file = Files.write(protectedFolder.resolve("aether.json"), bytes("o".repeat(3000)));
      Files.setPosixFilePermissions(protectedFolder, PosixFilePermissions.fromString("r-xr-xr-x"));
      try
      {
        for (int length : new int[] { 9000, 4000, 9000, 100, 4096 })
        {
          String before = text(file), after = length > 4096 ? before : "n".repeat(length);
          List<String> lines = said(protectedFolder, "sh", "-c", "ulimit -f 8 && exec \"$@\"", "sh", System.getProperty("java.home") + "/bin/java", "-XX:-UsePerfData", "-cp", CLASSES, Writer.class.getName(), String.valueOf(length));
          same(String.join(" / ", lines), length > 4096 ? "not saved" : "saved", "a text of " + length);
          check(text(file).equals(after), "after a text of " + length + " there are " + text(file).length() + " bytes, of " + text(file).chars().distinct().count() + " kinds");
        }
        same(names(protectedFolder), "aether.json", "nothing is left beside it");
      }
      finally { Files.setPosixFilePermissions(protectedFolder, PosixFilePermissions.fromString("rwxr-xr-x")); }
    });
  }

  private interface Change
  {
    void make() throws Exception;
  }

  // The same text for the same settings, in whatever order they lie and however their lists are kept
  private static String plain(Object value)
  {
    if (value instanceof Map)
    {
      Map<String, String> sorted = new TreeMap<>();
      ((Map<?, ?>) value).forEach((k, v) -> sorted.put(String.valueOf(k), plain(v)));
      return sorted.toString();
    }
    if (value instanceof Object[]) return plain(Arrays.asList((Object[]) value));
    if (value instanceof Collection) return ((Collection<?>) value).stream().map(SettingsTests::plain).collect(Collectors.joining(", ", "[", "]"));
    return String.valueOf(value);
  }

  private static Map<String, Object> entry(String key, String name)
  {
    return new HashMap<>(Map.of(key, name, "type", "ssh", "host", "127.0.0.1", "user", "me", "url", "http://127.0.0.1:9/" + name));
  }

  // A user's own settings lie in their Google Drive, and that may not take a change. What Aether goes by is what lies there
  public static void whatTheDriveDidNotTakeDoesNotCount() throws Exception
  {
    String user = "unit|own", email = "own@example.org", key = "Google Drive " + email;
    ing.aether.tools.ai.run.RunSession session = new ing.aether.tools.ai.run.RunSession("own", null);
    session.setAttribute(Aether.SessionAccountID, user);
    SessionTracker.setSessionData(session, new HashMap<>());
    FakeDrive drive = new FakeDrive();
    SessionTracker.registerProvider(user, key, new GoogleDriveProvider(email, key, drive, key));
    java.io.PrintStream console = System.out;
    System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
    try
    {
      UserSettings.ensureLoaded(user, email);
      String file = (String) SessionTracker.getUserData(user).get(UserSettings.KEY_SETTINGS_FILE_ID);
      java.util.concurrent.Callable<String> here = () -> plain(SessionTracker.getUserData(user).get(UserSettings.KEY_SETTINGS)), there = () -> plain(new JSON().parse(new JSON.ReaderSource(new StringReader(new String(drive.contents.get(file), StandardCharsets.UTF_8)))));
      Map<String, Change> changes = new LinkedHashMap<>();
      changes.put("a storage", () -> UserSettings.addProvider(user, email, entry("name", "box"), null));
      changes.put("a storage of the same name", () ->
      {
        Map<String, Object> other = entry("name", "box");
        other.put("host", "127.0.0.2");
        UserSettings.addProvider(user, email, other, "");
      });
      changes.put("a Dropbox", () -> UserSettings.addDropbox(user, email, "Drop", "me@example.org", ""));
      changes.put("an MCP server", () -> UserSettings.addMcpServer(user, entry("name", "docs"), ""));
      changes.put("another MCP server", () -> UserSettings.addMcpServer(user, entry("name", "more"), null));
      changes.put("a schedule", () -> UserSettings.saveSchedules(user, List.of(entry("id", "early"), entry("id", "late"))));
      changes.put("a schedule switched off", () ->
      {
        List<Map<String, Object>> all = UserSettings.getSchedules(user);
        all.get(0).put("enabled", false);
        UserSettings.saveSchedules(user, all);
      });
      changes.put("a browser to notify", () -> UserSettings.addPushSubscription(user, entry("endpoint", "https://push.example.org/1")));
      changes.put("an MCP server removed", () -> UserSettings.removeMcpServer(user, "docs"));
      changes.put("a storage removed", () -> UserSettings.removeProvider(user, "box"));
      changes.put("a Dropbox removed", () -> UserSettings.removeProvider(user, "Drop"));
      for (Map.Entry<String, Change> change : changes.entrySet())
      {
        String before = there.call(), error = null;
        drive.refuse = true;
        try { change.getValue().make(); } catch (Exception e) { error = e.getMessage(); }
        same(error, "The settings could not be stored", change.getKey());
        same(here.call(), before, change.getKey() + ", not taken by the Drive");
        same(there.call(), before, change.getKey() + ", in the Drive");
        drive.refuse = false;
        change.getValue().make();
        check(!there.call().equals(before), change.getKey() + " is stored");
        same(here.call(), there.call(), change.getKey());
      }
      // An access token lies in another file, encrypted. No server was started here, so there is no key for that: an entry
      // whose token cannot be stored is not added
      String stored = there.call();
      for (Change late : List.<Change>of(() -> UserSettings.addDropbox(user, email, "Late", "", "token"), () -> UserSettings.addMcpServer(user, entry("name", "late"), "token")))
      {
        String error = null;
        try { late.make(); } catch (Exception e) { error = e.getMessage(); }
        same(error, "the server has no key to encrypt the access tokens with", "an entry with a token");
        same(here.call() + there.call(), stored + stored, "after an entry with a token");
      }
      same(UserSettings.getMcpServers(user).size() + " " + UserSettings.getProviders(user).size() + " " + UserSettings.getSchedules(user).size(), "1 0 2", "what is left");
      // What has happened somewhere else already counts here, stored or not: a voice that was added to the library or taken
      // out of it, and a browser that has gone. It is stored with the next change
      UserSettings.addVoice(user, "Anna");
      drive.refuse = true;
      String refused = null;
      try { UserSettings.addVoice(user, "Bert"); } catch (Exception e) { refused = e.getMessage(); }
      same(refused, "The settings could not be stored", "a voice");
      UserSettings.removeVoice(user, "Anna");
      UserSettings.removePushSubscription(user, "https://push.example.org/1");
      same(UserSettings.getVoices(user) + " " + UserSettings.getPushSubscriptions(user).size(), "[Bert] 0", "here");
      check(there.call().contains("Anna") && there.call().contains("push.example.org") && !there.call().contains("Bert"), "the Drive has the old ones");
      drive.refuse = false;
      UserSettings.addVoice(user, "Cleo");
      same(here.call(), there.call(), "stored with the next change");
      same(UserSettings.getVoices(user).toString(), "[Bert, Cleo]", "their voices");
    }
    finally { System.setOut(console); }
  }

  // A server that does nothing but save its settings. It is killed from outside, in the middle of it
  public static class Saver
  {
    public static void main(String[] args)
    {
      Aether.setProperty("KeySet", Map.of("KeyID", "0123456789abcdef"));
      System.out.println("SAVING");
      for (long n = 0; ; n++) Aether.setProperties("SearchKey", new Object[] { "number " + n });
    }
  }

  public static void aServerThatIsKilledWhileItSavesKeepsItsSettings() throws Exception
  {
    inFolder(folder ->
    {
      List<Process> servers = new ArrayList<>();
      for (int i = 0; i < 12; i++)
      {
        Path own = Files.createDirectory(folder.resolve("server" + i));
        servers.add(new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-XX:TieredStopAtLevel=1", "-cp", CLASSES, Saver.class.getName()).directory(own.toFile()).redirectErrorStream(true).start());
      }
      for (int i = 0; i < servers.size(); i++)
      {
        Process server = servers.get(i);
        byte[] first = new byte[6];
        int read = server.getInputStream().readNBytes(first, 0, 6);
        same(new String(first, 0, read, StandardCharsets.UTF_8), "SAVING", "the server started");
        Thread.sleep(20 + i * 7);
        server.destroyForcibly().waitFor(20, TimeUnit.SECONDS);
      }
      for (int i = 0; i < servers.size(); i++)
      {
        String left = text(folder.resolve("server" + i).resolve("aether.json"));
        check(left.length() > 0, "server " + i + " has an empty aether.json");
        Object settings = new JSON().parse(new JSON.ReaderSource(new StringReader(left)));
        check(((Map<?, ?>) settings).containsKey("KeySet"), "server " + i + " has its key still: " + left);
      }
    });
  }

  public static void whoMayReadTheSettingsStaysTheSame() throws Exception
  {
    inFolder(folder ->
    {
      Path file = folder.resolve("aether.json");
      VibedCrypto.replace(file.toFile(), bytes("first"));
      same(text(file), "first", "a new server's");
      for (String rights : new String[] { "rw-------", "rw-r-----", "rw-rw-r--" })
      {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(rights));
        VibedCrypto.replace(file.toFile(), bytes("for " + rights));
        same(text(file), "for " + rights, "saved");
        same(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), rights, "the rights");
      }
      same(names(folder), "aether.json", "nothing is left beside it");
    });
  }

  // What a crash left beside it is in nobody's way
  // It holds the server's key and the secrets of its sign-in providers
  public static void newSettingsAreForTheServerOnly() throws Exception
  {
    inFolder(folder ->
    {
      Path file = folder.resolve("aether.json");
      VibedCrypto.replace(file.toFile(), bytes("{}"));
      same(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "rw-------", "who may read a new one");
    });
  }

  public static void theNextSaveClearsUpAfterACrash() throws Exception
  {
    inFolder(folder ->
    {
      Path file = Files.write(folder.resolve("aether.json"), bytes("old"));
      Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
      Path half = Files.write(folder.resolve("aether.json.tmp"), bytes("a longer text that was not finis"));
      Files.setPosixFilePermissions(half, PosixFilePermissions.fromString("r--r--r--"));
      VibedCrypto.replace(file.toFile(), bytes("new"));
      same(text(file) + " " + names(folder), "new aether.json", "saved, and nothing is left beside it");
      same(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "rw-------", "the rights");
    });
  }

  // The server may change this file, but make no other: it is saved all the same, as it always was
  public static void inAProtectedFolderTheSettingsAreStillSaved() throws Exception
  {
    inFolder(folder ->
    {
      Path protectedFolder = Files.createDirectory(folder.resolve("protected"));
      Path file = Files.write(protectedFolder.resolve("aether.json"), bytes("old"));
      Files.setPosixFilePermissions(protectedFolder, PosixFilePermissions.fromString("r-xr-xr-x"));
      try
      {
        VibedCrypto.replace(file.toFile(), bytes("new"));
        same(text(file) + " " + names(protectedFolder), "new aether.json", "saved");
      }
      finally { Files.setPosixFilePermissions(protectedFolder, PosixFilePermissions.fromString("rwxr-xr-x")); }
    });
  }

  public static void whereALinkIsUsedTheFileItLeadsToIsSaved() throws Exception
  {
    inFolder(folder ->
    {
      Path real = Files.write(Files.createDirectory(folder.resolve("safe")).resolve("settings.json"), bytes("old"));
      Path link = Files.createSymbolicLink(folder.resolve("aether.json"), Path.of("safe", "settings.json"));
      VibedCrypto.replace(link.toFile(), bytes("new"));
      check(Files.isSymbolicLink(link), "the link is still one");
      same(text(real), "new", "the file it leads to");
      same(names(folder) + " " + names(folder.resolve("safe")), "aether.json safe settings.json", "nothing is left beside them");
    });
  }

  // As on a full disk: the new text cannot be written beside the old one
  public static void settingsThatCannotBeSavedAreNotLost() throws Exception
  {
    inFolder(folder ->
    {
      Path file = Files.write(folder.resolve("aether.json"), bytes("old"));
      Files.createDirectories(folder.resolve("aether.json.tmp").resolve("in the way"));
      boolean failed = false;
      try { VibedCrypto.replace(file.toFile(), bytes("new")); }
      catch (IOException e) { failed = true; }
      check(failed, "whoever saves is told");
      same(text(file), "old", "the settings of before");
    });
  }

  public static void settingsProtectedFromBeingWrittenStayAsTheyAre() throws Exception
  {
    inFolder(folder ->
    {
      Path file = Files.write(folder.resolve("aether.json"), bytes("old"));
      Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"));
      // The computer's administrator may write everything
      if (Files.isWritable(file)) return;
      boolean failed = false;
      try { VibedCrypto.replace(file.toFile(), bytes("new")); }
      catch (IOException e) { failed = true; }
      check(failed, "whoever saves is told");
      same(text(file) + " " + names(folder), "old aether.json", "the settings of before, and nothing beside them");
    });
  }
}
