package ing.aether.beans;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import ing.aether.CommandRegister;
import ing.aether.data.FileItem;
import ing.aether.data.FileProvider;
import ing.aether.data.PathMap;
import ing.aether.tools.JSON;
import ing.aether.web.DirectContent;

/**
 * A file to the user's device: download/(path). A folder, or the ticked files ("paths", a JSON list), comes as one zip
 * that is written while it is read.
 */
@CommandRegister(value=DownloadBean.COMMAND, accessType=1, createSession=true, preventCache=true)
public class DownloadBean extends BeanObject implements DirectContent
{
  public static final String COMMAND = "download";
  private static final int MAX_FILES = 10000;

  private final List<String> paths = new ArrayList<>();
  // What is sent: one file, or the entries of the zip
  private FileProvider provider;
  private String file;
  private boolean zip = false;
  private final Set<String> used = new HashSet<>();
  private final List<String> missing = new ArrayList<>();
  private int left = MAX_FILES;

  public void setPaths(String paths)
  {
    try
    {
      Object parsed = new JSON().parse(new JSON.ReaderSource(new StringReader(paths)));
      if (parsed instanceof Object[]) for (Object o : (Object[]) parsed) if (o instanceof String) this.paths.add((String) o);
    }
    catch (Exception e)
    {
      System.out.println("WARN: download ignored a malformed list");
    }
  }

  @Override
  protected void processData()
  {
    contentType = "text/plain; charset=utf-8";
    try
    {
      if (!paths.isEmpty())
      {
        zip = true;
        contentDisposition = "files.zip";
      }
      else
      {
        provider = path.getProvider();
        if (provider == null) return;
        file = path.getSuffix();
        FileItem item = provider.getFileItem(file);
        if (item == null && !file.isEmpty())
        {
          provider = null;
          return;
        }
        String name = file.isEmpty() ? path.getLibrary() : item.getName();
        zip = file.isEmpty() || item.getType() != FileItem.TYPEFILE;
        if (zip) paths.add(path.getLibrary() + (file.isEmpty() ? "" : "/" + file));
        else if (item.getSize() > 0) contentLength = item.getSize();
        contentDisposition = zip ? name + ".zip" : name;
      }
      contentType = zip ? "application/zip" : "application/octet-stream";
    }
    catch (Exception e)
    {
      provider = null;
      System.out.println("WARN: download refused: " + e.getMessage());
    }
  }

  @Override
  public boolean acceptsRanges()
  {
    return false;
  }

  @Override
  public void writeTo(OutputStream out) throws Exception
  {
    if (zip)
    {
      ZipOutputStream packed = new ZipOutputStream(out);
      for (String p : paths)
      {
        PathMap map = new PathMap("x/" + p, session);
        FileItem item = map.getProvider() == null || map.getSuffix().isEmpty() ? null : map.getProvider().getFileItem(map.getSuffix());
        if (map.getProvider() == null || item == null && !map.getSuffix().isEmpty())
        {
          missing.add(p + " (not found)");
          continue;
        }
        pack(packed, map.getProvider(), map.getSuffix(), "", item == null ? map.getLibrary() : item.getName());
      }
      if (!missing.isEmpty())
      {
        packed.putNextEntry(new ZipEntry(unique("", "Not in this zip.txt")));
        packed.write(("These files could not be packed:\n\n" + String.join("\n", missing) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        packed.closeEntry();
      }
      packed.finish();
      return;
    }
    if (provider == null) throw new Exception("the file cannot be read");
    try (InputStream in = provider.getInputStream(file))
    {
      in.transferTo(out);
    }
  }

  // Two of one name: from different folders, or in a Google Drive, which allows that. A zip does not
  private String unique(String folder, String name)
  {
    String own = name;
    for (int i = 2; !used.add(folder + own); i++) own = name.lastIndexOf('.') > 0 ? name.substring(0, name.lastIndexOf('.')) + " (" + i + ")" + name.substring(name.lastIndexOf('.')) : name + " (" + i + ")";
    return folder + own;
  }

  private void pack(ZipOutputStream packed, FileProvider from, String item, String folder, String own) throws Exception
  {
    if (from.isDirectory(item))
    {
      String name = unique(folder, own);
      packed.putNextEntry(new ZipEntry(name + "/"));
      packed.closeEntry();
      for (FileItem child : from.listFiles(item)) pack(packed, from, item.isEmpty() ? child.getName() : item + "/" + child.getName(), name + "/", child.getName());
      return;
    }
    if (left-- <= 0)
    {
      if (left == -1) missing.add("everything after the first " + MAX_FILES + " files, from " + folder + own + " on");
      return;
    }
    // A file that cannot be read (Google's own documents have no bytes) must not end the whole zip, but it is named in it.
    // One that breaks off in the middle does end it: half a file would be taken for the whole
    InputStream in;
    try { in = from.getInputStream(item); }
    catch (Exception e)
    {
      System.out.println("WARN: left out of a zip: " + e.getMessage());
      missing.add(folder + own + " (" + e.getMessage() + ")");
      return;
    }
    if (in == null)
    {
      missing.add(folder + own + " (cannot be read)");
      return;
    }
    try (InputStream content = in)
    {
      packed.putNextEntry(new ZipEntry(unique(folder, own)));
      content.transferTo(packed);
      packed.closeEntry();
    }
  }
}
