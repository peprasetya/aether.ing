package ing.aether.data;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * FileProvider implementation for the local filesystem.
 */
public class LocalFileProvider implements FileProvider 
{
  private final String providerId;
  private final String rootPath;
  private final String displayName;

  public LocalFileProvider(String providerId, String rootPath, String displayName) 
  {
    this.providerId = providerId;
    this.rootPath = rootPath;
    this.displayName = displayName;
  }

  @Override
  public String getProviderId() {return providerId;}

  @Override
  public String getScheme() {return "local";}

  @Override
  public String getRootDisplayName() {return displayName;}

  @Override
  public FileItem getFileItem(String path) throws Exception 
  {
    File file = resolve(path);
    if (!file.exists()) return null;
    return toFileItem(file, path);
  }

  @Override
  public List<FileItem> listFiles(String path) throws Exception 
  {
    File dir = resolve(path);
    if (!dir.exists() || !dir.isDirectory()) return Collections.emptyList();
    
    File[] files = dir.listFiles();
    if (files == null) return Collections.emptyList();
    
    List<FileItem> items = new ArrayList<>();
    for (File f : files) 
    {
      if (f.getName().startsWith(".")) continue;
      String subPath = (path.isEmpty() ? "" : path + "/") + f.getName();
      items.add(toFileItem(f, subPath));
    }
    return items;
  }

  @Override
  public boolean exists(String path) throws Exception {return resolve(path).exists();}

  @Override
  public boolean isDirectory(String path) throws Exception {return resolve(path).isDirectory();}

  @Override
  public void createFile(String path) throws Exception {if (!resolve(path).createNewFile()) throw new IOException("File already exists: " + path);}

  @Override
  public void mkdir(String path) throws Exception {resolve(path).mkdirs();}

  @Override
  public InputStream getInputStream(String path) throws Exception {return new FileInputStream(readable(path));}

  // A named pipe would keep whoever opens it waiting for ever
  private File readable(String path) throws IOException
  {
    File file = resolve(path);
    if (file.exists() && !file.isFile()) throw new IOException(file.isDirectory() ? "this is a folder" : "this is no ordinary file");
    return file;
  }

  @Override
  public InputStream getInputStream(String path, long offset, long length) throws Exception 
  {
    RandomAccessFile raf = new RandomAccessFile(readable(path), "r");
    try { raf.seek(offset); } catch (IOException e) { raf.close(); throw e; }
    return new InputStream() 
    {
      private long remaining = length;
      @Override
      public int read() throws IOException 
      {
        if (remaining <= 0) return -1;
        int b = raf.read();
        if (b != -1) remaining--;
        return b;
      }
      @Override
      public int read(byte[] b, int off, int len) throws IOException
      {
        if (len == 0) return 0;
        if (remaining <= 0) return -1;
        int n = raf.read(b, off, (int) Math.min(len, remaining));
        if (n > 0) remaining -= n;
        return n;
      }
      @Override
      public void close() throws IOException {raf.close();}
    };
  }

  @Override
  public OutputStream getOutputStream(String path) throws Exception {return new FileOutputStream(resolve(path));}

  // A disk that is full breaks off in the middle of a text: then the old one is put back
  @Override
  public void write(String path, byte[] content) throws Exception
  {
    File file = resolve(path);
    byte[] before = file.isFile() && file.length() <= TextFile.MAX_BYTES ? Files.readAllBytes(file.toPath()) : null;
    try (OutputStream os = getOutputStream(path)) { os.write(content); }
    catch (IOException e)
    {
      if (before != null) try (OutputStream os = getOutputStream(path)) { os.write(before); }
      catch (IOException again) { System.out.println("WARN: the old text could not be put back: " + again.getMessage()); }
      throw e;
    }
  }

  @Override
  public String realPath(String path) throws Exception
  {
    // Of something that is not there yet: where its folder is
    File file = new File(new File(rootPath), path == null ? "" : path.replace("/", File.separator));
    String real = file.getCanonicalPath(), root = new File(rootPath).getCanonicalPath();
    if (real.equals(root)) return "";
    return real.startsWith(root.endsWith(File.separator) ? root : root + File.separator) ? real.substring(root.endsWith(File.separator) ? root.length() : root.length() + 1).replace(File.separator, "/") : null;
  }

  @Override
  public String getVersion(String path) throws Exception
  {
    File file = resolve(path);
    if (!file.isFile()) return null;
    return Files.getLastModifiedTime(file.toPath()).to(java.util.concurrent.TimeUnit.NANOSECONDS) + "-" + file.length();
  }

  @Override
  public void delete(String path, boolean recursive) throws Exception
  {
    File file = resolveEntry(path);
    if (!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) throw new FileNotFoundException("Not found: " + path);
    if (recursive) deleteRecursive(file);
    else if (!file.delete()) throw new IOException("Failed to delete: " + path + (file.isDirectory() ? " (directory not empty?)" : ""));
  }

  private void deleteRecursive(File file) throws IOException
  {
    // A link goes, what it points to stays: that may be another project, or lie outside this storage
    if (isFolderItself(file))
    {
      File[] children = file.listFiles();
      if (children != null) for (File child : children) deleteRecursive(child);
    }
    if (!file.delete()) throw new IOException("Failed to delete: " + file.getPath());
  }

  // Windows has links ("junctions") that count as folders: those are "other" as well
  private static boolean isFolderItself(File file) throws IOException
  {
    java.nio.file.attribute.BasicFileAttributes own = Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    return own.isDirectory() && !own.isOther();
  }

  // The entry of that name, for what happens to a link and not to its target: the folder it lies in has to be in reach,
  // where it points to does not matter
  private File resolveEntry(String path)
  {
    int slash = path == null ? -1 : path.lastIndexOf('/');
    String name = path == null ? "" : path.substring(slash + 1);
    if (slash > 0 && !name.isEmpty() && !name.equals(".") && !name.equals(".."))
    {
      File entry = new File(resolve(path.substring(0, slash)), name);
      if (Files.isSymbolicLink(entry.toPath())) return entry;
    }
    return resolve(path);
  }

  @Override
  public void rename(String path, String newName) throws Exception
  {
    // A rename never changes directory (that's move) — reject anything that could escape the parent via a path separator or traversal
    if (newName == null || newName.contains("/") || newName.contains("\\") || newName.contains("..")) throw new SecurityException("Invalid new name: " + newName);
    File file = resolve(path);
    File newFile = new File(file.getParentFile(), newName);
    if (!file.renameTo(newFile)) throw new IOException("Failed to rename " + path + " to " + newName);
  }

  @Override
  public void move(String src, String dest) throws Exception 
  {
    Files.move(resolve(src).toPath(), resolve(dest).toPath(), StandardCopyOption.REPLACE_EXISTING);
  }

  @Override
  public void copy(String src, String dest) throws Exception 
  {
    Files.copy(resolve(src).toPath(), resolve(dest).toPath(), StandardCopyOption.REPLACE_EXISTING);
  }

  @Override
  public List<FileItem> search(String query, String rootPath) throws Exception 
  {
    // Simple implementation: walk the tree
    Path start = resolve(rootPath).toPath();
    List<FileItem> results = new ArrayList<>();
    Files.walk(start).forEach(path -> 
    {
      if (path.getFileName().toString().contains(query)) 
      {
        String relative = start.relativize(path).toString().replace(File.separator, "/");
        String fullSubPath = (rootPath.isEmpty() ? "" : rootPath + "/") + relative;
        try {results.add(toFileItem(path.toFile(), fullSubPath));} catch (Exception e) {}
      }
    });
    return results;
  }

  @Override
  public Map<String, Object> getAttributes(String path) throws Exception 
  {
    File file = resolve(path);
    Map<String, Object> attrs = new HashMap<>();
    attrs.put("lastModified", file.lastModified());
    attrs.put("canRead", file.canRead());
    attrs.put("canWrite", file.canWrite());
    attrs.put("isHidden", file.isHidden());
    attrs.put("rootPath", rootPath);
    return attrs;
  }

  @Override
  public void setAttribute(String path, String attr, Object value) throws Exception 
  {
    // Basic implementation for some attributes
    if ("lastModified".equals(attr)) resolve(path).setLastModified((Long)value);
  }

  @Override
  public String getIcon(FileItem item) 
  {
    if (item.getType() == FileItem.TYPEDIRECTORY || item.getType() == FileItem.TYPEVOLUMES) return "/images/folder.svg";
    String mime = item.getMimeType();
    if (mime == null) 
    {
      String name = item.getName().toLowerCase();
      if (name.endsWith(".mp4") || name.endsWith(".m4v") || name.endsWith(".mkv") || name.endsWith(".avi")) return "/images/video-x-generic.svg";
      if (ing.aether.tools.ai.MediaWorker.isAudioPath(name)) return "/images/audio-x-generic.svg";
      if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".gif") || name.endsWith(".svg")) return "/images/image-x-generic.svg";
      if (name.endsWith(".zip") || name.endsWith(".tar") || name.endsWith(".gz") || name.endsWith(".7z")) return "/images/package-x-generic.svg";
      return "/images/text-x-generic.svg";
    }
    if (mime.startsWith("video/")) return "/images/video-x-generic.svg";
    if (mime.startsWith("audio/")) return "/images/audio-x-generic.svg";
    if (mime.startsWith("image/")) return "/images/image-x-generic.svg";
    if (mime.startsWith("text/")) return "/images/text-x-generic.svg";
    if (mime.contains("zip") || mime.contains("archive") || mime.contains("compressed")) return "/images/package-x-generic.svg";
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
  public boolean supportsPermissions() {return true;}

  @Override
  public boolean isReadOnly() {return false;}

  // Java's watch service for the explorer: each watched folder is registered on first sight and dropped when it
  // is no longer watched; a folder whose key collected events since the last call has changed
  @Override
  @SuppressWarnings("unchecked")
  public Set<String> changedFolders(Set<String> folders, Map<String, Object> state) throws Exception
  {
    WatchService service = (WatchService) state.get("service");
    if (service == null)
    {
      service = FileSystems.getDefault().newWatchService();
      state.put("service", service);
      state.put("keys", new HashMap<String, WatchKey>());
    }
    Map<String, WatchKey> keys = (Map<String, WatchKey>) state.get("keys");
    for (Iterator<Map.Entry<String, WatchKey>> it = keys.entrySet().iterator(); it.hasNext();)
    {
      Map.Entry<String, WatchKey> e = it.next();
      if (folders.contains(e.getKey())) continue;
      e.getValue().cancel();
      it.remove();
    }
    for (String folder : folders)
    {
      if (keys.containsKey(folder)) continue;
      File dir = resolve(folder);
      if (dir.isDirectory()) keys.put(folder, dir.toPath().register(service, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE));
    }
    Set<String> changed = new HashSet<>();
    for (Iterator<Map.Entry<String, WatchKey>> it = keys.entrySet().iterator(); it.hasNext();)
    {
      Map.Entry<String, WatchKey> e = it.next();
      if (!e.getValue().pollEvents().isEmpty()) changed.add(e.getKey());
      if (e.getValue().reset()) continue;
      // The folder is gone. One that is made again under its name is another one, and is watched from the next call on
      changed.add(e.getKey());
      it.remove();
    }
    return changed;
  }

  protected File resolve(String path)
  {
    File root = new File(rootPath);
    if (path == null || path.isEmpty()) return root;
    File file = new File(root, path.replace("/", File.separator));
    // Containment check: a resolved path (including ".." and symlinked segments) must stay inside the provider root
    try
    {
      String canonical = file.getCanonicalPath();
      String canonicalRoot = root.getCanonicalPath();
      if (!canonical.equals(canonicalRoot) && !canonical.startsWith(canonicalRoot + File.separator)) throw new SecurityException("Path escapes provider root: " + path);
    }
    catch (IOException e)
    {
      throw new SecurityException("Cannot resolve path: " + path);
    }
    return file;
  }

  private FileItem toFileItem(File file, String subPath) 
  {
    short type = file.isDirectory() ? FileItem.TYPEDIRECTORY : FileItem.TYPEFILE;
    FileItem item = new FileItem(file.getName(), file.getAbsolutePath(), subPath, type);
    item.setSize(file.length());
    item.setProviderId(providerId);
    item.setAttribute("lastModified", file.lastModified());
    // Simple MIME type detection by extension
    String name = file.getName().toLowerCase();
    if (name.endsWith(".java")) item.setMimeType("text/x-java");
    else if (name.endsWith(".jsp")) item.setMimeType("text/html");
    else if (name.endsWith(".css")) item.setMimeType("text/css");
    else if (name.endsWith(".js")) item.setMimeType("application/javascript");
    else if (name.endsWith(".py")) item.setMimeType("text/x-python");
    else if (name.endsWith(".sh")) item.setMimeType("application/x-sh");
    else if (name.endsWith(".txt")) item.setMimeType("text/plain");
    else if (name.endsWith(".md")) item.setMimeType("text/markdown");
    else if (name.endsWith(".json")) item.setMimeType("application/json");
    return item;
  }
}
