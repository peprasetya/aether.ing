package ing.aether.server;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import ing.aether.web.Resources;

/** The web application's files in a folder (an unpacked war, or src/main/webapp while developing). */
class FolderResources implements Resources
{
  private final File root;

  FolderResources(File root)
  {
    this.root = root;
  }

  // Never a file outside the folder, whatever the path says: checked on the real location, links followed
  private File file(String path)
  {
    File file = new File(root, path.replace('/', File.separatorChar));
    try
    {
      String inside = root.getCanonicalPath();
      String real = file.getCanonicalPath();
      if (real.equals(inside) || real.startsWith(inside + File.separator)) return file;
    }
    catch (IOException e)
    {
      // Not resolvable: not served
    }
    return new File(root, "\0not-inside");
  }

  @Override
  public InputStream open(String path) throws IOException
  {
    File file = file(path);
    return file.isFile() ? new FileInputStream(file) : null;
  }

  @Override
  public List<String> list(String folder)
  {
    List<String> files = new ArrayList<>();
    String prefix = folder.endsWith("/") ? folder : folder + "/";
    File[] found = file(folder).listFiles();
    if (found != null) for (File one : found) if (one.isFile()) files.add(prefix + one.getName());
    Collections.sort(files);
    return files;
  }

  @Override
  public long lastModified(String path)
  {
    return file(path).lastModified();
  }
}
