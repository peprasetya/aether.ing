package ing.aether.data;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * One folder of the disk as a storage: the root shows that folder and nothing else, so it can be opened as a project
 * like any other. What lies beside it is out of reach.
 */
public class LocalFolder extends LocalFileProvider
{
  private final File folder;

  public LocalFolder(String providerId, File folder, String displayName)
  {
    super(providerId, folder.getParentFile() == null ? folder.getPath() : folder.getParentFile().getPath(), displayName);
    this.folder = folder;
  }

  @Override
  public List<FileItem> listFiles(String path) throws Exception
  {
    return path.isEmpty() ? Collections.singletonList(getFileItem(folder.getName())) : super.listFiles(path);
  }

  @Override
  public boolean isPinnable(String path)
  {
    return true;
  }

  @Override
  protected File resolve(String path)
  {
    File file = super.resolve(path);
    if (path == null || path.isEmpty()) return file;
    try
    {
      String own = folder.getCanonicalPath(), asked = file.getCanonicalPath();
      if (!asked.equals(own) && !asked.startsWith(own + File.separator)) throw new SecurityException("Outside the opened folder: " + path);
    }
    catch (java.io.IOException e)
    {
      throw new SecurityException("Cannot resolve path: " + path);
    }
    return file;
  }
}
