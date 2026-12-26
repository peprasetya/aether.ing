package ing.aether.beans;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import ing.aether.tools.JSON;

import ing.aether.CommandRegister;
import ing.aether.data.FileNews;
import ing.aether.data.FileProvider;
import ing.aether.data.PathMap;
import ing.aether.data.TreeWatcher;
import ing.aether.tools.ai.run.RunManager;

/**
 * Manual (non-AI) file operations from the explorer's kebab menu: rename, move, delete.
 * The target item's path comes from the request URL itself, exactly like NewBean — the
 * routed command segment plus the item's path.
 * Move and delete also take several items at once: "paths" (a JSON array of full paths, the ticked files) and,
 * for a move, "folder" (the destination folder). Afterwards the folders involved are compared by TreeWatcher,
 * which patches the explorers row by row instead of reloading the tree.
 */
@CommandRegister(value=FileOpBean.CMDRename, accessType=1, createSession=true, preventCache=true, postOnly=true)
@CommandRegister(value=FileOpBean.CMDMove, accessType=1, createSession=true, preventCache=true, postOnly=true)
@CommandRegister(value=FileOpBean.CMDDelete, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class FileOpBean extends BeanObject
{
  public static final String CMDRename="rename";
  public static final String CMDMove="movefile";
  public static final String CMDDelete="deleteitem";

  private String newname;
  private String destination;
  private String folder;
  private List<String> paths;
  // Folders whose content changed, for the explorer (see getFoldersJson)
  private final Set<String> folders = new LinkedHashSet<>();
  private final List<Object> news = new ArrayList<>();

  public void setNewname(String newname)
  {
    this.newname = newname;
  }

  public void setDestination(String destination)
  {
    this.destination = destination;
  }

  public void setFolder(String folder)
  {
    this.folder = folder;
  }

  public void setPaths(String paths)
  {
    this.paths = new ArrayList<>();
    try
    {
      // parse, not fromJSON: this compiles against Jetty 12.0 and runs on 12.1, whose fromJSON takes a CharSequence
      Object parsed = new JSON().parse(new JSON.ReaderSource(new java.io.StringReader(paths)));
      if (parsed instanceof Object[]) for (Object o : (Object[]) parsed) if (o != null && !o.toString().isEmpty()) this.paths.add(o.toString());
    } catch (Exception e)
    {
      System.out.println("WARN: FileOpBean ignored malformed paths: " + e.getMessage());
    }
  }

  // The changed folders as a JavaScript array literal
  public String getFoldersJson()
  {
    return ing.aether.web.AjaxText.script(folders.toArray());
  }

  @Override
  protected void processData()
  {
    FileProvider provider = path.getProvider();
    if (provider == null) return;

    try
    {
      String cmd = path.getCommand();
      String itemPath = path.getLibrary() + "/" + path.getSuffix();
      // A list was sent: it is never answered by acting on the single item in the URL instead
      if (paths != null && (CMDMove.equals(cmd) || CMDDelete.equals(cmd)))
      {
        processMany(cmd);
        return;
      }
      if (CMDRename.equals(cmd))
      {
        if (newname == null || newname.trim().isEmpty() || newname.contains("/") || newname.contains("\\") || newname.contains("..")) throw new Exception("Invalid new name");
        String renamed = siblingOf(path.getSuffix(), newname.trim());
        refuseWhileWorking(itemPath);
        refuseOverwrite(provider, path.getSuffix(), renamed);
        provider.rename(path.getSuffix(), newname.trim());
        folders.add(TreeWatcher.parentOf(itemPath));
        moved(itemPath, path.getLibrary() + "/" + renamed);
        success = true;
        message = "Renamed to " + newname.trim();
      }
      else if (CMDMove.equals(cmd))
      {
        if (destination == null || destination.trim().isEmpty()) throw new Exception("Destination is required");
        // destination is a bare provider-qualified path, not a request URL — PathMap discards its
        // first slash-separated segment as a throwaway "command", so a dummy leading segment is
        // required here, mirroring AITools.moveFile's fix for the same PathMap parsing quirk
        PathMap destPath = new PathMap("x/" + destination, session);
        FileProvider destProvider = destPath.getProvider();
        if (destProvider == null || destProvider != provider) throw new Exception("Invalid destination");
        refuseWhileWorking(itemPath);
        refuseOverwrite(provider, path.getSuffix(), destPath.getSuffix());
        provider.move(path.getSuffix(), destPath.getSuffix());
        moved(itemPath, destination);
        folders.add(TreeWatcher.parentOf(itemPath));
        folders.add(TreeWatcher.parentOf(destination));
        success = true;
        message = "Moved";
      }
      else if (CMDDelete.equals(cmd))
      {
        refuseWhileWorking(itemPath);
        provider.delete(path.getSuffix(), true);
        deleted(itemPath);
        folders.add(TreeWatcher.parentOf(itemPath));
        success = true;
        message = "Deleted";
      }
    }
    catch (Exception e)
    {
      success = false;
      message = "Error: " + e.getMessage();
      e.printStackTrace();
    }
    finally
    {
      if (!folders.isEmpty()) TreeWatcher.refresh(session, folders);
    }
  }

  private void moved(String from, String to)
  {
    FileNews.moved(session, from, to);
    news.add(java.util.Map.of("type", "file_moved", "from", from, "to", to));
  }

  private void deleted(String item)
  {
    FileNews.deleted(session, item);
    news.add(java.util.Map.of("type", "file_deleted", "path", item));
  }

  // The same news as over the WebSocket, for the page that asked: its socket may be down
  public List<Object> getNews()
  {
    return news;
  }

  private static String siblingOf(String itemPath, String name)
  {
    int slash = itemPath.lastIndexOf('/');
    return slash < 0 ? name : itemPath.substring(0, slash + 1) + name;
  }

  // Most storages replace whatever has the new name without a word, and Drive would hold two files of one name.
  // Only a change of capitals may meet the item itself: a storage that does not tell them apart says it is there.
  // Whether it is another one shows in the folder, where both would be listed
  public static void refuseOverwrite(FileProvider provider, String from, String to) throws Exception
  {
    if (from.equals(to)) return;
    boolean taken = provider.exists(to);
    if (taken && from.equalsIgnoreCase(to))
    {
      int slash = to.lastIndexOf('/');
      String folder = slash < 0 ? "" : to.substring(0, slash), name = to.substring(slash + 1), own = from.substring(from.lastIndexOf('/') + 1);
      taken = false;
      if (!name.equals(own)) for (ing.aether.data.FileItem item : provider.listFiles(folder)) if (name.equals(item.getName())) taken = true;
    }
    if (taken) throw new Exception("there is already a \"" + to.substring(to.lastIndexOf('/') + 1) + "\" in that folder");
  }

  // The folder an AI run is working in must not go away from under it
  private void refuseWhileWorking(String itemPath) throws Exception
  {
    if (RunManager.worksIn((String) session.getAttribute(ing.aether.Aether.SessionAccountID), itemPath)) throw new Exception("the AI is working in this folder. Stop the run first");
  }

  // Several items: each is tried on its own, so one failure does not stop the rest. Succeeds when any item did;
  // the message then lists the ones that failed. processData's finally compares the folders afterwards
  private void processMany(String cmd)
  {
    if (paths.isEmpty())
    {
      message = "Error: The list of files could not be read";
      return;
    }
    List<String> failed = new ArrayList<>();
    int done = 0;
    String target = folder == null ? null : folder.trim();
    if (CMDMove.equals(cmd) && (target == null || target.isEmpty()))
    {
      message = "Error: Destination folder is required";
      return;
    }
    for (String item : paths)
    {
      String name = item.substring(item.lastIndexOf('/') + 1);
      try
      {
        PathMap src = new PathMap("x/" + item, session);
        FileProvider provider = src.getProvider();
        if (provider == null) throw new Exception("not found");
        refuseWhileWorking(item);
        if (CMDDelete.equals(cmd))
        {
          provider.delete(src.getSuffix(), true);
          deleted(item);
        }
        else
        {
          if (TreeWatcher.parentOf(item).equals(target)) continue;
          if (target.equals(item) || target.startsWith(item + "/")) throw new Exception("cannot move a folder into itself");
          PathMap dest = new PathMap("x/" + target + "/" + name, session);
          if (dest.getProvider() == null || dest.getProvider() != provider) throw new Exception("the destination is on another storage");
          refuseOverwrite(provider, src.getSuffix(), dest.getSuffix());
          provider.move(src.getSuffix(), dest.getSuffix());
          moved(item, target + "/" + name);
          folders.add(target);
        }
        folders.add(TreeWatcher.parentOf(item));
        done++;
      } catch (Exception e)
      {
        failed.add(name + " (" + e.getMessage() + ")");
      }
    }
    success = done > 0;
    String verb = CMDDelete.equals(cmd) ? "Deleted " : "Moved ";
    message = (done > 0 ? verb + done + (done == 1 ? " item" : " items") : "Nothing changed") + (failed.isEmpty() ? "" : ". Failed: " + String.join(", ", failed));
    if (!failed.isEmpty()) message = "Error: " + message;
  }
}
