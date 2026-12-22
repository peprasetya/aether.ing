package ing.aether.data;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import ing.aether.tools.ai.AITools;
import ing.aether.tools.ai.ImageWorker;
import ing.aether.tools.ai.MediaWorker;

/**
 * Finds files below a folder of one storage, by name or by what is written in them. Each storage is asked the way it
 * answers fastest: an SSH server runs find and grep itself, Google Drive and Dropbox have an index, and the rest is
 * walked. Hidden folders and those that hold no work of the user (.git, node_modules, ...) are left out.
 */
public class FileSearch
{
  public static final int MAX_NAMES = 100;
  public static final int MAX_LINES = 300;
  private static final int MAX_LINES_PER_FILE = 20;
  private static final int MAX_WALKED = 4000;
  private static final long MAX_TEXT_BYTES = 1024 * 1024;
  private static final int MAX_LINE_CHARS = 240;
  private static final long MAX_MILLIS = 15000;
  private static final int READERS = 8;

  // path: below the storage; folder: where it lies, for people to read; line 0 when the name was found
  public static class Hit
  {
    public final String path, name, folder, text;
    public final int line;
    public final boolean directory;

    public Hit(String path, String name, String folder, boolean directory, int line, String text)
    {
      this.path = path;
      this.name = name;
      this.folder = folder;
      this.directory = directory;
      this.line = line;
      this.text = text;
    }

    public Map<String, Object> toMap(String storage)
    {
      Map<String, Object> m = new HashMap<>();
      m.put("path", storage + "/" + path);
      m.put("name", name);
      m.put("folder", folder);
      m.put("directory", directory);
      m.put("line", line);
      if (text != null) m.put("text", text);
      return m;
    }
  }

  // partial: there is more than was looked at or is shown
  public static class Result
  {
    public final List<Hit> hits = Collections.synchronizedList(new ArrayList<>());
    public volatile boolean partial = false;
  }

  private static String[] words(String query)
  {
    return query.trim().toLowerCase(Locale.ROOT).split("\\s+");
  }

  private static Hit hit(String root, String relative, boolean directory, int line, String text)
  {
    int slash = relative.lastIndexOf('/');
    return new Hit(root.isEmpty() ? relative : root + "/" + relative, relative.substring(slash + 1), slash < 0 ? "" : relative.substring(0, slash), directory, line, text);
  }

  // Every word has to be somewhere in the path below the folder. The best matches come first
  public static Result names(FileProvider provider, String root, String query) throws Exception
  {
    Result result = new Result();
    String[] words = words(query);
    if (words[0].isEmpty()) return result;
    if (provider instanceof SshFileProvider && sshNames((SshFileProvider) provider, root, words, result)) return sort(result, words);
    if (provider instanceof LocalFileProvider || provider instanceof SshFileProvider)
    {
      for (Hit h : walk(provider, root, result, null)) if (contains(path(h), words)) result.hits.add(h);
      return sort(result, words);
    }
    // The storage's own index knows names only: it is asked for the longest word, the others are looked for in the path
    String longest = words[0];
    for (String w : words) if (w.length() > longest.length()) longest = w;
    for (FileItem item : provider.search(longest, root))
    {
      Object shown = item.getAttributes().get("folder");
      String below = root.isEmpty() || !item.getPath().startsWith(root + "/") ? item.getPath() : item.getPath().substring(root.length() + 1);
      String folder = shown != null ? String.valueOf(shown) : below.contains("/") ? below.substring(0, below.lastIndexOf('/')) : "";
      Hit h = new Hit(item.getPath(), item.getName(), folder, item.getType() == FileItem.TYPEDIRECTORY, 0, null);
      if (contains(path(h), words)) result.hits.add(h);
    }
    return sort(result, words);
  }

  private static String path(Hit h)
  {
    return (h.folder.isEmpty() ? h.name : h.folder + "/" + h.name).toLowerCase(Locale.ROOT);
  }

  private static boolean contains(String text, String[] words)
  {
    for (String w : words) if (!text.contains(w)) return false;
    return true;
  }

  private static Result sort(Result result, String[] words)
  {
    String last = words[words.length - 1];
    result.hits.sort(Comparator.comparingInt((Hit h) ->
    {
      String name = h.name.toLowerCase(Locale.ROOT);
      return (name.equals(String.join(" ", words)) ? 0 : contains(name, words) ? (name.startsWith(words[0]) ? 1 : 2) : name.contains(last) ? 3 : 4) * 10 + (h.directory ? 1 : 0);
    }).thenComparingInt(h -> path(h).length()).thenComparing(FileSearch::path));
    if (result.hits.size() > MAX_NAMES)
    {
      result.hits.subList(MAX_NAMES, result.hits.size()).clear();
      result.partial = true;
    }
    return result;
  }

  // The lines that hold the query, capitals ignored
  public static Result text(FileProvider provider, String root, String query) throws Exception
  {
    Result result = new Result();
    String wanted = query.trim();
    if (wanted.isEmpty()) return result;
    if (provider instanceof SshFileProvider && sshText((SshFileProvider) provider, root, wanted, result)) return finish(result);
    List<Hit> files = new ArrayList<>();
    if (provider instanceof GoogleDriveProvider)
    {
      for (FileItem item : ((GoogleDriveProvider) provider).searchText(wanted, root)) files.add(new Hit(item.getPath(), item.getName(), String.valueOf(item.getAttributes().getOrDefault("folder", "")), false, 0, null));
    }
    else files = walk(provider, root, result, h -> !ImageWorker.isImagePath(h.name) && !MediaWorker.isMediaPath(h.name));
    long deadline = System.currentTimeMillis() + MAX_MILLIS;
    ExecutorService readers = Executors.newFixedThreadPool(Math.min(READERS, Math.max(1, files.size())));
    for (Hit f : files) readers.execute(() ->
    {
      if (System.currentTimeMillis() > deadline || result.hits.size() >= MAX_LINES)
      {
        result.partial = true;
        return;
      }
      try
      {
        TextFile file = TextFile.read(provider, f.path);
        if (file != null) lines(file.text, wanted, f, result);
      }
      catch (Exception e) {} // not readable: nothing to find in it
    });
    readers.shutdown();
    if (!readers.awaitTermination(MAX_MILLIS + 5000, TimeUnit.MILLISECONDS))
    {
      result.partial = true;
      readers.shutdownNow();
    }
    return finish(result);
  }

  private static void lines(String text, String query, Hit f, Result result)
  {
    String low = query.toLowerCase(Locale.ROOT);
    String all = text.toLowerCase(Locale.ROOT);
    // A text whose lower case has another length (a few scripts) is compared as it is, so positions stay right
    if (all.length() != text.length())
    {
      all = text;
      low = query;
    }
    int found = 0, line = 1, counted = 0;
    for (int at = all.indexOf(low); at >= 0 && found < MAX_LINES_PER_FILE; at = all.indexOf(low, at))
    {
      for (; counted < at; counted++) if (text.charAt(counted) == '\n') line++;
      int start = text.lastIndexOf('\n', at - 1) + 1;
      int end = text.indexOf('\n', at);
      if (end < 0) end = text.length();
      result.hits.add(new Hit(f.path, f.name, f.folder, false, line, excerpt(text.substring(start, end), at - start)));
      found++;
      at = end;
    }
    if (found == MAX_LINES_PER_FILE) result.partial = true;
  }

  // A long line (minified code) is cut around what was found
  private static String excerpt(String line, int at)
  {
    if (line.length() <= MAX_LINE_CHARS) return line.trim();
    int from = Math.max(0, at - 60);
    return (from > 0 ? "…" : "") + line.substring(from, Math.min(line.length(), from + MAX_LINE_CHARS)).trim() + "…";
  }

  private static Result finish(Result result)
  {
    result.hits.sort(Comparator.comparing(FileSearch::path).thenComparingInt(h -> h.line));
    if (result.hits.size() > MAX_LINES)
    {
      result.hits.subList(MAX_LINES, result.hits.size()).clear();
      result.partial = true;
    }
    return result;
  }

  private static boolean skipped(String folder)
  {
    return folder.startsWith(".") || AITools.SKIP_DIRS.contains(folder) || folder.endsWith(".layers");
  }

  // Everything below the folder, nearest first; with a filter only the files it takes, none of them large
  private static List<Hit> walk(FileProvider provider, String root, Result result, java.util.function.Predicate<Hit> filter) throws Exception
  {
    List<Hit> out = new ArrayList<>();
    ArrayDeque<String> folders = new ArrayDeque<>();
    folders.add("");
    long deadline = System.currentTimeMillis() + MAX_MILLIS;
    while (!folders.isEmpty())
    {
      if (out.size() >= MAX_WALKED || System.currentTimeMillis() > deadline)
      {
        result.partial = true;
        break;
      }
      String folder = folders.poll();
      List<FileItem> items;
      try
      {
        items = provider.listFiles(folder.isEmpty() ? root : root.isEmpty() ? folder : root + "/" + folder);
      }
      catch (Exception e)
      {
        if (folder.isEmpty()) throw e;
        continue;
      }
      for (FileItem item : items)
      {
        boolean directory = item.getType() == FileItem.TYPEDIRECTORY;
        String relative = folder.isEmpty() ? item.getName() : folder + "/" + item.getName();
        if (directory && skipped(item.getName())) continue;
        if (directory) folders.add(relative);
        Hit h = hit(root, relative, directory, 0, null);
        if (filter == null || !directory && item.getSize() <= MAX_TEXT_BYTES && filter.test(h)) out.add(h);
      }
    }
    return out;
  }

  // ---------- SSH: the server's own find and grep ----------

  private static String quote(String text)
  {
    return "'" + text.replace("'", "'\\''") + "'";
  }

  private static String glob(String word)
  {
    return "*" + word.replaceAll("([\\\\*?\\[\\]])", "\\\\$1") + "*";
  }

  private static boolean sshNames(SshFileProvider provider, String root, String[] words, Result result)
  {
    StringBuilder prune = new StringBuilder("-name '.?*'");
    for (String dir : AITools.SKIP_DIRS) prune.append(" -o -name ").append(quote(dir));
    StringBuilder match = new StringBuilder();
    for (String w : words) match.append(" -ipath ").append(quote(glob(w)));
    String script = "find . -type d \\( " + prune + " \\) -prune -o" + match + " -print 2>/dev/null | head -n 2000 | while IFS= read -r f; do if [ -d \"$f\" ]; then printf '%s/\\n' \"$f\"; else printf '%s\\n' \"$f\"; fi; done";
    String out;
    try
    {
      out = provider.output(root, "sh -c " + quote(script), (int) (MAX_MILLIS / 1000), 1024 * 1024);
    }
    catch (Exception e)
    {
      return false; // a server that only does SFTP
    }
    if (out == null) return false;
    for (String line : out.split("\n"))
    {
      if (!line.startsWith("./") || line.length() < 3) continue;
      boolean directory = line.endsWith("/");
      Hit h = hit(root, line.substring(2, line.length() - (directory ? 1 : 0)), directory, 0, null);
      if (!h.name.isEmpty()) result.hits.add(h);
    }
    return true;
  }

  private static boolean sshText(SshFileProvider provider, String root, String query, Result result)
  {
    StringBuilder skip = new StringBuilder("--exclude-dir='.?*'");
    for (String dir : AITools.SKIP_DIRS) skip.append(" --exclude-dir=").append(quote(dir));
    // Status 0 and 1 mean found and not found; anything else is a grep that does not know these options
    String script = "grep -rnIiF --null -m " + MAX_LINES_PER_FILE + " " + skip + " -e " + quote(query) + " . 2>/dev/null; [ $? -le 1 ] && printf 'searched'";
    String out;
    try
    {
      out = provider.output(root, "sh -c " + quote(script), (int) (MAX_MILLIS / 1000), 2 * 1024 * 1024);
    }
    catch (Exception e)
    {
      return false;
    }
    if (out == null) return false;
    // Without the word at the end the output was cut or the time was up; what there is still counts
    if (!out.endsWith("searched"))
    {
      if (out.isEmpty()) return false;
      result.partial = true;
    }
    for (String line : out.split("\n"))
    {
      int zero = line.indexOf('\0');
      int colon = zero < 0 ? -1 : line.indexOf(':', zero);
      if (!line.startsWith("./") || colon < 0) continue;
      try
      {
        String text = line.substring(colon + 1).replace("\r", "");
        result.hits.add(hit(root, line.substring(2, zero), false, Integer.parseInt(line.substring(zero + 1, colon)), excerpt(text, Math.max(0, text.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT))))));
      }
      catch (NumberFormatException e) {}
    }
    return true;
  }
}
