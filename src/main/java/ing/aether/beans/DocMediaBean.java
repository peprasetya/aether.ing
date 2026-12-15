package ing.aether.beans;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import ing.aether.tools.JSON;

import ing.aether.CommandRegister;
import ing.aether.data.FileItem;
import ing.aether.data.FileProvider;
import ing.aether.tools.FileUploadParser;
import ing.aether.tools.ai.AITools;
import ing.aether.tools.ai.ImageWorker;
import ing.aether.tools.ai.MediaWorker;

// What a Markdown document can embed, behind the Add media dialog (dynamic/docmedia.jsp): the images, videos and
// sounds already in its folder and sub folders, and new ones uploaded from the device into them. The URL names the
// document, so PathMap enforces ownership as for "read". Everything is addressed by name relative to the document's
// folder: every provider resolves that (Google Drive walks the names below the folder's id) and so does any other
// Markdown tool
@CommandRegister(value=DocMediaBean.COMMAND, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class DocMediaBean extends BeanObject
{
  public static final String COMMAND = "docmedia";
  // Each folder costs a provider round trip, and a document can sit at the top of a whole disk
  private static final int MAX_DEPTH = 4;
  private static final int MAX_FOLDERS = 40;
  private static final int MAX_FILES = 300;

  private String action = "list";
  private String folder = null;
  private final List<Map<String, Object>> items = new ArrayList<>();
  private final List<Map<String, String>> saved = new ArrayList<>();
  // For the dialog. Not BeanObject's message: that becomes a toast, which cannot be read behind the dialog's backdrop
  private String problem = null;
  private boolean truncated = false;

  public void setAction(String action) { this.action = action; }
  public void setFolder(String folder) { this.folder = folder; }

  public boolean isUpload() { return "upload".equals(action); }
  public List<Map<String, Object>> getItems() { return items; }
  public String getProblem() { return problem; }
  public boolean isTruncated() { return truncated; }

  public String getDocName()
  {
    String doc = path.getSuffix();
    return doc == null ? "" : ImageWorker.nameOf(doc);
  }

  // What the upload did, as JavaScript values for onDocMediaSaved (see docmedia.jsp)
  public String getSavedJson() { return script(new JSON().toJSON(saved)); }
  public String getProblemJson() { return script(new JSON().toJSON(problem)); }

  private static String script(String value)
  {
    return value.replace("</", "<\\/");
  }

  @Override
  protected void processData()
  {
    FileProvider provider = path.getProvider();
    String doc = path.getSuffix();
    if (provider == null || doc == null || doc.isEmpty())
    {
      problem = "No storage found for this document.";
      return;
    }
    String dir = ImageWorker.dirOf(doc);
    if (isUpload()) upload(provider, dir);
    else list(provider, dir);
  }

  // Breadth first, so the document's own folder comes before anything deep. Newest first where the storage says when
  private void list(FileProvider provider, String dir)
  {
    Deque<String> folders = new ArrayDeque<>();
    folders.add("");
    int visited = 0;
    Map<String, Long> modified = new HashMap<>();
    while (!folders.isEmpty() && visited < MAX_FOLDERS)
    {
      String rel = folders.poll();
      visited++;
      List<FileItem> children;
      try
      {
        children = provider.listFiles(join(dir, rel));
      }
      catch (Exception e)
      {
        if (rel.isEmpty()) problem = "The document's folder could not be read: " + e.getMessage();
        continue;
      }
      if (children == null) continue;
      for (FileItem child : children)
      {
        String name = child.getName();
        // Drive allows a slash in a name, which no relative path can express
        if (name == null || name.startsWith(".") || name.contains("/")) continue;
        String childRel = join(rel, name);
        if (child.getType() == FileItem.TYPEDIRECTORY)
        {
          int depth = childRel.split("/").length;
          if (depth <= MAX_DEPTH && !AITools.SKIP_DIRS.contains(name) && !name.endsWith(".layers")) folders.add(childRel);
          continue;
        }
        String kind = kindOf(name);
        if (kind == null) continue;
        if (items.size() >= MAX_FILES)
        {
          truncated = true;
          continue;
        }
        Map<String, Object> item = new HashMap<>();
        item.put("rel", childRel);
        item.put("kind", kind);
        item.put("url", fileUrl(dir, childRel, kind));
        items.add(item);
        modified.put(childRel, modifiedOf(child));
      }
    }
    truncated = truncated || !folders.isEmpty();
    items.sort((a, b) ->
    {
      int byTime = Long.compare(modified.get(b.get("rel")), modified.get(a.get("rel")));
      return byTime != 0 ? byTime : a.get("rel").toString().compareToIgnoreCase(b.get("rel").toString());
    });
  }

  // Local and SSH listings carry the time as milliseconds, Drive's as an ISO timestamp
  private static long modifiedOf(FileItem item)
  {
    Object millis = item.getAttributes().get("lastModified");
    if (millis instanceof Number) return ((Number) millis).longValue();
    Object iso = item.getAttributes().get("modifiedTime");
    if (iso != null) try { return java.time.Instant.parse(iso.toString()).toEpochMilli(); } catch (Exception e) {}
    return 0;
  }

  private void upload(FileProvider provider, String dir)
  {
    String sub = cleanFolder(folder);
    if (sub == null)
    {
      problem = "The folder must be inside the document's folder, for example images or images/2026.";
      return;
    }
    String target = join(dir, sub);
    Set<String> taken = new HashSet<>();
    List<String> failed = new ArrayList<>();
    if (uploads != null) for (FileUploadParser.MultipartItem upload : uploads)
    {
      if (upload.isFormField() || upload.getFileContent() == null || upload.getFileContent().length == 0) continue;
      String name = cleanName(upload.getFileName());
      String kind = kindOf(name);
      if (kind == null)
      {
        failed.add(upload.getFileName() + ": only images, video and audio can be added");
        continue;
      }
      try
      {
        ensureFolder(provider, dir, sub);
        String unique = uniqueName(provider, target, name, taken);
        try (OutputStream os = provider.getOutputStream(join(target, unique)))
        {
          os.write(upload.getFileContent());
        }
        taken.add(unique);
        Map<String, String> one = new HashMap<>();
        one.put("rel", join(sub, unique));
        one.put("kind", kind);
        saved.add(one);
      }
      catch (Exception e)
      {
        failed.add(upload.getFileName() + ": " + e.getMessage());
      }
    }
    success = !saved.isEmpty();
    if (!failed.isEmpty()) problem = "Not added: " + String.join("; ", failed);
    else if (saved.isEmpty()) problem = "The upload was empty.";
  }

  private static void ensureFolder(FileProvider provider, String dir, String sub) throws Exception
  {
    if (sub.isEmpty()) return;
    String current = dir;
    for (String segment : sub.split("/"))
    {
      current = join(current, segment);
      if (!provider.exists(current)) provider.mkdir(current);
    }
  }

  // Nothing is ever overwritten: phones call every picked photo image.jpg
  private static String uniqueName(FileProvider provider, String folder, String name, Set<String> taken) throws Exception
  {
    if (!taken.contains(name) && !provider.exists(join(folder, name))) return name;
    int dot = name.lastIndexOf('.');
    for (int i = 1; i < 1000; i++)
    {
      String candidate = name.substring(0, dot) + "-" + i + name.substring(dot);
      if (!taken.contains(candidate) && !provider.exists(join(folder, candidate))) return candidate;
    }
    throw new Exception("too many files with this name");
  }

  // A sub folder of the document's folder, "" for the folder itself, null when it would leave that folder
  private static String cleanFolder(String value)
  {
    if (value == null) return "";
    String result = "";
    for (String segment : value.trim().replace('\\', '/').split("/"))
    {
      String name = segment.trim();
      if (name.isEmpty() || ".".equals(name)) continue;
      if ("..".equals(name) || name.matches(".*[\\p{Cntrl}<>:\"|?*].*")) return null;
      result = join(result, name);
    }
    return result;
  }

  // A file name that reads well in a Markdown link: no spaces, and none of the characters a link would have to escape
  private static String cleanName(String fileName)
  {
    String base = fileName == null ? "" : fileName.replace('\\', '/');
    base = base.substring(base.lastIndexOf('/') + 1).trim();
    String ext = ImageWorker.ext(base);
    String stem = ext.isEmpty() ? base : base.substring(0, base.length() - ext.length() - 1);
    stem = stem.replaceAll("\\s+", "-").replaceAll("[\\p{Cntrl}\\[\\](){}<>#?%&\"'`|*:;!=+,$@^~]", "").replaceAll("-{2,}", "-").replaceAll("^[.-]+", "");
    if (stem.isEmpty()) stem = "media";
    return ext.isEmpty() ? stem : stem + "." + ext;
  }

  private static String kindOf(String name)
  {
    if (ImageWorker.isImagePath(name)) return "image";
    if (MediaWorker.isVideoPath(name)) return "video";
    if (MediaWorker.isAudioPath(name)) return "audio";
    return null;
  }

  private String fileUrl(String dir, String rel, String kind)
  {
    StringBuilder sb = new StringBuilder("image".equals(kind) ? "/image" : "/media");
    for (String segment : (path.getLibrary() + "/" + join(dir, rel)).split("/")) sb.append('/').append(java.net.URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
    return sb.toString();
  }

  private static String join(String a, String b)
  {
    if (a == null || a.isEmpty()) return b;
    return b == null || b.isEmpty() ? a : a + "/" + b;
  }
}
