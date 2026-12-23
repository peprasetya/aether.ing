package ing.aether.data;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import ing.aether.tools.JSON;

import com.jcraft.jsch.*;

import ing.aether.Aether;
import ing.aether.LocalMode;
import ing.aether.SessionTracker;
import ing.aether.tools.google.Drive;

/**
 * Owns the per-user aether.ing.setting.json stored in the user's own Google Drive.
 * All user-level Aether settings (currently the storage provider list and the SSH key pair)
 * live in that file; the server keeps only an in-memory cache and persists nothing itself.
 */
public class UserSettings
{
  public static final String SETTINGS_FILENAME = "aether.ing.setting.json";
  public static final String KEY_SETTINGS = "aetherSettings";
  public static final String KEY_SETTINGS_FILE_ID = "aetherSettingsFileId";
  private static final String KEY_RETRY_AT = "aetherSettingsRetryAt";
  private static final String PROVIDER_KEY_PREFIX = "SSH ";
  private static final JSON json = new JSON();

  // Idempotent: finds (or creates) the settings file once per cache lifetime and registers its providers.
  // Called on login and on first sight of a session; failures back off for a minute instead of hammering Drive.
  @SuppressWarnings("unchecked")
  public static synchronized void ensureLoaded(String issSubId, String email)
  {
    Map<String, Object> userData = SessionTracker.getUserData(issSubId);
    if (userData == null) return;
    if (userData.containsKey(KEY_SETTINGS))
    {
      registerProviders(issSubId, email);
      return;
    }
    Object retryAt = userData.get(KEY_RETRY_AT);
    if (retryAt instanceof Long && (Long) retryAt > System.currentTimeMillis()) return;

    if (LocalMode.isUser(issSubId))
    {
      loadLocal(userData, issSubId, email);
      return;
    }
    Drive drive = findDrive(issSubId);
    if (drive == null) return;

    try
    {
      String fileId = findLatestSettingsFileId(drive);
      Map<String, Object> settings;
      if (fileId == null)
      {
        settings = new HashMap<>();
        settings.put("providers", new ArrayList<Map<String, Object>>());
        String created = drive.createFileWithContent(SETTINGS_FILENAME, "application/json", "root", json.toJSON(settings).getBytes(StandardCharsets.UTF_8));
        Map<String, Object> createdMap = parse(created);
        fileId = (String) createdMap.get("id");
        if (fileId == null) throw new Exception("Drive did not return an id for the new settings file");
        System.out.println("UserSettings: created " + SETTINGS_FILENAME + " in My Drive for " + email);
      }
      else
      {
        try (InputStream is = drive.download(fileId)) { settings = parse(new String(is.readAllBytes(), StandardCharsets.UTF_8)); }
        normalize(settings);
      }
      userData.put(KEY_SETTINGS, settings);
      userData.put(KEY_SETTINGS_FILE_ID, fileId);
      userData.remove(KEY_RETRY_AT);
      registerProviders(issSubId, email);
    }
    catch (Exception e)
    {
      System.out.println("UserSettings: failed to load " + SETTINGS_FILENAME + " for " + email + ": " + e.getMessage());
      userData.put(KEY_RETRY_AT, System.currentTimeMillis() + 60000L);
    }
  }

  private static void loadLocal(Map<String, Object> userData, String issSubId, String email)
  {
    try
    {
      File file = LocalMode.settingsFile();
      Map<String, Object> settings = file.exists() ? parse(new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)) : new HashMap<>();
      normalize(settings);
      userData.put(KEY_SETTINGS, settings);
      userData.put(KEY_SETTINGS_FILE_ID, "local");
      registerProviders(issSubId, email);
    }
    catch (Exception e)
    {
      // Not replaced by empty settings: the next save would lose what is in the file
      System.out.println("UserSettings: " + LocalMode.settingsFile() + " could not be read: " + e.getMessage());
      userData.put(KEY_RETRY_AT, System.currentTimeMillis() + 60000L);
    }
  }

  // Several copies may exist (manual copies, sync conflicts): always use the most recently modified
  @SuppressWarnings("unchecked")
  private static String findLatestSettingsFileId(Drive drive) throws Exception
  {
    // Only the user's own: anybody can share a file of this name, and it decides about servers, tools and schedules
    String listJson = drive.list("name = '" + SETTINGS_FILENAME + "' and 'me' in owners and trashed = false", null);
    // No answer does not mean "no settings yet": a new, empty file would hide the real one
    if (listJson == null) throw new Exception(drive.getProblem());
    Map<String, Object> res = parse(listJson);
    Object[] files = res.get("files") instanceof Object[] ? (Object[]) res.get("files") : null;
    if (files == null || files.length == 0) return null;
    Map<String, Object> latest = null;
    for (Object f : files)
    {
      Map<String, Object> fm = (Map<String, Object>) f;
      // RFC3339 timestamps compare correctly as plain strings
      if (latest == null || String.valueOf(fm.get("modifiedTime")).compareTo(String.valueOf(latest.get("modifiedTime"))) > 0) latest = fm;
    }
    return (String) latest.get("id");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> getSettings(String issSubId)
  {
    Map<String, Object> userData = SessionTracker.getUserData(issSubId);
    return userData != null ? (Map<String, Object>) userData.get(KEY_SETTINGS) : null;
  }

  public static List<Map<String, Object>> getProviders(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    return settings == null ? new ArrayList<>() : new ArrayList<>(providerList(settings));
  }

  @SuppressWarnings("unchecked")
  public static String getPublicKey(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null || !(settings.get("sshKey") instanceof Map)) return null;
    return (String) ((Map<String, Object>) settings.get("sshKey")).get("publicKey");
  }

  // Generated once, on the first SSH server the user adds; reused for every server afterwards
  @SuppressWarnings("unchecked")
  public static synchronized Map<String, Object> ensureKeyPair(String issSubId) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    Map<String, Object> sshKey = settings.get("sshKey") instanceof Map ? (Map<String, Object>) settings.get("sshKey") : null;
    if (sshKey != null && sshKey.get("privateKey") != null) return sshKey;

    KeyPair kpair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 3072);
    ByteArrayOutputStream prv = new ByteArrayOutputStream();
    kpair.writePrivateKey(prv);
    ByteArrayOutputStream pub = new ByteArrayOutputStream();
    kpair.writePublicKey(pub, "aether-ide");
    kpair.dispose();

    sshKey = new HashMap<>();
    sshKey.put("type", "rsa");
    sshKey.put("privateKey", prv.toString(StandardCharsets.UTF_8));
    sshKey.put("publicKey", pub.toString(StandardCharsets.UTF_8).trim());
    save(issSubId, "sshKey", sshKey);
    return sshKey;
  }

  // oneTimePassword, when given, is used ONLY to install the public key on the server and is never stored
  public static synchronized void addProvider(String issSubId, String email, Map<String, Object> cfg, String oneTimePassword) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    Map<String, Object> sshKey = ensureKeyPair(issSubId);

    if (oneTimePassword != null && !oneTimePassword.isEmpty())
    {
      installPublicKey(cfg, oneTimePassword, (String) sshKey.get("publicKey"));
      verifyKeyAuth(cfg, sshKey);
    }

    List<Map<String, Object>> providers = getProviders(issSubId);
    String name = str(cfg.get("name"));
    for (Map<String, Object> p : providers) if (name.equals(str(p.get("name"))) && "dropbox".equals(str(p.get("type")))) throw new Exception("You already have a Dropbox named \"" + name + "\"; choose another name.");
    providers.removeIf(p -> name.equals(str(p.get("name"))));
    providers.add(cfg);
    save(issSubId, "providers", providers);

    SessionTracker.unregisterProvider(issSubId, providerKey(name));
    registerOne(issSubId, email, cfg, sshKey);
  }

  public static synchronized void removeProvider(String issSubId, String name) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded");
    List<Map<String, Object>> providers = getProviders(issSubId);
    Map<String, Object> found = null;
    for (Map<String, Object> p : providers) if (name.equals(str(p.get("name")))) found = p;
    if (found == null) throw new Exception("Provider not found: " + name);
    providers.remove(found);
    if ("dropbox".equals(str(found.get("type")))) save(issSubId, "providers", providers, SessionTracker.KEY_DROPBOX_TOKENS, name, null);
    else save(issSubId, "providers", providers);
    SessionTracker.unregisterProvider(issSubId, providerKey(found));
  }

  // ---------- MCP servers ({name, url, trusted}); a server's access token is not here but in the .vibed file ----------

  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> getMcpServers(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    List<Map<String, Object>> out = new ArrayList<>();
    if (settings == null) return out;
    Object servers = settings.get("mcpServers");
    Iterable<?> iter = servers instanceof Object[] ? Arrays.asList((Object[]) servers) : servers instanceof Iterable ? (Iterable<?>) servers : null;
    if (iter != null) for (Object o : iter) if (o instanceof Map && ((Map<String, Object>) o).get("name") != null && ((Map<String, Object>) o).get("url") != null) out.add((Map<String, Object>) o);
    return out;
  }

  // token null or empty: the server needs none (one kept from before under this name is dropped)
  public static synchronized void addMcpServer(String issSubId, Map<String, Object> cfg, String token) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    String name = str(cfg.get("name"));
    List<Map<String, Object>> servers = getMcpServers(issSubId);
    servers.removeIf(s -> name.equals(str(s.get("name"))));
    servers.add(cfg);
    save(issSubId, "mcpServers", servers, SessionTracker.KEY_MCP_TOKENS, name, token);
  }

  public static synchronized void removeMcpServer(String issSubId, String name) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded");
    List<Map<String, Object>> servers = getMcpServers(issSubId);
    if (!servers.removeIf(s -> name.equals(str(s.get("name"))))) throw new Exception("MCP server not found: " + name);
    save(issSubId, "mcpServers", servers, SessionTracker.KEY_MCP_TOKENS, name, null);
  }

  public static String getMcpToken(String issSubId, String name)
  {
    return getToken(issSubId, SessionTracker.KEY_MCP_TOKENS, name);
  }

  // A token of the given kind (a key of the .vibed file that holds a map from name to token)
  @SuppressWarnings("unchecked")
  private static String getToken(String issSubId, String kind, String name)
  {
    Map<String, Object> userData = SessionTracker.getUserData(issSubId);
    Object tokens = userData != null ? userData.get(kind) : null;
    Object token = tokens instanceof Map ? ((Map<String, Object>) tokens).get(name) : null;
    return token instanceof String && !((String) token).isEmpty() ? (String) token : null;
  }

  // ---------- Dropbox ({type: "dropbox", name, account}); the refresh token is in the .vibed file ----------

  // After the user allowed the connection at Dropbox (AuthDropboxBean)
  public static synchronized void addDropbox(String issSubId, String email, String name, String account, String refreshToken) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    List<Map<String, Object>> providers = getProviders(issSubId);
    for (Map<String, Object> p : providers) if (name.equals(str(p.get("name"))) && !"dropbox".equals(str(p.get("type")))) throw new Exception("You already have a storage named \"" + name + "\"; choose another name.");
    Map<String, Object> cfg = new HashMap<>();
    cfg.put("type", "dropbox");
    cfg.put("name", name);
    cfg.put("account", account == null ? "" : account);
    providers.removeIf(p -> name.equals(str(p.get("name"))));
    providers.add(cfg);
    save(issSubId, "providers", providers, SessionTracker.KEY_DROPBOX_TOKENS, name, refreshToken);
    SessionTracker.unregisterProvider(issSubId, providerKey(cfg));
    registerOne(issSubId, email, cfg, null);
  }

  // Web Push subscriptions of the user's browsers ({endpoint, p256dh, auth, created}), one per endpoint
  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> getPushSubscriptions(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    List<Map<String, Object>> out = new ArrayList<>();
    if (settings == null) return out;
    Object subs = settings.get("pushSubscriptions");
    Iterable<?> iter = subs instanceof Object[] ? Arrays.asList((Object[]) subs) : subs instanceof Iterable ? (Iterable<?>) subs : null;
    if (iter != null) for (Object o : iter) if (o instanceof Map) out.add((Map<String, Object>) o);
    return out;
  }

  public static synchronized void addPushSubscription(String issSubId, Map<String, Object> sub) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    List<Map<String, Object>> subs = getPushSubscriptions(issSubId);
    subs.removeIf(s -> String.valueOf(s.get("endpoint")).equals(String.valueOf(sub.get("endpoint"))));
    subs.add(sub);
    save(issSubId, "pushSubscriptions", subs);
  }

  public static synchronized void removePushSubscription(String issSubId, String endpoint)
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) return;
    List<Map<String, Object>> subs = getPushSubscriptions(issSubId);
    if (!subs.removeIf(s -> String.valueOf(s.get("endpoint")).equals(endpoint))) return;
    settings.put("pushSubscriptions", subs);
    try { save(issSubId, "pushSubscriptions", subs); } catch (Exception e) { System.out.println("UserSettings: push subscription removal not saved: " + e.getMessage()); }
  }

  // Whether the settings could be read; before that every list here is empty
  public static boolean isLoaded(String issSubId)
  {
    return getSettings(issSubId) != null;
  }

  // AI runs that start by themselves (see Scheduler): {id, name, prompt, agent, model, thinking, workingDir, days, time,
  // zone, edits, enabled, server, last, lastRun}. These are copies: a change counts with saveSchedules
  @SuppressWarnings("unchecked")
  public static List<Map<String, Object>> getSchedules(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    List<Map<String, Object>> out = new ArrayList<>();
    if (settings == null) return out;
    Object kept = settings.get("schedules");
    Iterable<?> iter = kept instanceof Object[] ? Arrays.asList((Object[]) kept) : kept instanceof Iterable ? (Iterable<?>) kept : null;
    if (iter != null) for (Object o : iter) if (o instanceof Map && ((Map<String, Object>) o).get("id") != null) out.add(new HashMap<>((Map<String, Object>) o));
    return out;
  }

  public static synchronized void saveSchedules(String issSubId, List<Map<String, Object>> schedules) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    save(issSubId, "schedules", new ArrayList<>(schedules));
  }

  public static synchronized void noteScheduleRun(String issSubId, String id, String runId)
  {
    List<Map<String, Object>> all = getSchedules(issSubId);
    for (Map<String, Object> s : all) if (id.equals(s.get("id")))
    {
      s.put("last", System.currentTimeMillis());
      s.put("lastRun", runId);
    }
    try { saveSchedules(issSubId, all); } catch (Exception e) { System.out.println("UserSettings: last run of a schedule not saved: " + e.getMessage()); }
  }

  // Names of the voices this user added to the shared voice library: they may delete those again
  public static List<String> getVoices(String issSubId)
  {
    Map<String, Object> settings = getSettings(issSubId);
    List<String> out = new ArrayList<>();
    if (settings == null) return out;
    Object voices = settings.get("voices");
    Iterable<?> iter = voices instanceof Object[] ? Arrays.asList((Object[]) voices) : voices instanceof Iterable ? (Iterable<?>) voices : null;
    if (iter != null) for (Object o : iter) if (o != null) out.add(o.toString());
    return out;
  }

  public static synchronized void addVoice(String issSubId, String voice) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("User settings not loaded (is Google Drive reachable?)");
    List<String> voices = getVoices(issSubId);
    if (voices.contains(voice)) return;
    voices.add(voice);
    // The voice is in the library already: it is theirs to delete, also while this is not stored
    settings.put("voices", voices);
    save(issSubId, "voices", voices);
  }

  public static synchronized void removeVoice(String issSubId, String voice)
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) return;
    List<String> voices = getVoices(issSubId);
    if (!voices.remove(voice)) return;
    settings.put("voices", voices);
    try { save(issSubId, "voices", voices); } catch (Exception e) { System.out.println("UserSettings: voice removal not saved: " + e.getMessage()); }
  }

  // A change counts when it is stored. Otherwise the settings are what they were, and the exception says why. What has
  // happened already in any case (a voice in the library, a browser that is gone) the caller has put there before
  private static void save(String issSubId, String key, Object value) throws Exception
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null) throw new Exception("Settings not loaded");
    Map<String, Object> next = new HashMap<>(settings);
    next.put(key, value);
    store(issSubId, next);
    settings.put(key, value);
  }

  // The same for an entry with an access token of its own (null or empty: it has none). That lies in the .vibed file, under
  // the kind and the entry's name. Both are stored, or everything is what it was. The token goes first: one that nothing
  // belongs to does no harm if the server stops in between, but an entry without its token does not work
  @SuppressWarnings("unchecked")
  private static void save(String issSubId, String key, Object value, String kind, String name, String token) throws Exception
  {
    Map<String, Object> userData = SessionTracker.getUserData(issSubId);
    if (userData == null) throw new Exception("No user data cache");
    Map<String, Object> tokens = userData.get(kind) instanceof Map ? new HashMap<>((Map<String, Object>) userData.get(kind)) : new HashMap<>();
    boolean changed = token == null || token.isEmpty() ? tokens.remove(name) != null : !token.equals(tokens.put(name, token));
    if (changed) SessionTracker.saveUserJsonData(issSubId, userData, kind, tokens);
    try { save(issSubId, key, value); }
    catch (Exception e)
    {
      // It could be written a moment ago. If it cannot now, the log has it, and it is written again when the login ends
      if (changed) try { SessionTracker.saveUserJsonData(issSubId, userData); } catch (IOException again) {}
      throw e;
    }
    if (changed) userData.put(kind, tokens);
  }

  private static void store(String issSubId, Map<String, Object> settings) throws Exception
  {
    Map<String, Object> userData = SessionTracker.getUserData(issSubId);
    if (userData == null) throw new Exception("No user data cache");
    String fileId = (String) userData.get(KEY_SETTINGS_FILE_ID);
    if (fileId == null) throw new Exception("Settings not loaded");
    if (LocalMode.isUser(issSubId))
    {
      File file = LocalMode.settingsFile();
      try { ing.aether.tools.VibedCrypto.atomicWrite(file, json.toJSON(settings).getBytes(StandardCharsets.UTF_8)); }
      catch (IOException e) { throw new IOException(SETTINGS_FILENAME + " cannot be written (" + Aether.reason(e) + ")", e); }
      // For its owner's eyes: it can hold the SSH key
      file.setReadable(false, false);
      file.setReadable(true, true);
      return;
    }
    Drive drive = findDrive(issSubId);
    if (drive == null) throw new Exception("Google Drive provider not available");
    if (drive.upload(fileId, json.toJSON(settings).getBytes(StandardCharsets.UTF_8), "application/json") == null) throw new Exception("The settings could not be stored" + (drive.getProblem() == null ? "" : ". " + drive.getProblem()));
  }

  @SuppressWarnings("unchecked")
  private static void registerProviders(String issSubId, String email)
  {
    Map<String, Object> settings = getSettings(issSubId);
    if (settings == null || email == null) return;
    Map<String, Object> sshKey = settings.get("sshKey") instanceof Map ? (Map<String, Object>) settings.get("sshKey") : null;
    for (Map<String, Object> cfg : providerList(settings))
    {
      try { registerOne(issSubId, email, cfg, sshKey); }
      catch (Exception e) { System.out.println("UserSettings: failed to register provider " + cfg.get("name") + ": " + e.getMessage()); }
    }
  }

  private static void registerOne(String issSubId, String email, Map<String, Object> cfg, Map<String, Object> sshKey) throws Exception
  {
    String type = str(cfg.get("type"));
    String key = providerKey(cfg);
    if ("dropbox".equals(type))
    {
      if (SessionTracker.getProvider(issSubId, key) != null) return;
      String refreshToken = getToken(issSubId, SessionTracker.KEY_DROPBOX_TOKENS, str(cfg.get("name")));
      // Without a token (the .vibed file was lost) the entry stays in the list and says it must be connected again
      if (refreshToken == null || !DropboxProvider.isConfigured()) return;
      SessionTracker.registerProvider(issSubId, key, new DropboxProvider(email, key, refreshToken));
      return;
    }
    if (!"ssh".equals(type)) return; // future types: gdrive, pcloud, s3, onedrive, jdbc, vnc, ...
    if (sshKey == null || sshKey.get("privateKey") == null) return;
    if (SessionTracker.getProvider(issSubId, key) != null) return;
    SshFileProvider provider = new SshFileProvider(email, key, key, str(cfg.get("host")), port(cfg), str(cfg.get("user")), (String) sshKey.get("privateKey"), (String) sshKey.get("publicKey"), str(cfg.get("root")));
    SessionTracker.registerProvider(issSubId, key, provider);
  }

  // Appends the public key to ~/.ssh/authorized_keys over a one-time password login
  private static void installPublicKey(Map<String, Object> cfg, String password, String publicKey) throws Exception
  {
    JSch jsch = new JSch();
    String user = str(cfg.get("user"));
    String host = str(cfg.get("host"));
    Session s = jsch.getSession(user, host, port(cfg));
    s.setPassword(password);
    s.setConfig("StrictHostKeyChecking", "no");
    try
    {
      try { s.connect(15000); }
      catch (JSchException e)
      {
        throw new Exception("SSH password login as " + user + "@" + host + " failed (" + e.getMessage() + "). Many servers forbid password login — Ubuntu forbids it for root by default. Use a different user, or leave the password empty and install the public key manually.");
      }
      String key = publicKey.trim().replace("'", "");
      String cmd = "mkdir -p ~/.ssh; chmod 700 ~/.ssh; touch ~/.ssh/authorized_keys; grep -qF '" + key + "' ~/.ssh/authorized_keys || echo '" + key + "' >> ~/.ssh/authorized_keys; chmod 600 ~/.ssh/authorized_keys";
      ChannelExec ch = (ChannelExec) s.openChannel("exec");
      ch.setCommand(cmd);
      InputStream out = ch.getInputStream();
      ch.connect(10000);
      out.readAllBytes(); // drains until the remote command finishes
      while (!ch.isClosed()) Thread.sleep(50);
      int status = ch.getExitStatus();
      ch.disconnect();
      if (status != 0) throw new Exception("Key installation command exited with status " + status);
    }
    finally { s.disconnect(); }
  }

  private static void verifyKeyAuth(Map<String, Object> cfg, Map<String, Object> sshKey) throws Exception
  {
    JSch jsch = new JSch();
    jsch.addIdentity("aether", ((String) sshKey.get("privateKey")).getBytes(StandardCharsets.UTF_8), ((String) sshKey.get("publicKey")).getBytes(StandardCharsets.UTF_8), null);
    Session s = jsch.getSession(str(cfg.get("user")), str(cfg.get("host")), port(cfg));
    s.setConfig("StrictHostKeyChecking", "no");
    s.setConfig("PreferredAuthentications", "publickey");
    try { s.connect(15000); }
    catch (Exception e) { throw new Exception("Public key was installed but key login failed: " + e.getMessage()); }
    finally { s.disconnect(); }
  }

  private static Drive findDrive(String issSubId)
  {
    for (String name : SessionTracker.getProviderNames(issSubId))
    {
      Object p = SessionTracker.getProvider(issSubId, name);
      if (p instanceof GoogleDriveProvider) return ((GoogleDriveProvider) p).getDrive();
    }
    return null;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> providerList(Map<String, Object> settings)
  {
    if (!(settings.get("providers") instanceof List)) normalize(settings);
    return (List<Map<String, Object>>) settings.get("providers");
  }

  // Jetty JSON parses arrays as Object[]; keep providers as a mutable List internally
  @SuppressWarnings("unchecked")
  private static void normalize(Map<String, Object> settings)
  {
    Object provs = settings.get("providers");
    List<Map<String, Object>> list = new ArrayList<>();
    if (provs instanceof Object[]) { for (Object o : (Object[]) provs) if (o instanceof Map) list.add((Map<String, Object>) o); }
    else if (provs instanceof List) { for (Object o : (List<?>) provs) if (o instanceof Map) list.add((Map<String, Object>) o); }
    settings.put("providers", list);
  }

  // Registry key doubles as the URL library segment, so it must not contain '/'
  private static String providerKey(String name)
  {
    return PROVIDER_KEY_PREFIX + (name == null ? "server" : name.replace("/", "-"));
  }

  // The same for a settings entry of any type: "SSH name", "Dropbox name"
  private static String providerKey(Map<String, Object> cfg)
  {
    String name = str(cfg.get("name"));
    return "dropbox".equals(str(cfg.get("type"))) ? "Dropbox " + (name == null ? "account" : name.replace("/", "-")) : providerKey(name);
  }

  public static boolean hasDropboxToken(String issSubId, String name)
  {
    return getToken(issSubId, SessionTracker.KEY_DROPBOX_TOKENS, name) != null;
  }

  private static String str(Object o)
  {
    return o == null ? null : String.valueOf(o);
  }

  private static int port(Map<String, Object> cfg)
  {
    Object p = cfg.get("port");
    if (p instanceof Number) return ((Number) p).intValue();
    try { if (p instanceof String) return Integer.parseInt((String) p); } catch (Exception e) {}
    return 22;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> parse(String jsonStr) throws Exception
  {
    if (jsonStr == null || jsonStr.trim().isEmpty()) return new HashMap<>();
    return (Map<String, Object>) json.parse(new JSON.ReaderSource(new StringReader(jsonStr)));
  }
}
