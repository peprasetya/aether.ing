package ing.aether.data;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import ing.aether.tools.JSON;
import ing.aether.tools.google.Drive;

/**
 * FileProvider implementation for Google Drive.
 */
public class GoogleDriveProvider implements FileProvider 
{
  private static final String ROOT_MYDRIVE = "mydrive";
  private static final String ROOT_SHARED_DRIVES = "shared-drives";
  private static final String ROOT_SHARED_WITH_ME = "shared-with-me";
  private static final String ROOT_COMPUTERS = "computers";
  private static final String SHARED_WITH_ME = "sharedWithMe = true and trashed = false";
  
  private final String providerId;
  private final String providerKey;
  private final Drive drive;
  private final String displayName;
  private final JSON json = new JSON();
  private final Map<String, String> idCache = new ConcurrentHashMap<>();
  private final Map<String, String> pathCache = new ConcurrentHashMap<>();
  // file id -> the folder it was last listed in, as the explorer asked for it. Unlike pathCache it survives the
  // cache resets of Aether's own writes, so the change feed still knows where a deleted or moved file was shown
  private static final int MAX_LISTED = 50000;
  private final Map<String, String> listedIn = new ConcurrentHashMap<>();
  private final Map<String, Map<String, Object>> metadataCache = new ConcurrentHashMap<>();
  // Paths under which a folder has more than one file: Drive allows that. The first one is meant when such a file is read
  private final Set<String> ambiguous = ConcurrentHashMap.newKeySet();
  private volatile String myDriveRootId;
  private final Map<String, String> sharedDriveIds = new ConcurrentHashMap<>();

  public GoogleDriveProvider(String providerId, String providerKey, Drive drive, String displayName)
  {
    this.providerId = providerId;
    this.providerKey = providerKey;
    this.drive = drive;
    this.displayName = displayName;
    initializeRootIds();
  }

  private void forget()
  {
    idCache.clear();
    pathCache.clear();
    ambiguous.clear();
  }

  // All the files a question finds: Drive answers with a thousand at a time. Null when the first call failed (notThere,
  // getProblem); one that fails later is an error, never a shorter list
  private static final int MAX_PAGES = 100;

  private List<Map<String, Object>> listAll(String query) throws Exception
  {
    List<Map<String, Object>> all = new ArrayList<>();
    String page = null;
    for (int i = 0; i < MAX_PAGES; i++)
    {
      String answer = drive.list(query, page);
      if (answer == null && page == null) return null;
      Map<String, Object> res = parseJson(done(answer, "The folder could not be read"));
      addMaps(all, res.get("files"));
      page = (String) res.get("nextPageToken");
      if (page == null) return all;
    }
    System.out.println("WARN: a Drive folder has more than " + all.size() + " files; the rest is not shown");
    return all;
  }

  private List<Map<String, Object>> sharedDrives() throws Exception
  {
    List<Map<String, Object>> all = new ArrayList<>();
    String page = null;
    do
    {
      Map<String, Object> res = parseJson(drive.listDrives(page));
      addMaps(all, res.get("drives"));
      page = (String) res.get("nextPageToken");
    } while (page != null);
    return all;
  }

  @SuppressWarnings("unchecked")
  private static void addMaps(List<Map<String, Object>> all, Object list)
  {
    if (list instanceof Object[]) for (Object o : (Object[]) list) if (o instanceof Map) all.add((Map<String, Object>) o);
  }

  // What is deleted, renamed or moved must be the file that was meant
  private String only(String path) throws Exception
  {
    // Remembered may be a file that is gone, and another one has its name
    getVersion(path);
    String fileId = resolveFileId(path);
    if (fileId == null) throw new java.io.FileNotFoundException("File not found: " + path);
    if (ambiguous.contains(path)) throw new java.io.IOException("there is more than one \"" + path.substring(path.lastIndexOf('/') + 1) + "\" in that folder. Rename one of them in Google Drive first");
    return fileId;
  }

  private String getMyDriveRootId()
  {
    if (myDriveRootId != null) return myDriveRootId;
    synchronized (this)
    {
      if (myDriveRootId == null)
      {
        try
        {
          String rootJson = drive.getMetadata("root");
          Map<String, Object> rootRes = parseJson(rootJson);
          if (rootRes != null && rootRes.containsKey("id"))
          {
            myDriveRootId = (String) rootRes.get("id");
            idCache.put(ROOT_MYDRIVE, myDriveRootId);
            pathCache.put(myDriveRootId, ROOT_MYDRIVE);
          }
        }
        catch (Exception e)
        {
          System.err.println("WARN: GoogleDriveProvider failed to lazy-initialize myDriveRootId: " + e.getMessage());
        }
      }
    }
    return myDriveRootId;
  }

  @SuppressWarnings("unchecked")
  private void initializeRootIds()
  {
    try
    {
      String rootJson = drive.getMetadata("root");
      Map<String, Object> rootRes = parseJson(rootJson);
      if (rootRes != null && rootRes.containsKey("id"))
      {
        myDriveRootId = (String) rootRes.get("id");
        idCache.put(ROOT_MYDRIVE, myDriveRootId);
        pathCache.put(myDriveRootId, ROOT_MYDRIVE);
      }

      for (Map<String, Object> driveMap : sharedDrives())
      {
        String id = (String) driveMap.get("id");
        String name = (String) driveMap.get("name");
        sharedDriveIds.put(id, id);
        pathCache.put(id, ROOT_SHARED_DRIVES + "/" + id);
        idCache.put(ROOT_SHARED_DRIVES + "/" + id, id);
      }
    } 
    catch (Exception e)
    {
      System.err.println("WARN: GoogleDriveProvider failed to initialize root IDs: " + e.getMessage());
    }
  }

  @Override
  public String getProviderId() {return providerId;}

  // Exposed for UserSettings, which stores aether.ing.setting.json in this account's Drive
  public Drive getDrive() {return drive;}

  @Override
  public String getScheme() {return "gdrive";}

  @Override
  public String getRootDisplayName() {return displayName;}

  @Override
  @SuppressWarnings("unchecked")
  public FileItem getFileItem(String path) throws Exception 
  {
    if (path.isEmpty() || isVirtualRoot(path)) return new FileItem(path.isEmpty() ? displayName : path, "", path, FileItem.TYPEDIRECTORY);
    
    String fileId = resolveFileId(path);
    if (fileId == null) return null;
    Map<String, Object> meta;
    Map<String, Object> cached = metadataCache.get(fileId);
    if (cached != null)
    {
      meta = (Map<String, Object>) new java.util.HashMap<>(metadataCache.get(fileId));
    }
    else
    {
      String metaJson = drive.getMetadata(fileId);
      meta = parseJson(metaJson);
      metadataCache.put(fileId, meta);
    }
    return toFileItem(meta, path);
  }

  @Override
  @SuppressWarnings("unchecked")
  public List<FileItem> listFiles(String path) throws Exception 
  {
    if (path.isEmpty()) 
    {
      List<FileItem> roots = new ArrayList<>();
      roots.add(new FileItem("My Drive", ROOT_MYDRIVE, ROOT_MYDRIVE, FileItem.TYPEDIRECTORY));
      if (!sharedDriveIds.isEmpty()) roots.add(new FileItem("Shared Drives", ROOT_SHARED_DRIVES, ROOT_SHARED_DRIVES, FileItem.TYPEDIRECTORY));
      roots.add(new FileItem("Shared with Me", ROOT_SHARED_WITH_ME, ROOT_SHARED_WITH_ME, FileItem.TYPEDIRECTORY));
      
      String computersJson = drive.list("mimeType = 'application/vnd.google-apps.folder' and 'root' in parents and trashed = false", null);
      Map<String, Object> compRes = parseJson(computersJson);
      Object[] compFiles = (Object[]) compRes.get("files");
      if (compFiles != null && compFiles.length > 0) roots.add(new FileItem("Computers", ROOT_COMPUTERS, ROOT_COMPUTERS, FileItem.TYPEDIRECTORY));
      return roots;
    }

    if (path.equals(ROOT_SHARED_DRIVES)) 
    {
      List<FileItem> items = new ArrayList<>();
      for (Map<String, Object> driveMap : sharedDrives())
      {
        String id = (String) driveMap.get("id");
        String name = (String) driveMap.get("name");
        sharedDriveIds.put(id, id);
        items.add(new FileItem(name, id, ROOT_SHARED_DRIVES + "/" + id, FileItem.TYPEDIRECTORY));
      }
      return items;
    }

    String query;
    String folderId = resolveFileId(path);
    if (folderId == null && !path.equals(ROOT_MYDRIVE) && !path.equals(ROOT_SHARED_WITH_ME) && !path.equals(ROOT_COMPUTERS)) throw new java.io.FileNotFoundException("Folder not found: " + path);
    if (path.equals(ROOT_MYDRIVE)) query = "'root' in parents and trashed = false";
    else if (path.equals(ROOT_SHARED_WITH_ME)) query = SHARED_WITH_ME;
    else if (path.equals(ROOT_COMPUTERS)) query = "mimeType = 'application/vnd.google-apps.folder' and 'root' in parents and trashed = false";
    else query = "'" + folderId + "' in parents and trashed = false";

    List<Map<String, Object>> files = listAll(query);
    if (files == null) done(null, "The folder could not be read");
    List<FileItem> items = new ArrayList<>();
    if (listedIn.size() > MAX_LISTED) listedIn.clear();
    Set<String> names = new HashSet<>();
    for (Map<String, Object> fileMap : files)
    {
      String name = (String) fileMap.get("name");
      String id = (String) fileMap.get("id");
      String fullPath = path + "/" + name;
      if (names.add(name))
      {
        idCache.put(fullPath, id);
        ambiguous.remove(fullPath);
      }
      else ambiguous.add(fullPath);
      pathCache.put(id, fullPath);
      listedIn.put(id, path);
      metadataCache.put(id, fileMap);
      items.add(toFileItem(fileMap, fullPath));
    }
    return items;
  }

  @Override
  public boolean exists(String path) throws Exception 
  {
    if (path.isEmpty() || isVirtualRoot(path)) return true;
    String id = resolveFileId(path);
    if (id == null) return false;
    String meta = drive.getMetadata(id);
    if (meta == null && notThere()) return false;
    // A call that failed is an error, not a "no": that had an empty file written over one that was there.
    // A file in the trash still answers to its id
    return !Boolean.TRUE.equals(parseJson(done(meta, "The file could not be looked up")).get("trashed"));
  }

  // Whether the call of this thread that just gave no answer means that there is no such file; if not, it failed
  private boolean notThere()
  {
    String why = drive.getProblem();
    return why != null && why.startsWith("Google Drive answered 404");
  }

  @Override
  @SuppressWarnings("unchecked")
  public boolean isDirectory(String path) throws Exception 
  {
    if (path.isEmpty() || isVirtualRoot(path)) return true;
    String fileId = resolveFileId(path);
    if (fileId == null) return false;
    String metaJson = drive.getMetadata(fileId);
    if (metaJson == null && notThere()) return false;
    Map<String, Object> meta = parseJson(done(metaJson, "The file could not be looked up"));
    String mimeType = (String)meta.get("mimeType");
    boolean isDir = "application/vnd.google-apps.folder".equals(mimeType);
    return isDir;
  }

  // A Drive call answers null when it failed: said out loud, or a file that was never stored would count as saved
  private String done(String answer, String what) throws java.io.IOException
  {
    if (answer != null) return answer;
    String why = drive.getProblem();
    throw new java.io.IOException(what + (why == null ? "" : ". " + why));
  }

  // Asked fresh each time, never from metadataCache: the point is to notice what others did
  @Override
  public String getVersion(String path) throws Exception
  {
    if (path.isEmpty() || isVirtualRoot(path)) return null;
    String tried = null;
    while (true)
    {
      String fileId = resolveFileId(path);
      if (fileId == null || fileId.equals(tried)) return null;
      String answer = drive.getMetadata(fileId);
      boolean missing = answer == null && notThere();
      if (!missing) done(answer, "The file could not be looked up");
      Map<String, Object> meta = missing ? null : parseJson(answer);
      if (meta != null && !Boolean.TRUE.equals(meta.get("trashed")))
      {
        metadataCache.put(fileId, meta);
        if ("application/vnd.google-apps.folder".equals(meta.get("mimeType"))) return null;
        for (String field : new String[] { "md5Checksum", "headRevisionId", "modifiedTime" }) if (meta.get(field) != null) return String.valueOf(meta.get(field));
        return "0";
      }
      // The remembered id is that of a file deleted meanwhile: another one may have taken its place
      tried = fileId;
      forget();
    }
  }

  // Drive names a file's content by its MD5, which saves asking for it
  @Override
  public String versionAfterWrite(String path, byte[] content) throws Exception
  {
    StringBuilder hex = new StringBuilder();
    for (byte b : java.security.MessageDigest.getInstance("MD5").digest(content)) hex.append(String.format("%02x", b));
    return hex.toString();
  }

  @Override
  public void createFile(String path) throws Exception
  {
    int lastSlash = path.lastIndexOf('/');
    String name = path.substring(lastSlash + 1);
    String parentPath = lastSlash <= 0 ? "" : path.substring(0, lastSlash);
    String parentId = assertIsFolder(parentPath);
    // Without a folder Drive would put it into the topmost one
    if (parentId == null) throw new java.io.FileNotFoundException("The folder could not be read: " + parentPath);
    done(drive.createFile(name, "text/plain", parentId), "The file could not be created");
    forget();
  }

  @Override
  public void mkdir(String path) throws Exception
  {
    int lastSlash = path.lastIndexOf('/');
    String name = path.substring(lastSlash + 1);
    String parentPath = lastSlash <= 0 ? "" : path.substring(0, lastSlash);
    String parentId = assertIsFolder(parentPath);
    if (parentId == null) throw new java.io.FileNotFoundException("The folder could not be read: " + parentPath);
    done(drive.mkdir(name, parentId), "The folder could not be created");
    forget();
  }

  // New images, videos and sounds get their real type: labelled text/plain, Drive shows a PNG as a broken text file
  private static String mimeForNewFile(String name)
  {
    String mime = ing.aether.tools.ai.MediaWorker.isMediaPath(name) ? ing.aether.tools.ai.MediaWorker.mimeFor(name) : ing.aether.tools.ai.ImageWorker.mimeFor(name);
    return mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/") ? mime : "text/plain";
  }

  @Override
  public InputStream getInputStream(String path) throws Exception
  {
    String fileId = resolveFileId(path);
    if (fileId == null) throw new java.io.FileNotFoundException("File not found: " + path);
    return drive.download(fileId);
  }

  @Override
  public InputStream getInputStream(String path, long offset, long length) throws Exception
  {
    String fileId = resolveFileId(path);
    if (fileId == null) throw new java.io.FileNotFoundException("File not found: " + path);
    return drive.download(fileId, offset, length);
  }

  @Override
  @SuppressWarnings("unchecked")
  public OutputStream getOutputStream(String path) throws Exception 
  {
    return new java.io.ByteArrayOutputStream() 
    {
      @Override
      public void close() throws java.io.IOException 
      {
        super.close();
        try
        {
          // Also finds out when the remembered file lies in the trash meanwhile: what goes there is lost
          getVersion(path);
          String resolved = resolveFileId(path);
          String mimeType = "text/plain";

          if (resolved == null) 
          {
            int lastSlash = path.lastIndexOf('/');
            String name = path.substring(lastSlash + 1);
            String parentPath = lastSlash <= 0 ? "" : path.substring(0, lastSlash);
            String parentId = assertIsFolder(parentPath);
            // Without a folder Drive would put it into the topmost one
            if (parentId == null) throw new java.io.FileNotFoundException("The folder could not be read: " + parentPath);
            done(drive.createFileWithContent(name, mimeForNewFile(name), parentId, this.toByteArray()), "The file could not be stored");
            forget();
          } 
          else 
          {
            Map<String, Object> meta = metadataCache.get(resolved);
            if (meta == null) meta = parseJson(done(drive.getMetadata(resolved), "The file could not be looked up"));
            if (Boolean.TRUE.equals(meta.get("trashed"))) throw new java.io.FileNotFoundException("The file is in Drive's trash");
            if (meta.get("mimeType") != null) mimeType = (String) meta.get("mimeType");
            done(drive.upload(resolved, this.toByteArray(), mimeType), "The file could not be stored");
            // Its size and time are others now
            metadataCache.remove(resolved);
          }
        } 
        catch (java.io.IOException e)
        {
          throw e;
        }
        catch (Exception e) 
        {
          throw new java.io.IOException(e.getMessage(), e);
        }
      }
    };
  }

  @Override
  public void delete(String path, boolean recursive) throws Exception
  {
    String fileId = only(path);
    // Drive takes a folder with all that is in it
    if (!recursive && isDirectory(path) && !listFiles(path).isEmpty()) throw new java.io.IOException("The folder is not empty: " + path);
    done(drive.trash(fileId), "The file could not be moved to Drive's trash");
    forget();
    metadataCache.clear();
  }

  @Override
  public void rename(String path, String newName) throws Exception
  {
    String fileId = only(path);
    done(drive.rename(fileId, newName), "The file could not be renamed");
    forget();
    metadataCache.clear();
  }

  @Override
  public void move(String src, String dest) throws Exception
  {
    String fileId = only(src);
    // A destination with no '/' means the Drive root — resolveFileId("") is the root, not a not-found case
    String oldParentPath = src.lastIndexOf('/') == -1 ? "" : src.substring(0, src.lastIndexOf('/'));
    String newParentPath = dest.lastIndexOf('/') == -1 ? "" : dest.substring(0, dest.lastIndexOf('/'));
    String oldParentId = resolveFileId(oldParentPath);
    String newParentId = resolveFileId(newParentPath);
    if (oldParentId == null) throw new java.io.FileNotFoundException("Source folder not found: " + oldParentPath);
    if (newParentId == null) throw new java.io.FileNotFoundException("Destination folder not found: " + newParentPath);
    if (!oldParentId.equals(newParentId)) done(drive.move(fileId, oldParentId, newParentId), "The file could not be moved");
    String newName = dest.substring(dest.lastIndexOf('/') + 1);
    if (!newName.equals(src.substring(src.lastIndexOf('/') + 1))) done(drive.rename(fileId, newName), "The file could not be renamed");
    forget();
    metadataCache.clear();
  }

  @Override
  public void copy(String src, String dest) throws Exception
  {
    String fileId = resolveFileId(src);
    if (fileId == null) throw new java.io.FileNotFoundException("File not found: " + src);
    String newName = dest.substring(dest.lastIndexOf('/') + 1);
    // A destination with no '/' means the Drive root — resolveFileId("") is the root, not a not-found case
    String parentPath = dest.lastIndexOf('/') == -1 ? "" : dest.substring(0, dest.lastIndexOf('/'));
    String parentId = resolveFileId(parentPath);
    if (parentId == null) throw new java.io.FileNotFoundException("Destination folder not found: " + parentPath);
    done(drive.copy(fileId, newName, parentId), "The file could not be copied");
    forget();
    metadataCache.clear();
  }

  @Override
  public List<FileItem> search(String query, String rootPath) throws Exception
  {
    return search("name contains", query, rootPath, MAX_FOUND);
  }

  // Files whose text holds the words, by Google's index (a file saved a moment ago may be missing in it)
  public List<FileItem> searchText(String query, String rootPath) throws Exception
  {
    List<FileItem> files = search("fullText contains", "\"" + query.replace("\"", " ") + "\"", rootPath, MAX_READ);
    // Google's own documents have no text file behind them
    files.removeIf(f -> f.getType() == FileItem.TYPEDIRECTORY || String.valueOf(f.getMimeType()).startsWith("application/vnd.google-apps") || f.getSize() > TextFile.MAX_BYTES);
    return files;
  }

  private static final int MAX_FOUND = 200;
  private static final int MAX_READ = 60;
  private static final int MAX_DEPTH = 30;

  // Drive searches all of itself: what does not lie below the folder is dropped, by going up from each file. Folders
  // are asked for once per search. The path is the one the explorer uses, "<id of the folder>/<name>"
  @SuppressWarnings("unchecked")
  private List<FileItem> search(String how, String query, String rootPath, int limit) throws Exception
  {
    String rootId = rootPath == null || rootPath.isEmpty() || isVirtualRoot(rootPath) ? null : resolveFileId(rootPath);
    if (rootId == null && rootPath != null && !rootPath.isEmpty() && !isVirtualRoot(rootPath)) throw new java.io.FileNotFoundException("Folder not found: " + rootPath);
    String q = how + " '" + query.replace("\\", "\\\\").replace("'", "\\'") + "' and trashed = false";
    Object[] files = (Object[]) parseJson(drive.list(q, null)).get("files");
    List<FileItem> items = new ArrayList<>();
    Map<String, String> folders = new HashMap<>();
    if (files != null) for (Object f : files)
    {
      if (items.size() >= limit) break;
      Map<String, Object> fileMap = (Map<String, Object>) f;
      Object[] parents = (Object[]) fileMap.get("parents");
      String parent = parents == null || parents.length == 0 ? null : String.valueOf(parents[0]);
      String folder = parent == null ? (rootId == null ? "" : null) : folderBelow(parent, rootId, folders, 0);
      if (folder == null) continue;
      String id = (String) fileMap.get("id");
      boolean top = parent != null && parent.equals(getMyDriveRootId());
      FileItem item = toFileItem(fileMap, parent == null ? ROOT_SHARED_WITH_ME + "/" + fileMap.get("name") : (top ? ROOT_MYDRIVE : parent) + "/" + fileMap.get("name"));
      metadataCache.put(id, fileMap);
      item.setAttribute("folder", folder);
      items.add(item);
    }
    return items;
  }

  // Where a folder lies below the root, by names ("" is the root itself); null when it does not. No root: all of Drive
  private String folderBelow(String id, String rootId, Map<String, String> known, int depth) throws Exception
  {
    if (id.equals(rootId)) return "";
    if (known.containsKey(id)) return known.get(id);
    String answer = null;
    if (id.equals(getMyDriveRootId())) answer = rootId == null || "root".equals(rootId) ? "" : null;
    else if (depth < MAX_DEPTH)
    {
      String json = drive.getMetadata(id);
      Map<String, Object> meta = json == null ? null : parseJson(json);
      Object[] parents = meta == null ? null : (Object[]) meta.get("parents");
      String above = parents == null || parents.length == 0 ? (rootId == null ? "" : null) : folderBelow(String.valueOf(parents[0]), rootId, known, depth + 1);
      if (above != null && meta != null) answer = (above.isEmpty() ? "" : above + "/") + meta.get("name");
    }
    known.put(id, answer);
    return answer;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Map<String, Object> getAttributes(String path) throws Exception 
  {
    if (path.isEmpty() || isVirtualRoot(path)) return Collections.emptyMap();
    String fileId = resolveFileId(path);
    if (fileId == null) throw new java.io.FileNotFoundException("File not found: " + path);
    String metaJson = drive.getMetadata(fileId);
    return parseJson(metaJson);
  }

  @Override
  public void setAttribute(String path, String attr, Object value) throws Exception {}

  @Override
  public String getIcon(FileItem item) 
  {
    String icon = (String) item.getAttributes().get("iconLink");
    if (icon != null) return icon;
    if (item.getType() == FileItem.TYPEDIRECTORY || item.getType() == FileItem.TYPEVOLUMES) 
    {
      String path = item.getPath();
      if (item.getType() == FileItem.TYPEVOLUMES) return "/images/folder-remote.svg";
      if (path == null || path.isEmpty() || path.equals("/")) return "/images/folder-remote.svg";
      if (path.equals(ROOT_MYDRIVE) || path.contains("My Drive")) return "/images/user-home.svg";
      if (path.equals(ROOT_SHARED_DRIVES) || path.contains("Shared Drives")) return "/images/folder-remote.svg";
      if (path.equals(ROOT_SHARED_WITH_ME) || path.contains("Shared with Me")) return "/images/folder-remote.svg";
      if (path.equals(ROOT_COMPUTERS) || path.contains("Computers")) return "/images/applications-system.svg";
      return "/images/folder.svg";
    }
    return "/images/text-x-generic.svg";
  }

  @Override
  public String getThumbnail(FileItem item) {return (String) item.getAttributes().get("thumbnailLink");}

  @Override
  @SuppressWarnings("unchecked")
  public List<String> getParentIds(String path) throws Exception 
  {
    if (path == null || path.isEmpty()) return Collections.emptyList();
    
    List<String> parents = new ArrayList<>();
    String currentId = resolveFileId(path);
    if (currentId == null) return Collections.emptyList();
    
    String rootId = getMyDriveRootId();
    int safety = 0;
    while (currentId != null &&
           !currentId.equals("root") &&
           !isVirtualRoot(currentId) &&
           (rootId == null || !currentId.equals(rootId)) &&
           !sharedDriveIds.containsKey(currentId) &&
           safety < 10)
    {
      safety++;
      try 
      {
        String metaJson = drive.getMetadata(currentId);
        if (metaJson == null) break;
        Map<String, Object> meta = parseJson(metaJson);
        Object[] parentArr = (Object[]) meta.get("parents");

        if (parentArr != null && parentArr.length > 0)
        {
          currentId = (String) parentArr[0];
          if (currentId.equals("root") || (rootId != null && currentId.equals(rootId))) parents.add(0, ROOT_MYDRIVE);
          else parents.add(0, currentId);
        } 
        else 
        {
          currentId = null;
        }
      } 
      catch (Exception e) 
      {
        System.out.println("WARN: GoogleDriveProvider.getParentIds failed: " + e.getMessage());
        currentId = null;
      }
    }

    if (rootId != null && currentId != null && currentId.equals(rootId))
    {
      if (!parents.contains(ROOT_MYDRIVE)) parents.add(0, ROOT_MYDRIVE);
    }

    if (path.startsWith(ROOT_MYDRIVE) && !parents.contains(ROOT_MYDRIVE)) parents.add(0, ROOT_MYDRIVE);
    else if (path.startsWith(ROOT_SHARED_DRIVES) && !parents.contains(ROOT_SHARED_DRIVES)) parents.add(0, ROOT_SHARED_DRIVES);
    else if (path.startsWith(ROOT_SHARED_WITH_ME) && !parents.contains(ROOT_SHARED_WITH_ME)) parents.add(0, ROOT_SHARED_WITH_ME);
    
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

  @Override
  public boolean isPinnable(String path)
  {
    if (isVirtualRoot(path)) return false;
    return true;
  }

  @SuppressWarnings("unchecked")
  @Override
  public String getRelativePath(String pathOrId) throws Exception
  {
    if (pathOrId == null || pathOrId.isEmpty() || pathOrId.equals("root")) return "";
    if (isVirtualRoot(pathOrId)) return pathOrId;
    if (pathCache.containsKey(pathOrId)) return pathCache.get(pathOrId);

    if (pathOrId.contains("/")) 
    {
      int lastSlash = pathOrId.lastIndexOf('/');
      String parent = pathOrId.substring(0, lastSlash);
      String name = pathOrId.substring(lastSlash + 1);
      String parentPath = getRelativePath(parent);
      String fullPath = parentPath.isEmpty() ? name : parentPath + "/" + name;
      pathCache.put(pathOrId, fullPath);
      return fullPath;
    }

    String fileId = pathOrId;
    if (fileId.length() <= 20 || fileId.contains(" ")) return fileId;
    
    String metaJson = drive.getMetadata(fileId);
    if (metaJson == null) return null;
    Map<String, Object> meta = parseJson(metaJson);
    String name = (String) meta.get("name");
    Object[] parents = (Object[]) meta.get("parents");
    
    String fullPath;
    if (parents == null || parents.length == 0 || parents[0].equals("root")) 
    {
      fullPath = ROOT_MYDRIVE + "/" + name;
    } 
    else 
    {
      String parentId = (String) parents[0];
      String parentPath = getRelativePath(parentId);
      fullPath = parentPath + "/" + name;
    }
    
    pathCache.put(fileId, fullPath);
    idCache.put(fullPath, fileId);
    return fullPath;
  }

  // Drive's change feed for the explorer: which watched folders gained, lost or renamed a child since the last
  // call. A change names the file's current parents; the path the file was last listed under covers deletions and
  // moves out of a folder. The first call only records the feed position
  @Override
  @SuppressWarnings("unchecked")
  public Set<String> changedFolders(Set<String> folders, Map<String, Object> state) throws Exception
  {
    Set<String> changed = new HashSet<>();
    String pageToken = (String) state.get("pageToken");
    if (pageToken == null)
    {
      Map<String, Object> start = parseJson(drive.changesStartToken());
      if (start.get("startPageToken") != null) state.put("pageToken", start.get("startPageToken"));
      return changed;
    }
    Set<String> parentIds = new HashSet<>();
    Set<String> parentPaths = new HashSet<>();
    while (pageToken != null)
    {
      Map<String, Object> res = parseJson(drive.changes(pageToken));
      Object[] list = (Object[]) res.get("changes");
      if (list != null) for (Object o : list)
      {
        Map<String, Object> c = (Map<String, Object>) o;
        String known = c.get("fileId") == null ? null : pathCache.get(String.valueOf(c.get("fileId")));
        if (known != null && known.lastIndexOf('/') > 0) parentPaths.add(known.substring(0, known.lastIndexOf('/')));
        String listed = c.get("fileId") == null ? null : listedIn.get(String.valueOf(c.get("fileId")));
        if (listed != null) parentPaths.add(listed);
        // What was remembered of it is old
        if (c.get("fileId") != null) metadataCache.remove(String.valueOf(c.get("fileId")));
        Map<String, Object> file = (Map<String, Object>) c.get("file");
        Object[] parents = file == null ? null : (Object[]) file.get("parents");
        if (parents != null) for (Object p : parents) parentIds.add(String.valueOf(p));
      }
      if (res.get("newStartPageToken") != null)
      {
        state.put("pageToken", res.get("newStartPageToken"));
        pageToken = null;
      }
      else pageToken = (String) res.get("nextPageToken");
    }
    if (parentIds.isEmpty() && parentPaths.isEmpty()) return changed;
    for (String folder : folders)
    {
      if (parentPaths.contains(folder))
      {
        changed.add(folder);
        continue;
      }
      String id = null;
      if (ROOT_MYDRIVE.equals(folder)) id = getMyDriveRootId();
      // The explorer opens folders by their Drive id, so a bare segment is usually the id itself
      else if (!folder.isEmpty() && !isVirtualRoot(folder) && folder.indexOf('/') < 0 && !idCache.containsKey(folder)) id = folder;
      else if (!folder.isEmpty() && !isVirtualRoot(folder))
      {
        id = idCache.get(folder);
        if (id == null) try { id = resolveFileId(folder); } catch (Exception e) {}
      }
      if (id != null && parentIds.contains(id)) changed.add(folder);
    }
    return changed;
  }

  private boolean isVirtualRoot(String id)
  {
    return ROOT_MYDRIVE.equals(id) || ROOT_SHARED_DRIVES.equals(id) || ROOT_SHARED_WITH_ME.equals(id) || ROOT_COMPUTERS.equals(id) || "root".equals(id);
  }

  @SuppressWarnings("unchecked")
  private String assertIsFolder(String path) throws Exception
  {
    if (ROOT_SHARED_WITH_ME.equals(path) || ROOT_SHARED_DRIVES.equals(path)) throw new java.io.IOException("Nothing can be stored in this list itself. Choose a folder in it");
    if (path.isEmpty() || isVirtualRoot(path)) return "root";

    String id = resolveFileId(path);
    if (id == null) return null;
    if (id.equals("root")) return id;

    try
    {
      String metaJson = drive.getMetadata(id);
      Map<String, Object> meta = parseJson(metaJson);
      String mimeType = (String) meta.get("mimeType");
      if (!"application/vnd.google-apps.folder".equals(mimeType))
      {
        forget();
        return null;
      }
    }
    catch (Exception e)
    {
      System.out.println("WARN: GoogleDriveProvider could not verify [" + path + "] as folder: " + e.getMessage());
      forget();
      return null;
    }

    return id;
  }

  public String resolveFileId(String path) throws Exception
  {
    if (path == null || path.isEmpty() || path.equals("/")) return "root";
    if (path.equals(ROOT_MYDRIVE)) return "root";

    String cleanPath = path;
    String stripped;
    do
    {
      stripped = cleanPath;
      if (cleanPath.startsWith(displayName + "/")) cleanPath = cleanPath.substring(displayName.length() + 1);
      else if (cleanPath.startsWith(displayName.replace(" ", "") + "/")) cleanPath = cleanPath.substring(displayName.replace(" ", "").length() + 1);
      else if (cleanPath.equals(displayName) || cleanPath.equals(displayName.replace(" ", ""))) return "root";
      
      if (cleanPath.contains("/" + displayName + "/")) cleanPath = cleanPath.replace("/" + displayName + "/", "/");
      if (cleanPath.endsWith("/" + displayName)) cleanPath = cleanPath.substring(0, cleanPath.length() - displayName.length() - 1);
    } while (!stripped.equals(cleanPath));

    if (idCache.containsKey(cleanPath))
    {
      String cachedId = idCache.get(cleanPath);
      return cachedId;
    }

    int lastSlash = cleanPath.lastIndexOf('/');
    String parentPath = lastSlash == -1 ? "" : cleanPath.substring(0, lastSlash);
    String segment = lastSlash == -1 ? cleanPath : cleanPath.substring(lastSlash + 1);

    // Only a first segment can be an id or a virtual root (shared drives list theirs one level down). Below a folder
    // the same text is a name: a sub folder called "character-illustrations", "files" or "root" must be found by it
    boolean idLike = segment.length() > 20 && segment.matches("^[a-zA-Z0-9_-]+$");
    if (idLike && parentPath.isEmpty()) return segment;
    // The ids of shared drives, and that of the own one, are shorter
    if (ROOT_SHARED_DRIVES.equals(parentPath) || parentPath.isEmpty() && (sharedDriveIds.containsKey(segment) || segment.equals(myDriveRootId))) return segment;
    if (parentPath.isEmpty() && isVirtualRoot(segment)) return "root";
    if (parentPath.isEmpty() && ("read".equals(segment) || "files".equals(segment))) return null;

    String parentId = resolveFileId(parentPath);
    if (parentId == null) return idLike ? segment : null;

    // What others share lies in no folder of one's own: looked up there, the own file of that name would be found
    String listQuery = ROOT_SHARED_WITH_ME.equals(parentPath) ? SHARED_WITH_ME
        : parentId.equals("root")
        ? "'root' in parents and trashed = false"
        : "'" + parentId + "' in parents and trashed = false";

    List<Map<String, Object>> files = listAll(listQuery);
    // Nothing lies in a folder that is gone
    if (files == null && notThere()) return idLike ? segment : null;
    if (files == null) done(null, "The folder could not be read");

    Set<String> names = new HashSet<>();
    for (Map<String, Object> f : files)
    {
      String fileId = (String) f.get("id");
      String fileName = (String) f.get("name");
      String mimeType = (String) f.get("mimeType");
      
      String currentPrefix = parentPath;
      if (currentPrefix.isEmpty())
      {
        if (parentId.equals("root") || parentId.equals(myDriveRootId)) currentPrefix = ROOT_MYDRIVE;
        else if (sharedDriveIds.containsKey(parentId)) currentPrefix = ROOT_SHARED_DRIVES + "/" + parentId;
      }
      String fullPath = currentPrefix.isEmpty() ? fileName : currentPrefix + "/" + fileName;
      
      if (!names.add(fileName))
      {
        ambiguous.add(fullPath);
        continue;
      }
      ambiguous.remove(fullPath);
      if ("application/vnd.google-apps.folder".equals(mimeType) || !idCache.containsKey(fullPath))
      {
        idCache.put(fullPath, fileId);
        pathCache.put(fileId, fullPath);
        metadataCache.put(fileId, f);
      }
    }
 
    if (idCache.containsKey(cleanPath))
    {
      String selectedId = idCache.get(cleanPath);
      return selectedId;
    }

    // Not a name in that folder: an id written below a folder
    return idLike ? segment : null;
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> parseJson(String jsonStr) throws Exception 
  {
    if (jsonStr == null || jsonStr.isEmpty()) throw new Exception("Google Drive API response was empty");
    return (Map<String, Object>) json.parse(new JSON.ReaderSource(new StringReader(jsonStr)));
  }

  private FileItem toFileItem(Map<String, Object> meta, String subPath) 
  {
    String name = (String) meta.get("name");
    String id = (String) meta.get("id");
    String mimeType = (String) meta.get("mimeType");
    short type = "application/vnd.google-apps.folder".equals(mimeType) ? FileItem.TYPEDIRECTORY : FileItem.TYPEFILE;
    long size = 0;
    if (meta.containsKey("size")) 
    {
      Object sizeObj = meta.get("size");
      if (sizeObj instanceof Number) size = ((Number) sizeObj).longValue();
      else if (sizeObj instanceof String) size = Long.parseLong((String) sizeObj);
    }
    FileItem item = new FileItem(name, id, subPath, type, size, mimeType, providerKey, (String) meta.get("iconLink"), (String) meta.get("thumbnailLink"));
    item.setId(id);
    item.getAttributes().putAll(meta);
    return item;
  }
}