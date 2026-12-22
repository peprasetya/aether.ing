package ing.aether.beans;

import ing.aether.CommandRegister;
import ing.aether.data.FileProvider;

@CommandRegister(value="new", accessType=1, createSession=true, preventCache=true, postOnly=true)
public class NewBean extends BeanObject
{
  private String name;
  private String type;
  private String created;

  public void setName(String name)
  {
    this.name = name;
  }

  public void setType(String type)
  {
    this.type = type;
  }

  // The full path of a new file, which is opened right away; null for a folder
  public String getCreated()
  {
    return created;
  }

  // The folder the item was created in, as a JavaScript array literal (see new.jsp)
  public String getFoldersJson()
  {
    String subPath = path.getSuffix();
    String folder = subPath == null || subPath.isEmpty() ? path.getLibrary() : path.getLibrary() + "/" + subPath;
    return new ing.aether.tools.JSON().toJSON(new Object[] { folder });
  }

  @Override
  protected void processData()
  {
    if (name == null || type == null) return;

    FileProvider provider = path.getProvider();
    if (provider == null) return;

    try
    {
      String subPath = path.getSuffix();
      String newPath = subPath.isEmpty() ? name : subPath + "/" + name;

      if (name.contains("/") || name.contains("\\") || name.equals("..") || name.equals(".")) throw new Exception("a name cannot hold a slash");
      // Making a file "again" would empty it on most storages
      if (provider.exists(newPath)) throw new Exception("there is already a \"" + name + "\" in this folder");
      if ("file".equals(type))
      {
        provider.createFile(newPath);
        created = path.getLibrary() + "/" + newPath;
      }
      else if ("folder".equals(type)) provider.mkdir(newPath);
      // The explorer gets the new row from TreeWatcher instead of reloading the tree
      ing.aether.data.TreeWatcher.refresh(session, subPath.isEmpty() ? path.getLibrary() : path.getLibrary() + "/" + subPath);

      success = true;
      message = (type.equals("file") ? "File" : "Folder") + " created: " + name;
    } catch (Exception e)
    {
      success = false;
      message = "Error creating " + type + ": " + e.getMessage();
      e.printStackTrace();
    }
  }
}
