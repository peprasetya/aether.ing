package ing.aether.beans;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import ing.aether.CommandRegister;
import ing.aether.data.FileNews;
import ing.aether.data.FileProvider;
import ing.aether.data.LocalFileProvider;
import ing.aether.data.SshFileProvider;
import ing.aether.data.TreeWatcher;

/**
 * One file from the user's device into a folder of the explorer: upload/(folder), the bytes as the request's body.
 * They are gathered in a temporary file first, so a connection that breaks leaves nothing half written.
 */
@CommandRegister(value=UploadBean.COMMAND, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class UploadBean extends BeanObject
{
  public static final String COMMAND = "upload";
  // Drive and Dropbox take a file whole, from memory; the others as a stream
  private static final long MAX_WHOLE_BYTES = 100L * 1024 * 1024;
  private static final long MAX_BYTES = 4L * 1024 * 1024 * 1024;

  public static final String OK = "ok";
  public static final String EXISTS = "exists";
  public static final String FAILED = "failed";

  private String name;
  private boolean replace = false;
  private String result = FAILED;
  private String reason = "";

  // The file's name, with the folders it lay in when a whole folder is uploaded ("photos/2026/a.jpg")
  public void setName(String name)
  {
    this.name = name;
  }

  public void setReplace(String replace)
  {
    this.replace = "1".equals(replace);
  }

  public String getResult()
  {
    return result;
  }

  public String getReason()
  {
    return reason;
  }

  @Override
  protected void processData()
  {
    Path spool = null;
    try
    {
      FileProvider provider = path.getProvider();
      if (provider == null) throw new Exception("there is no such storage");
      if (name == null || name.startsWith("/") || name.contains("\\")) throw new Exception("the name is not usable");
      String[] parts = name.split("/");
      for (String part : parts) if (part.trim().isEmpty() || part.equals(".") || part.equals("..")) throw new Exception("the name is not usable");
      String folder = path.getSuffix();
      String target = folder.isEmpty() ? name : folder + "/" + name;
      boolean existed = provider.exists(target);
      if (existed && provider.isDirectory(target)) throw new Exception("there is a folder of that name");
      if (existed && !replace)
      {
        result = EXISTS;
        return;
      }
      long max = provider instanceof SshFileProvider || provider instanceof LocalFileProvider ? MAX_BYTES : MAX_WHOLE_BYTES;
      long announced = request.getContentLengthLong();
      if (announced > max) throw new Exception("it is larger than the " + max / (1024 * 1024) + " MB this storage takes");
      spool = Files.createTempFile("aether-upload", null);
      try (InputStream in = request.getInputStream(); OutputStream out = Files.newOutputStream(spool))
      {
        byte[] buffer = new byte[65536];
        long size = 0;
        for (int n; (n = in.read(buffer)) > 0; )
        {
          size += n;
          if (size > max) throw new Exception("it is larger than the " + max / (1024 * 1024) + " MB this storage takes");
          out.write(buffer, 0, n);
        }
        if (announced >= 0 && size != announced) throw new Exception("the connection broke off");
      }
      String made = folder;
      for (int i = 0; i < parts.length - 1; i++)
      {
        made = made.isEmpty() ? parts[i] : made + "/" + parts[i];
        if (!provider.exists(made)) provider.mkdir(made);
      }
      try (InputStream in = Files.newInputStream(spool); OutputStream out = provider.getOutputStream(target))
      {
        in.transferTo(out);
      }
      result = OK;
      success = true;
      String here = path.getLibrary() + (folder.isEmpty() ? "" : "/" + folder);
      TreeWatcher.refresh(session, parts.length > 1 ? here + "/" + name.substring(0, name.lastIndexOf('/')) : here);
      if (parts.length > 1) TreeWatcher.refresh(session, here);
      if (existed) FileNews.changed(session, path.getLibrary() + "/" + target, "", null);
    }
    catch (Exception e)
    {
      reason = e.getMessage() == null ? e.toString() : e.getMessage();
      System.out.println("WARN: upload of a file failed: " + reason);
    }
    finally
    {
      if (spool != null) try { Files.deleteIfExists(spool); } catch (Exception e) {}
    }
  }
}
