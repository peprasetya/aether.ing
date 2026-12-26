package ing.aether.beans;

import ing.aether.CommandRegister;
import ing.aether.data.FileNews;
import ing.aether.data.FileProvider;
import ing.aether.data.TextFile;

@CommandRegister(value="save", accessType=1, createSession=true, preventCache=true, postOnly=true)
public class SaveBean extends BeanObject
{
  // What became of a save, for sendDocument in scriptlib.js
  public static final String OK = "ok";
  // The changed part does not fit the text the server has: the whole text is wanted
  public static final String RESYNC = "resync";
  // The file holds a text that this browser has not seen
  public static final String CONFLICT = "conflict";
  public static final String GONE = "gone";
  // The text holds a character the file's encoding does not have
  public static final String ENCODING = "encoding";
  public static final String FAILED = "failed";
  // A draft whose text was stored already; the file has another one since
  public static final String STORED = "stored";

  // Length and hash of the texts stored lately, by user and file. A browser that never got the answer to a save asks with
  // its draft: was that text lost, or stored and changed since? After a restart nobody knows, and the user is asked
  private static final int MAX_FILES = 2000;
  private static final int MAX_TEXTS = 30;
  private static final java.util.Map<String, java.util.LinkedHashSet<String>> recent = new java.util.LinkedHashMap<>(64, 0.75f, true)
  {
    @Override
    protected boolean removeEldestEntry(java.util.Map.Entry<String, java.util.LinkedHashSet<String>> eldest)
    {
      return size() > MAX_FILES;
    }
  };

  static String mark(String text)
  {
    return text.length() + ":" + fnv1a(text);
  }

  private static String recentKey(ing.aether.web.WebSession session, String fullPath)
  {
    return session.getAttribute(ing.aether.Aether.SessionAccountID) + "\n" + fullPath;
  }

  private static void remember(ing.aether.web.WebSession session, String fullPath, String text)
  {
    String mark = mark(text);
    synchronized (recent)
    {
      java.util.LinkedHashSet<String> texts = recent.computeIfAbsent(recentKey(session, fullPath), k -> new java.util.LinkedHashSet<>());
      texts.remove(mark);
      texts.add(mark);
      if (texts.size() > MAX_TEXTS) texts.remove(texts.iterator().next());
    }
  }

  // For the page that opens the file (restoreDraft in scriptlib.js)
  static Object[] storedTexts(ing.aether.web.WebSession session, String fullPath)
  {
    synchronized (recent)
    {
      java.util.LinkedHashSet<String> texts = recent.get(recentKey(session, fullPath));
      return texts == null ? new Object[0] : texts.toArray();
    }
  }

  private String result = FAILED;
  private String version;
  private String charset;
  private String client;
  private boolean force = false;
  private boolean draft = false;
  private String reason;
  private String content;
  private int patchStart = -1;
  private int patchDelete = -1;
  private long baseLen = -1;
  private long baseHash = -1;

  public void setContent(String content)
  {
    this.content = content;
  }

  public void setPatchstart(String patchstart)
  {
    try { patchStart = Integer.parseInt(patchstart); } catch (Exception e) {}
  }

  public void setPatchdelete(String patchdelete)
  {
    try { patchDelete = Integer.parseInt(patchdelete); } catch (Exception e) {}
  }

  public void setBaselen(String baselen)
  {
    try { baseLen = Long.parseLong(baselen); } catch (Exception e) {}
  }

  public void setBasehash(String basehash)
  {
    try { baseHash = Long.parseLong(basehash); } catch (Exception e) {}
  }

  // The version of the file the browser's text is based on
  public void setVersion(String version)
  {
    this.version = version;
  }

  public void setCharset(String charset)
  {
    this.charset = charset;
  }

  // Which browser tab is saving: it needs no news about its own change
  public void setClient(String client)
  {
    this.client = client;
  }

  // A page opened before the update of December 2026 (its script does not name itself) knows no versions and no
  // <result>. It may hold an old text, or none at all under the name of another file
  public boolean isOldPage()
  {
    return client == null;
  }

  // The user decided that this text counts, whatever is there now
  public void setForce(String force)
  {
    this.force = "1".equals(force);
  }

  // A text kept by the browser, of a file that is not open there
  public void setDraft(String draft)
  {
    this.draft = "1".equals(draft);
  }

  public String getResult()
  {
    return result;
  }

  public String getVersion()
  {
    return version;
  }

  public String getReason()
  {
    return reason;
  }

  // FNV-1a 32-bit over UTF-16 code units; must stay identical to fnv1aHash() in scriptlib.js
  private static long fnv1a(String s)
  {
    int hash = 0x811c9dc5;
    for (int i = 0; i < s.length(); i++)
    {
      hash ^= s.charAt(i);
      hash *= 0x01000193;
    }
    return hash & 0xffffffffL;
  }

  @Override
  protected void processData()
  {
    boolean isPatch = patchStart >= 0 && patchDelete >= 0 && baseLen >= 0 && baseHash >= 0;
    if (content == null && baseLen < 0 && !force) return;
    // Only a change that fits the stored text is taken from it
    if (isOldPage() && !isPatch) return;
    FileProvider provider = path.getProvider();
    if (provider == null) return;

    String subPath = path.getSuffix();
    if (subPath.isEmpty()) return;
    // Text autosave must never land on an image: those are written only by the image viewer (imagesave)
    // Nor on a video or a 3D model: writing the editor's text over one would destroy it
    if (ing.aether.tools.ai.MediaWorker.isMediaPath(subPath))
    {
      reason = "Videos, audio and 3D models are not text files";
      return;
    }
    if (ing.aether.tools.ai.ImageWorker.isImagePath(subPath))
    {
      reason = "Images are saved by the image viewer, not as text";
      return;
    }

    String fullPath = path.getLibrary() + "/" + subPath;
    // Empty parameters are dropped on the way: a pure deletion, or an emptied file, arrives with no content
    String sent = content != null ? content : "";
    try
    {
      synchronized (TextFile.lock(provider, subPath))
      {
        String base = fullPath.equals(session.getAttribute("bufferedPath")) ? (String) session.getAttribute("bufferedContent") : null;
        if (base != null && (!isBase(base) || isOldPage())) base = null;
        if (version != null && !force)
        {
          String current = provider.getVersion(subPath);
          if (current == null)
          {
            result = GONE;
            return;
          }
          if (!version.equals(current))
          {
            // Touched since: only another text is a conflict
            TextFile stored = TextFile.read(provider, subPath);
            if (stored == null || !isBase(stored.text) && !(patchStart < 0 && stored.text.equals(sent)))
            {
              result = draft && java.util.Arrays.asList(storedTexts(session, fullPath)).contains(mark(sent)) ? STORED : CONFLICT;
              return;
            }
            base = stored.text;
          }
        }
        else if (version == null && !force && !isOldPage())
        {
          // The text of a file that was gone when it was last open: it does not come back by itself
          if (provider.getVersion(subPath) == null)
          {
            result = GONE;
            return;
          }
          // Nobody can say which text it is based on: only the one it says, or the same one, is replaced unasked
          TextFile stored = TextFile.read(provider, subPath);
          if (stored == null || !isBase(stored.text) && !(patchStart < 0 && stored.text.equals(sent)))
          {
            result = CONFLICT;
            return;
          }
          base = stored.text;
        }
        String finalContent = sent;
        if (isPatch)
        {
          // Another tab of this browser may have put its own file into the session meanwhile
          if (base == null)
          {
            TextFile stored = provider.getVersion(subPath) == null ? null : TextFile.read(provider, subPath);
            if (stored != null && isBase(stored.text)) base = stored.text;
          }
          if (base == null || patchStart + patchDelete > base.length())
          {
            result = RESYNC;
            return;
          }
          finalContent = base.substring(0, patchStart) + sent + base.substring(patchStart + patchDelete);
        }
        byte[] stored = TextFile.write(provider, subPath, finalContent, charset);
        session.setAttribute("bufferedContent", finalContent);
        session.setAttribute("bufferedPath", fullPath);
        remember(session, fullPath, finalContent);
        version = provider.versionAfterWrite(subPath, stored);
        result = OK;
        success = true;
      }
      FileNews.changed(session, fullPath, version, client);
    }
    catch (TextFile.EncodingException e)
    {
      result = ENCODING;
      reason = e.getMessage();
    }
    catch (Exception e)
    {
      result = FAILED;
      reason = e.getMessage() == null ? e.toString() : e.getMessage();
      e.printStackTrace();
    }
  }

  // Whether this is the text the browser started from
  private boolean isBase(String text)
  {
    return baseLen >= 0 && baseHash >= 0 && text.length() == baseLen && fnv1a(text) == baseHash;
  }
}
