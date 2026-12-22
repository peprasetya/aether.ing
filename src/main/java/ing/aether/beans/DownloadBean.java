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
      Set<String> used = new HashSet<>();
      int[] left = { MAX_FILES };
      for (String p : paths)
      {
        PathMap map = new PathMap("x/" + p, session);
        if (map.getProvider() == null) continue;
        String name = map.getSuffix().isEmpty() ? map.getLibrary() : map.getProvider().getFileItem(map.getSuffix()).getName();
        // Two ticked files of one name, from different folders
        String unique = name;
        for (int i = 2; !used.add(unique); i++) unique = name.lastIndexOf('.') > 0 ? name.substring(0, name.lastIndexOf('.')) + " (" + i + ")" + name.substring(name.lastIndexOf('.')) : name + " (" + i + ")";
        pack(packed, map.getProvider(), map.getSuffix(), unique, left);
      }
      packed.finish();
      return;
    }
    if (provider == null) return;
    try (InputStream in = provider.getInputStream(file))
    {
      in.transferTo(out);
    }
  }

  private void pack(ZipOutputStream packed, FileProvider from, String item, String name, int[] left) throws Exception
  {
    if (from.isDirectory(item))
    {
      packed.putNextEntry(new ZipEntry(name + "/"));
      packed.closeEntry();
      for (FileItem child : from.listFiles(item)) if (left[0] > 0) pack(packed, from, item.isEmpty() ? child.getName() : item + "/" + child.getName(), name + "/" + child.getName(), left);
      return;
    }
    left[0]--;
    packed.putNextEntry(new ZipEntry(name));
    // A file that cannot be read (Google's own documents have no bytes) must not end the whole zip
    InputStream in = null;
    try { in = from.getInputStream(item); } catch (Exception e) { System.out.println("WARN: left out of a zip: " + e.getMessage()); }
    if (in != null) try (InputStream content = in) { content.transferTo(packed); }
    packed.closeEntry();
  }
}
