package ing.aether.data;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import ing.aether.Aether;
import ing.aether.tools.JSON;

/**
 * FileProvider for a Dropbox account (HTTP API v2).
 *
 * Dropbox names a file by its path, so a path of the explorer ("docs/a.txt") is the Dropbox path "/docs/a.txt" and
 * the root is "". The user connects once (AuthDropboxBean); what is kept is the refresh token, in the user's
 * encrypted .vibed file. The app's key and secret are the administrator's, in aether.json ("Dropbox").
 */
public class DropboxProvider implements FileProvider
{
  public static final String PROPERTY = "Dropbox";
  public static final String KEY_APP_KEY = "AppKey";
  public static final String KEY_APP_SECRET = "AppSecret";
  // Where Dropbox is reached; an entry in aether.json replaces one (a test double, a proxy)
  public static final String KEY_API_URL = "ApiUrl";
  public static final String KEY_CONTENT_URL = "ContentUrl";
  public static final String KEY_AUTHORIZE_URL = "AuthorizeUrl";
  private static final String DEFAULT_API_URL = "https://api.dropboxapi.com";
  private static final String DEFAULT_CONTENT_URL = "https://content.dropboxapi.com";
  private static final String DEFAULT_AUTHORIZE_URL = "https://www.dropbox.com/oauth2/authorize";

  // Dropbox takes a whole file in one request up to this size; larger ones need its chunked upload, not built here
  private static final int MAX_UPLOAD_BYTES = 150 * 1024 * 1024;
  private static final int CONNECT_MILLIS = 15000;
  private static final int READ_MILLIS = 60000;

  private static final JSON json = new JSON();

  private final String providerId;   // owner email; must match the session user for PathMap's ownership check
  private final String displayName;
  private final String refreshToken;
  private String accessToken = null;
  private long accessUntil = 0;

  public DropboxProvider(String providerId, String displayName, String refreshToken)
  {
    this.providerId = providerId;
    this.displayName = displayName;
    this.refreshToken = refreshToken;
  }

  // ---------- the app (aether.json) ----------

  private static String setting(String key, String fallback)
  {
    Map<String, Object> config = Aether.getProperty(PROPERTY);
    Object value = config != null ? config.get(key) : null;
    return value instanceof String && !((String) value).trim().isEmpty() ? ((String) value).trim() : fallback;
  }

  public static boolean isConfigured()
  {
    return setting(KEY_APP_KEY, null) != null && setting(KEY_APP_SECRET, null) != null;
  }

  public static String appKey()
  {
    return setting(KEY_APP_KEY, null);
  }

  // The page of Dropbox where the user allows the connection
  public static String authorizeUrl(String redirectUri, String state, String challenge)
  {
    return setting(KEY_AUTHORIZE_URL, DEFAULT_AUTHORIZE_URL) + "?client_id=" + enc(appKey()) + "&response_type=code&token_access_type=offline&state=" + enc(state)
      + "&redirect_uri=" + enc(redirectUri) + "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256";
  }

  // The code Dropbox sent the user back with, turned into tokens: { refresh_token, access_token, expires_in, account_id, ... }
  public static Map<String, Object> exchangeCode(String code, String redirectUri, String verifier) throws Exception
  {
    return token("grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(redirectUri) + "&code_verifier=" + enc(verifier));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> token(String form) throws Exception
  {
    HttpURLConnection conn = open(setting(KEY_API_URL, DEFAULT_API_URL) + "/oauth2/token");
    try
    {
      conn.setRequestMethod("POST");
      conn.setDoOutput(true);
      conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      conn.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString((setting(KEY_APP_KEY, "") + ":" + setting(KEY_APP_SECRET, "")).getBytes(StandardCharsets.UTF_8)));
      try (OutputStream out = conn.getOutputStream())
      {
        out.write(form.getBytes(StandardCharsets.UTF_8));
      }
      int status = conn.getResponseCode();
      String body = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
      if (status >= 400) throw new DropboxException(status, "Dropbox refused the sign-in (HTTP " + status + "): " + brief(body), body);
      return (Map<String, Object>) json.parse(new JSON.ReaderSource(new StringReader(body)));
    }
    finally
    {
      conn.disconnect();
    }
  }

  // The e-mail address of the account a refresh token belongs to, for the list of connected storages
  public String accountEmail() throws Exception
  {
    Object email = rpc("/2/users/get_current_account", null).get("email");
    return email instanceof String ? (String) email : null;
  }

  // ---------- requests ----------

  public static class DropboxException extends Exception
  {
    public final int status;
    public final String body;

    DropboxException(int status, String message, String body)
    {
      super(message);
      this.status = status;
      this.body = body != null ? body : "";
    }

    // Dropbox says what is wrong in "error_summary", e.g. "path/not_found/.."
    boolean is(String summaryPart)
    {
      return status == 409 && body.contains(summaryPart);
    }
  }

  private static HttpURLConnection open(String url) throws Exception
  {
    HttpURLConnection conn = (HttpURLConnection) new URI(url).toURL().openConnection(Proxy.NO_PROXY);
    conn.setInstanceFollowRedirects(false);
    conn.setRequestProperty("User-Agent", "storage-client/1.0");
    conn.setConnectTimeout(CONNECT_MILLIS);
    conn.setReadTimeout(READ_MILLIS);
    return conn;
  }

  private synchronized String access(boolean renew) throws Exception
  {
    if (!renew && accessToken != null && System.currentTimeMillis() < accessUntil) return accessToken;
    if (refreshToken == null || refreshToken.isEmpty()) throw new Exception("Dropbox \"" + displayName + "\" is not connected any more: connect it again in Storage Providers.");
    Map<String, Object> got;
    try
    {
      got = token("grant_type=refresh_token&refresh_token=" + enc(refreshToken));
    }
    catch (DropboxException e)
    {
      if (e.status == 400 || e.status == 401) throw new Exception("Dropbox \"" + displayName + "\" no longer accepts the connection (it was removed at Dropbox, or the app changed): connect it again in Storage Providers.");
      throw e;
    }
    if (!(got.get("access_token") instanceof String)) throw new Exception("Dropbox gave no access token.");
    accessToken = (String) got.get("access_token");
    long seconds = got.get("expires_in") instanceof Number ? ((Number) got.get("expires_in")).longValue() : 3600;
    accessUntil = System.currentTimeMillis() + Math.max(60, seconds - 120) * 1000L;
    return accessToken;
  }

  // A call that takes and gives JSON. An access token that ran out is renewed once; "too many requests" waits once
  @SuppressWarnings("unchecked")
  private Map<String, Object> rpc(String endpoint, Map<String, Object> args) throws Exception
  {
    for (int attempt = 0; ; attempt++)
    {
      HttpURLConnection conn = open(setting(KEY_API_URL, DEFAULT_API_URL) + endpoint);
      try
      {
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "Bearer " + access(false));
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = conn.getOutputStream())
        {
          out.write((args == null ? "null" : json.toJSON(args)).getBytes(StandardCharsets.UTF_8));
        }
        int status = conn.getResponseCode();
        if (attempt == 0 && retry(status, conn)) continue;
        String body = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
        if (status >= 400) throw new DropboxException(status, "Dropbox " + endpoint + " failed (HTTP " + status + "): " + brief(body), body);
        Object parsed = body.trim().isEmpty() ? null : json.parse(new JSON.ReaderSource(new StringReader(body)));
        return parsed instanceof Map ? (Map<String, Object>) parsed : new HashMap<>();
      }
      finally
      {
        conn.disconnect();
      }
    }
  }

  // True when the request is worth one more try: the access token was renewed, or Dropbox asked to wait a moment
  private boolean retry(int status, HttpURLConnection conn) throws Exception
  {
    if (status == 401)
    {
      access(true);
      return true;
    }
    if (status == 429 || status == 503)
    {
      int wait = 1;
      try
      {
        wait = Integer.parseInt(String.valueOf(conn.getHeaderField("Retry-After")).trim());
      }
      catch (NumberFormatException e) {}
      Thread.sleep(Math.min(Math.max(wait, 1), 5) * 1000L);
      return true;
    }
    return false;
  }

  // A call whose arguments travel in a header beside the file's bytes. The header may hold ASCII only
  private static String headerJson(Map<String, Object> args)
  {
    String text = json.toJSON(args);
    StringBuilder sb = new StringBuilder(text.length() + 16);
    for (int i = 0; i < text.length(); i++)
    {
      char c = text.charAt(i);
      if (c < 0x20 || c >= 0x7f) sb.append(String.format("\\u%04x", (int) c));
      else sb.append(c);
    }
    return sb.toString();
  }

  private static String readAll(InputStream in) throws IOException
  {
    if (in == null) return "";
    try (InputStream stream = in)
    {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String brief(String body)
  {
    String text = body == null ? "" : body.trim();
    return text.length() > 300 ? text.substring(0, 300) + "…" : text;
  }

  private static String enc(String value)
  {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  // ---------- paths and entries ----------

  // The Dropbox path of an explorer path: "" for the root, else "/a/b". A ".." part is refused outright
  private static String remote(String path)
  {
    if (path == null) return "";
    // Empty parts and "." (the folder itself) are dropped: Dropbox knows neither
    StringBuilder clean = new StringBuilder();
    for (String part : path.replace('\\', '/').split("/"))
    {
      if ("..".equals(part)) throw new SecurityException("Path traversal not allowed: " + path);
      if (!part.isEmpty() && !".".equals(part)) clean.append('/').append(part);
    }
    return clean.toString();
  }

  private static Map<String, Object> pathArg(String path)
  {
    Map<String, Object> args = new HashMap<>();
    args.put("path", remote(path));
    return args;
  }

  // An entry of Dropbox as the explorer's item. Dropbox gives the path as the user wrote it ("path_display")
  private FileItem toFileItem(Map<String, Object> entry)
  {
    String name = String.valueOf(entry.get("name"));
    String display = entry.get("path_display") instanceof String ? (String) entry.get("path_display") : "/" + name;
    String subPath = display.startsWith("/") ? display.substring(1) : display;
    short type = "folder".equals(entry.get(".tag")) ? FileItem.TYPEDIRECTORY : FileItem.TYPEFILE;
    FileItem item = new FileItem(name, display, subPath, type);
    item.setProviderId(providerId);
    if (entry.get("size") instanceof Number) item.setSize(((Number) entry.get("size")).longValue());
    long modified = modified(entry);
    if (modified > 0) item.setAttribute("lastModified", modified);
    String lower = name.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".java")) item.setMimeType("text/x-java");
    else if (lower.endsWith(".jsp")) item.setMimeType("text/html");
    else if (lower.endsWith(".css")) item.setMimeType("text/css");
    else if (lower.endsWith(".js")) item.setMimeType("application/javascript");
    else if (lower.endsWith(".py")) item.setMimeType("text/x-python");
    else if (lower.endsWith(".sh")) item.setMimeType("application/x-sh");
    else if (lower.endsWith(".txt")) item.setMimeType("text/plain");
    else if (lower.endsWith(".md")) item.setMimeType("text/markdown");
    else if (lower.endsWith(".json")) item.setMimeType("application/json");
    else if (lower.endsWith(".mp4")) item.setMimeType("video/mp4");
    return item;
  }

  private static long modified(Map<String, Object> entry)
  {
    Object when = entry.get("server_modified");
    if (!(when instanceof String)) return 0;
    try
    {
      return Instant.parse((String) when).toEpochMilli();
    }
    catch (Exception e)
    {
      return 0;
    }
  }

  // What Dropbox knows of a path; null when nothing is there
  private Map<String, Object> metadata(String path) throws Exception
  {
    try
    {
      return rpc("/2/files/get_metadata", pathArg(path));
    }
    catch (DropboxException e)
    {
      if (e.is("not_found")) return null;
      throw e;
    }
  }

  // ---------- FileProvider ----------

  @Override
  public String getProviderId() {return providerId;}

  @Override
  public String getScheme() {return "dropbox";}

  @Override
  public String getRootDisplayName() {return displayName;}

  @Override
  public FileItem getFileItem(String path) throws Exception
  {
    if (remote(path).isEmpty()) return new FileItem(displayName, "", "", FileItem.TYPEDIRECTORY);
    Map<String, Object> entry = metadata(path);
    return entry == null ? null : toFileItem(entry);
  }

  @Override
  @SuppressWarnings("unchecked")
  public List<FileItem> listFiles(String path) throws Exception
  {
    List<FileItem> items = new ArrayList<>();
    Map<String, Object> args = pathArg(path);
    args.put("limit", 1000L);
    Map<String, Object> page = rpc("/2/files/list_folder", args);
    while (true)
    {
      if (page.get("entries") instanceof Object[]) for (Object o : (Object[]) page.get("entries")) if (o instanceof Map && !"deleted".equals(((Map<String, Object>) o).get(".tag"))) items.add(toFileItem((Map<String, Object>) o));
      if (!Boolean.TRUE.equals(page.get("has_more")) || !(page.get("cursor") instanceof String)) break;
      Map<String, Object> next = new HashMap<>();
      next.put("cursor", page.get("cursor"));
      page = rpc("/2/files/list_folder/continue", next);
    }
    return items;
  }

  // Dropbox keeps a feed of everything that changes in the account. The position in it is kept between calls:
  // each tick asks only for what came after it, and the explorer lists again the folders in which something changed
  @Override
  @SuppressWarnings("unchecked")
  public Set<String> changedFolders(Set<String> folders, Map<String, Object> state) throws Exception
  {
    Object cursor = state.get("cursor");
    if (!(cursor instanceof String))
    {
      Map<String, Object> args = new HashMap<>();
      args.put("path", "");
      args.put("recursive", Boolean.TRUE);
      args.put("include_deleted", Boolean.TRUE);
      state.put("cursor", rpc("/2/files/list_folder/get_latest_cursor", args).get("cursor"));
      // Nothing is known of the time before: every folder is listed once
      return new HashSet<>(folders);
    }
    Map<String, String> byLower = new HashMap<>();
    for (String folder : folders) byLower.put(remote(folder).toLowerCase(Locale.ROOT), folder);
    Set<String> changed = new HashSet<>();
    try
    {
      for (int page = 0; page < 50; page++)
      {
        Map<String, Object> args = new HashMap<>();
        args.put("cursor", cursor);
        Map<String, Object> got = rpc("/2/files/list_folder/continue", args);
        if (got.get("entries") instanceof Object[]) for (Object o : (Object[]) got.get("entries"))
        {
          if (!(o instanceof Map) || !(((Map<String, Object>) o).get("path_lower") instanceof String)) continue;
          String lower = (String) ((Map<String, Object>) o).get("path_lower");
          int slash = lower.lastIndexOf('/');
          String parent = byLower.get(slash <= 0 ? "" : lower.substring(0, slash));
          if (parent != null) changed.add(parent);
          // A folder that was itself removed or renamed must be seen to be gone
          String self = byLower.get(lower);
          if (self != null) changed.add(self);
        }
        if (got.get("cursor") instanceof String) cursor = got.get("cursor");
        if (!Boolean.TRUE.equals(got.get("has_more"))) break;
      }
      state.put("cursor", cursor);
    }
    catch (DropboxException e)
    {
      // The position is no longer valid (Dropbox says "reset"): start over, list everything once
      if (!e.is("reset")) throw e;
      state.remove("cursor");
      return new HashSet<>(folders);
    }
    return changed;
  }

  @Override
  public boolean exists(String path) throws Exception
  {
    return remote(path).isEmpty() || metadata(path) != null;
  }

  @Override
  public boolean isDirectory(String path) throws Exception
  {
    if (remote(path).isEmpty()) return true;
    Map<String, Object> entry = metadata(path);
    return entry != null && "folder".equals(entry.get(".tag"));
  }

  @Override
  public void createFile(String path) throws Exception
  {
    upload(path, new byte[0], 0);
  }

  @Override
  public void mkdir(String path) throws Exception
  {
    Map<String, Object> args = pathArg(path);
    args.put("autorename", Boolean.FALSE);
    rpc("/2/files/create_folder_v2", args);
  }

  @Override
  public InputStream getInputStream(String path) throws Exception
  {
    return download(path, -1, -1);
  }

  @Override
  public InputStream getInputStream(String path, long offset, long length) throws Exception
  {
    return download(path, offset, length);
  }

  private InputStream download(String path, long offset, long length) throws Exception
  {
    for (int attempt = 0; ; attempt++)
    {
      HttpURLConnection conn = open(setting(KEY_CONTENT_URL, DEFAULT_CONTENT_URL) + "/2/files/download");
      boolean handed = false;
      try
      {
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Authorization", "Bearer " + access(false));
        conn.setRequestProperty("Dropbox-API-Arg", headerJson(pathArg(path)));
        if (offset >= 0) conn.setRequestProperty("Range", "bytes=" + offset + "-" + (length > 0 ? String.valueOf(offset + length - 1) : ""));
        int status = conn.getResponseCode();
        if (attempt == 0 && retry(status, conn)) continue;
        if (status >= 400)
        {
          String body = readAll(conn.getErrorStream());
          if (status == 409 && body.contains("not_found")) throw new java.io.FileNotFoundException("File not found: " + path);
          throw new DropboxException(status, "Dropbox could not send " + path + " (HTTP " + status + "): " + brief(body), body);
        }
        final HttpURLConnection held = conn;
        handed = true;
        // The connection lives as long as the stream is read
        return new java.io.FilterInputStream(conn.getInputStream())
        {
          @Override
          public void close() throws IOException
          {
            try { super.close(); } finally { held.disconnect(); }
          }
        };
      }
      finally
      {
        if (!handed) conn.disconnect();
      }
    }
  }

  @Override
  public String getVersion(String path) throws Exception
  {
    if (remote(path).isEmpty()) return null;
    Map<String, Object> entry = metadata(path);
    return entry == null || !"file".equals(entry.get(".tag")) ? null : String.valueOf(entry.get("rev"));
  }

  // Dropbox takes a file whole: what is written is gathered and sent when the stream is closed
  @Override
  public OutputStream getOutputStream(String path) throws Exception
  {
    remote(path);
    return new ByteArrayOutputStream()
    {
      private boolean closed = false;

      @Override
      public synchronized void write(byte[] b, int off, int len)
      {
        if (count + (long) len > MAX_UPLOAD_BYTES) throw new IllegalStateException("The file is larger than " + (MAX_UPLOAD_BYTES / (1024 * 1024)) + " MB; Dropbox needs its chunked upload for that, which aether does not do yet.");
        super.write(b, off, len);
      }

      @Override
      public void close() throws IOException
      {
        if (closed) return;
        closed = true;
        try
        {
          upload(path, buf, count);
        }
        catch (IOException e)
        {
          throw e;
        }
        catch (Exception e)
        {
          throw new IOException(e.getMessage(), e);
        }
      }
    };
  }

  private void upload(String path, byte[] bytes, int length) throws Exception
  {
    Map<String, Object> args = pathArg(path);
    Map<String, Object> mode = new HashMap<>();
    mode.put(".tag", "overwrite");
    args.put("mode", mode);
    args.put("mute", Boolean.TRUE);
    for (int attempt = 0; ; attempt++)
    {
      HttpURLConnection conn = open(setting(KEY_CONTENT_URL, DEFAULT_CONTENT_URL) + "/2/files/upload");
      try
      {
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setFixedLengthStreamingMode(length);
        conn.setRequestProperty("Authorization", "Bearer " + access(false));
        conn.setRequestProperty("Dropbox-API-Arg", headerJson(args));
        conn.setRequestProperty("Content-Type", "application/octet-stream");
        try (OutputStream out = conn.getOutputStream())
        {
          out.write(bytes, 0, length);
        }
        int status = conn.getResponseCode();
        if (attempt == 0 && retry(status, conn)) continue;
        String body = readAll(status >= 400 ? conn.getErrorStream() : conn.getInputStream());
        if (status >= 400) throw new DropboxException(status, "Dropbox did not take " + path + " (HTTP " + status + "): " + brief(body), body);
        return;
      }
      finally
      {
        conn.disconnect();
      }
    }
  }

  // Dropbox removes a folder with all that is in it. Asked not to (recursive false), a folder that holds something stays
  @Override
  public void delete(String path, boolean recursive) throws Exception
  {
    if (remote(path).isEmpty()) throw new Exception("The root of a Dropbox cannot be deleted.");
    if (!recursive && isDirectory(path) && !listFiles(path).isEmpty()) throw new Exception("The folder is not empty: " + path);
    rpc("/2/files/delete_v2", pathArg(path));
  }

  @Override
  public void rename(String path, String newName) throws Exception
  {
    String from = remote(path);
    if (from.isEmpty()) throw new Exception("The root of a Dropbox cannot be renamed.");
    move(path, from.substring(1, from.lastIndexOf('/') + 1) + newName);
  }

  @Override
  public void move(String src, String dest) throws Exception
  {
    relocate("/2/files/move_v2", src, dest);
  }

  @Override
  public void copy(String src, String dest) throws Exception
  {
    relocate("/2/files/copy_v2", src, dest);
  }

  private void relocate(String endpoint, String src, String dest) throws Exception
  {
    if (remote(src).isEmpty() || remote(dest).isEmpty()) throw new Exception("The root of a Dropbox cannot be moved or copied.");
    Map<String, Object> args = new HashMap<>();
    args.put("from_path", remote(src));
    args.put("to_path", remote(dest));
    args.put("autorename", Boolean.FALSE);
    rpc(endpoint, args);
  }

  @Override
  @SuppressWarnings("unchecked")
  public List<FileItem> search(String query, String rootPath) throws Exception
  {
    List<FileItem> results = new ArrayList<>();
    Map<String, Object> options = new HashMap<>();
    if (!remote(rootPath).isEmpty()) options.put("path", remote(rootPath));
    options.put("max_results", 100L);
    options.put("filename_only", Boolean.TRUE);
    Map<String, Object> args = new HashMap<>();
    args.put("query", query);
    args.put("options", options);
    Map<String, Object> page = rpc("/2/files/search_v2", args);
    while (results.size() < 200)
    {
      if (page.get("matches") instanceof Object[]) for (Object o : (Object[]) page.get("matches"))
      {
        Object wrapped = o instanceof Map ? ((Map<String, Object>) o).get("metadata") : null;
        Object entry = wrapped instanceof Map ? ((Map<String, Object>) wrapped).get("metadata") : null;
        if (entry instanceof Map && !"deleted".equals(((Map<String, Object>) entry).get(".tag"))) results.add(toFileItem((Map<String, Object>) entry));
      }
      if (!Boolean.TRUE.equals(page.get("has_more")) || !(page.get("cursor") instanceof String)) break;
      Map<String, Object> next = new HashMap<>();
      next.put("cursor", page.get("cursor"));
      page = rpc("/2/files/search/continue_v2", next);
    }
    return results;
  }

  @Override
  public Map<String, Object> getAttributes(String path) throws Exception
  {
    Map<String, Object> map = new HashMap<>();
    if (remote(path).isEmpty()) return map;
    Map<String, Object> entry = metadata(path);
    if (entry == null) throw new java.io.FileNotFoundException("File not found: " + path);
    if (entry.get("size") instanceof Number) map.put("size", ((Number) entry.get("size")).longValue());
    long modified = modified(entry);
    if (modified > 0) map.put("lastModified", modified);
    if (entry.get("rev") != null) map.put("rev", entry.get("rev"));
    return map;
  }

  // Dropbox sets a file's time itself
  @Override
  public void setAttribute(String path, String attr, Object value) throws Exception {}

  @Override
  public String getIcon(FileItem item)
  {
    if (item.getType() == FileItem.TYPEVOLUMES) return "/images/folder-remote.svg";
    if (item.getType() == FileItem.TYPEDIRECTORY) return "/images/folder.svg";
    String name = item.getName().toLowerCase(Locale.ROOT);
    if (name.endsWith(".mp4") || name.endsWith(".m4v") || name.endsWith(".mkv") || name.endsWith(".avi")) return "/images/video-x-generic.svg";
    if (ing.aether.tools.ai.MediaWorker.isAudioPath(name)) return "/images/audio-x-generic.svg";
    if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".gif") || name.endsWith(".svg")) return "/images/image-x-generic.svg";
    if (name.endsWith(".zip") || name.endsWith(".tar") || name.endsWith(".gz") || name.endsWith(".7z")) return "/images/package-x-generic.svg";
    return "/images/text-x-generic.svg";
  }

  @Override
  public String getThumbnail(FileItem item) {return null;}

  @Override
  public List<String> getParentIds(String path) throws Exception
  {
    String clean = remote(path);
    if (clean.isEmpty()) return Collections.emptyList();
    List<String> parents = new ArrayList<>();
    String[] segments = clean.substring(1).split("/");
    StringBuilder current = new StringBuilder();
    for (int i = 0; i < segments.length - 1; i++)
    {
      if (current.length() > 0) current.append("/");
      current.append(segments[i]);
      parents.add(current.toString());
    }
    return parents;
  }

  @Override
  public boolean supportsRandomAccess() {return true;}

  @Override
  public boolean supportsSearch() {return true;}

  @Override
  public boolean supportsPermissions() {return false;}

  @Override
  public boolean isReadOnly() {return false;}
}
