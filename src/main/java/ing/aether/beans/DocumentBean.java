package ing.aether.beans;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import ing.aether.CommandRegister;
import ing.aether.Aether;
import ing.aether.SessionTracker;
import ing.aether.data.FileProvider;
import ing.aether.data.TextFile;
import ing.aether.tools.ai.ImageWorker;

@CommandRegister(value="read", accessType=1, createSession=true, preventCache=true)
public class DocumentBean extends BeanObject
{
  // What became of opening a text file, for documentArrived in scriptlib.js
  public static final String TEXT = "text";
  public static final String UNCHANGED = "unchanged";
  public static final String GONE = "gone";
  public static final String BINARY = "binary";
  public static final String LARGE = "large";
  public static final String FAILED = "failed";

  // The version of the text the browser already has: it is only asking whether there is a newer one
  private String known = null;
  private Map<String, Object> document = new HashMap<>();
  private String fileContent = "";
  private boolean image = false;
  private String media = null;

  public String getFileContent()
  {
    return fileContent;
  }

  // True when the opened file is an image: fileContent then holds its layer document, or is empty
  public boolean isImage()
  {
    return image;
  }

  // "video", "audio" or "3d" when the opened file plays in a viewer instead of the text editor, else null
  public String getMedia()
  {
    return media;
  }

  public void setKnown(String known)
  {
    this.known = known;
  }

  // The text file as documentArrived takes it: {url, state, text, version, charset, reason}
  public Map<String, Object> getDocument()
  {
    return document;
  }

  public String getFileName()
  {
    try
    {
      FileProvider provider = path.getProvider();
      if (provider != null)
      {
        String subPath = path.getSuffix();
        if (!subPath.isEmpty())
        {
          return provider.getFileItem(subPath).getName();
        }
      }
    } catch (Exception e) {}

    if (path.getLength() > path.getLibrary().split("/").length)
    {
       String suffix = path.getSuffix();
       int lastSlash = suffix.lastIndexOf('/');
       return lastSlash == -1 ? suffix : suffix.substring(lastSlash + 1);
    }
    return "Untitled";
  }

  // The file this answer is about: the user may have gone on to another one when it arrives
  public String getUrl()
  {
    return path.getLibrary() + "/" + path.getSuffix();
  }

  protected void processData()
  {
    FileProvider provider = path.getProvider();
    document.put("url", path.getLibrary() + "/" + path.getSuffix());
    document.put("state", GONE);
    if (provider == null) return;

    try
    {
      String subPath = path.getSuffix();
      // Taken before the text is read: a change in between is then found by the next look, never missed
      String version = provider.getVersion(subPath);
      if (version != null)
      {
        String currentPath = path.getLibrary() + "/" + path.getSuffix();
        // Only a look at the version, from any tab at any time: what the user is working on stays as it is
        if (known != null)
        {
          if (known.equals(version)) document.put("state", UNCHANGED);
          else readText(provider, subPath, currentPath, version);
          return;
        }
        
        session.setAttribute("lastFilePath", currentPath);
        
        // If no working directory is set, use the parent of this file
        if (session.getAttribute("workingDirectory") == null)
        {
          int lastSlash = currentPath.lastIndexOf('/');
          if (lastSlash != -1)
          {
            String wd = currentPath.substring(0, lastSlash);
            session.setAttribute("workingDirectory", wd);
            ing.aether.tools.ai.AITools.ensureProjectFiles(session, wd);
          }
        }
        
        // Images open in the viewer: the response carries the layer document, never the pixels, and the
        // text save buffer is left alone so no autosave baseline ever points at an image
        if (ImageWorker.isImagePath(subPath))
        {
          String sidecar = subPath + ImageWorker.SIDECAR_SUFFIX;
          if (provider.exists(sidecar)) try (InputStream is = provider.getInputStream(sidecar))
          {
            fileContent = new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
          }
          // Only now: shown without the layers that could not be read, its next change would replace them
          image = true;
          if (isAjaxCall()) contentType = "text/plain; charset=utf-8";
          return;
        }

        // Videos, audio and 3D models open in their viewer, which streams the bytes itself (see MediaBean):
        // nothing is read here and the text save buffer is left alone, as for images
        if (ing.aether.tools.ai.MediaWorker.isMediaPath(subPath))
        {
          media = ing.aether.tools.ai.MediaWorker.isVideoPath(subPath) ? "video" : ing.aether.tools.ai.MediaWorker.isAudioPath(subPath) ? "audio" : "3d";
          if (isAjaxCall()) contentType = "text/plain; charset=utf-8";
          return;
        }

        // The page itself is only the frame: its script asks for the text
        if (!isAjaxCall()) return;
        readText(provider, subPath, currentPath, version);
        contentType = "text/plain; charset=utf-8";
      }
    } catch (Exception e)
    {
      document.put("state", FAILED);
      document.put("reason", e.getMessage() == null ? e.toString() : e.getMessage());
    }
  }

  // Always from the storage, never from the session's save buffer: that one does not know what others changed
  private void readText(FileProvider provider, String subPath, String currentPath, String version) throws Exception
  {
    ing.aether.data.FileItem item = provider.getFileItem(subPath);
    if (item != null) document.put("name", item.getName());
    if (item != null && item.getSize() > TextFile.MAX_BYTES)
    {
      document.put("state", LARGE);
      document.put("size", item.getSize());
      return;
    }
    TextFile file = TextFile.read(provider, subPath);
    if (file == null)
    {
      document.put("state", BINARY);
      return;
    }
    document.put("state", TEXT);
    document.put("text", file.text);
    document.put("version", version);
    document.put("charset", file.charset);
    document.put("stored", SaveBean.storedTexts(session, currentPath));
    // What the next save's changed part is applied to
    if (known == null || currentPath.equals(session.getAttribute("bufferedPath")))
    {
      session.setAttribute("bufferedContent", file.text);
      session.setAttribute("bufferedPath", currentPath);
    }
  }
}
