package ing.aether;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.InvalidKeySpecException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.*;
import javax.crypto.spec.*;

import ing.aether.tools.JSON;

import ing.aether.web.WebSession;

// The users behind the sessions: who has how many sessions open, their cached data and storage providers, and the
// encrypted .vibed files that keep their tokens. SessionStore tells it when a session starts and ends
public class SessionTracker
{
  private static final String PropEncryption="KeySet";
  private static final String PROP_MASTER_KEY_HEX="KeyID";
  private static final String PROP_FILENAME_SALT="NameID";
  private static final String USER_DATA_FILE_EXTENSION=".vibed";
  private static final int GCM_IV_LENGTH=12; // 96 bits
  private static final int GCM_TAG_LENGTH=16; // 128 bits, in bytes
  private static final String ENCRYPTION_ALGORITHM="AES/GCM/NoPadding";
  private static final int KEY_LENGTH_BITS=256; // AES-256
  private static final int PBKDF2_ITERATIONS=65536; // Number of iterations for PBKDF2
  private static final int PBKDF2_SALT_LENGTH=16; // 16 bytes for PBKDF2 salt
  
  public static final String KEY_ACCESS_TOKEN = "accessToken";
  public static final String KEY_REFRESH_TOKEN = "refreshToken";
  // Access tokens of the user's MCP servers, by server name: tokens too, so kept in the same encrypted file
  public static final String KEY_MCP_TOKENS = "mcpTokens";
  // Refresh tokens of the user's connected Dropbox accounts, by provider name
  public static final String KEY_DROPBOX_TOKENS = "dropboxTokens";
  public static final String KEY_PROVIDERS = "providers";
  // In memory only: when Google is asked again, after it did not answer
  private static final String KEY_DRIVE_RETRY_AT = "driveRetryAt";
  // In memory only: the file with the tokens is there, but could not be read. When it is tried again
  private static final String KEY_UNREAD = "tokensNotRead";
  private static final long UNREAD_RETRY_MILLIS = 60000;
  private static final long DRIVE_RETRY_MILLIS = 5000L;
  

  private static final ConcurrentHashMap<String,WebSession> sessionMap=new ConcurrentHashMap<>();
  private static final ConcurrentHashMap<String, Map<String, Object>> jsonMap=new ConcurrentHashMap<>();
  private static final ConcurrentHashMap<String, Integer> issSubIdSessions = new ConcurrentHashMap<>();
  // Session ids already counted into issSubIdSessions; sessions are created before login, so counting must happen on first sight of the account id
  private static final Set<String> countedSessions = ConcurrentHashMap.newKeySet();
  private static final JSON json = new JSON();
    
  private static SecretKey serverMasterKey;
  private static String serverSecretSaltForFilenames;


  public static void sessionCreated(WebSession session)
  {
    sessionMap.put(session.getId(),session);
    System.out.println("Session Created: "+session.getId().substring(0,8)+"…");
  }

  public static void sessionDestroyed(WebSession sessionBeingDestroyed)
  {
    String sessionId=sessionBeingDestroyed.getId();
    sessionMap.remove(sessionId);

    if (!countedSessions.remove(sessionId))return;
    String issSubId=(String)sessionBeingDestroyed.getAttribute(Aether.SessionAccountID);
    if (issSubId==null)return;
    issSubIdSessions.compute(issSubId,(key,count) ->
    {
      if (count==null||count<=1)
      {
        Map<String, Object> userData=jsonMap.remove(issSubId);
        if (userData!=null)keepUserJsonData(issSubId,userData);
        return null;
      }else return count-1;
    });
  }
  
  public static void sessionCheck(WebSession session)
  {
    // A message that arrives while somebody signs out would bring their data back into memory, for good
    if (session == null || ing.aether.web.SessionStore.ended(session)) return;
    try { session.setMaxInactiveInterval(session.getMaxInactiveInterval()); } catch (Exception e) { return; }

    String sessionId = session.getId();
    if (!sessionMap.containsKey(sessionId))
    {
      sessionMap.put(sessionId, session);
      System.out.println("Session Tracked: " + sessionId.substring(0, Math.min(8, sessionId.length())) + "…");
    }
    String issSubId = (String) session.getAttribute(Aether.SessionAccountID);
    if (issSubId == null) return;
    if (countedSessions.add(sessionId)) issSubIdSessions.merge(issSubId, 1, Integer::sum);

    boolean first = !jsonMap.containsKey(issSubId);
    if (first)
    {
      jsonMap.put(issSubId, loadUserJsonData(issSubId));
      LocalMode.registerStorage(issSubId);
    }
    if (!first) readAgain(issSubId);
    if (!connectDrive(issSubId, (String) session.getAttribute(Aether.SessionEmail)) && !first) return;
    // User settings live in the user's own Drive (aether.ing.setting.json); load them and register their providers
    ing.aether.data.UserSettings.ensureLoaded(issSubId, (String) session.getAttribute(Aether.SessionEmail));
    if (ing.aether.data.UserSettings.isLoaded(issSubId)) ing.aether.tools.ai.run.Scheduler.sync(issSubId, (String) session.getAttribute(Aether.SessionEmail), (String) session.getAttribute(Aether.SessionLoginProvider));
  }

  // Whether the account's permission for its Drive is stored here, but Google did not answer when it was to be used
  public static boolean isDriveSilent(String issSubId, String email)
  {
    Map<String, Object> userData = getUserData(issSubId);
    return userData != null && email != null && userData.get(KEY_REFRESH_TOKEN) != null && !hasGoogleDrive(issSubId, email);
  }

  // Whether the Drive was connected just now. When Google does not answer, one of the next requests tries it again. One at
  // a time: each may have to wait long
  private static boolean connectDrive(String issSubId, String email)
  {
    if (!isDriveSilent(issSubId, email)) return false;
    Map<String, Object> userData = getUserData(issSubId);
    if (userData == null) return false;
    synchronized (userData)
    {
      Object at = userData.get(KEY_DRIVE_RETRY_AT);
      if (at instanceof Long && (Long) at > System.currentTimeMillis()) return false;
      userData.put(KEY_DRIVE_RETRY_AT, Long.MAX_VALUE);
    }
    try { return registerGoogleProvider(issSubId, email, (String) userData.get(KEY_REFRESH_TOKEN)); }
    finally { userData.put(KEY_DRIVE_RETRY_AT, System.currentTimeMillis() + DRIVE_RETRY_MILLIS); }
  }

  public static boolean registerGoogleProvider(String issSubId, String email, String refreshToken)
  {
    Object[] auths = Aether.getProperties("Authentication");
    String clientId = null;
    String clientSecret = null;
    if (auths != null) for (Object obj : auths)
    {
      Map<String, Object> auth = (Map<String, Object>) obj;
      if ("G".equals(auth.get("Provider")))
      {
        clientId = (String) auth.get("ClientId");
        clientSecret = (String) auth.get("Secret");
        break;
      }
    }

    if (clientId == null || clientSecret == null) return false;

    String providerKey = "Google Drive " + email;
    if (getProvider(issSubId, providerKey) != null) return true;

    ing.aether.tools.google.Token token = new ing.aether.tools.google.Token(clientId, clientSecret, refreshToken);
    // The constructor already performed the refresh round trip, so this costs no extra
    // call: no access token means the stored refresh token was revoked or lost its grant,
    // or that Google did not answer. Then the permission stays: only its owner can give it again
    if (!token.hasAccessToken() && !token.isRefused())
    {
      System.out.println("WARN: Google did not answer for " + email + "; the Drive permission is kept and tried again");
      return false;
    }
    if (!token.hasAccessToken())
    {
      System.out.println("WARN: Google refresh token unusable for " + email + "; Drive authorization needed");
      Map<String, Object> userData = jsonMap.get(issSubId);
      if (userData != null) userData.remove(KEY_REFRESH_TOKEN);
      return false;
    }

    ing.aether.tools.google.Drive drive = new ing.aether.tools.google.Drive(token);
    registerProvider(issSubId, providerKey, new ing.aether.data.GoogleDriveProvider(email, providerKey, drive, "Google Drive " + email));
    return true;
  }

  // Whether this account currently holds a working Google Drive grant
  public static boolean hasGoogleDrive(String issSubId, String email)
  {
    if (issSubId == null || email == null) return false;
    return getProvider(issSubId, "Google Drive " + email) != null;
  }

  @SuppressWarnings("unchecked")
  public static void registerProvider(String issSubId, String name, Object provider) 
  {
    if (issSubId == null) return;
    Map<String, Object> userData = jsonMap.get(issSubId);
    if (userData == null) return;
    
    Map<String, Object> providers = (Map<String, Object>) userData.get(KEY_PROVIDERS);
    if (providers == null) 
    {
      providers = new ConcurrentHashMap<>();
      userData.put(KEY_PROVIDERS, providers);
    }
    providers.put(name, provider);
  }

  @SuppressWarnings("unchecked")
  public static Object getProvider(String issSubId, String name) 
  {
    if (issSubId == null) return null;
    Map<String, Object> userData = jsonMap.get(issSubId);
    if (userData == null) return null;
    
    Map<String, Object> providers = (Map<String, Object>) userData.get(KEY_PROVIDERS);
    return (providers != null) ? providers.get(name) : null;
  }

  @SuppressWarnings("unchecked")
  public static Set<String> getProviderNames(String issSubId) 
  {
    if (issSubId == null) return Collections.emptySet();
    Map<String, Object> userData = jsonMap.get(issSubId);
    if (userData == null) return Collections.emptySet();
    
    Map<String, Object> providers = (Map<String, Object>) userData.get(KEY_PROVIDERS);
    return (providers != null) ? providers.keySet() : Collections.emptySet();
  }

  @SuppressWarnings("unchecked")
  public static void unregisterProvider(String issSubId, String name)
  {
    if (issSubId == null) return;
    Map<String, Object> userData = jsonMap.get(issSubId);
    if (userData == null) return;
    Map<String, Object> providers = (Map<String, Object>) userData.get(KEY_PROVIDERS);
    Object gone = providers != null ? providers.remove(name) : null;
    if (gone instanceof ing.aether.data.FileProvider) ((ing.aether.data.FileProvider) gone).close();
  }

  public static void clearProviders(String issSubId)
  {
    if (issSubId == null) return;
    Map<String, Object> userData = jsonMap.get(issSubId);
    if (userData != null) userData.remove(KEY_PROVIDERS);
  }

  // In-memory user cache accessor for UserSettings; nothing here is persisted except the auth tokens
  public static Map<String, Object> getUserData(String issSubId)
  {
    return issSubId != null ? jsonMap.get(issSubId) : null;
  }

  public static WebSession getSessionById(String sessionId)
  {
    WebSession s=sessionMap.get(sessionId);
    if (s!=null)return s;
    // Agent runs carry their own detached session whose id is the run id (see RunSession)
    return ing.aether.tools.ai.run.RunManager.getRunSession(sessionId);
  }

  // A running agent holds a reference like a browser session does, so logging out on the last
  // device does not drop the user's providers from under a background run
  public static void pinUser(String issSubId)
  {
    if (issSubId==null)return;
    issSubIdSessions.merge(issSubId,1,Integer::sum);
  }

  public static void unpinUser(String issSubId)
  {
    if (issSubId==null)return;
    issSubIdSessions.compute(issSubId,(key,count) ->
    {
      if (count==null||count<=1)
      {
        Map<String, Object> userData=jsonMap.remove(issSubId);
        if (userData!=null)keepUserJsonData(issSubId,userData);
        return null;
      }else return count-1;
    });
  }

  // Every live browser session of one account (desktop, phone, ...)
  public static List<WebSession> sessionsOf(String issSubId)
  {
    List<WebSession> result=new ArrayList<>();
    if (issSubId==null)return result;
    for (WebSession s:sessionMap.values())
    {
      try
      {
        if (issSubId.equals(s.getAttribute(Aether.SessionAccountID)))result.add(s);
      }catch (IllegalStateException e){} // invalidated between listing and reading
    }
    return result;
  }
  
  public static Map<String, Object> getSessionData(WebSession session)
  {
    String issSubId=(String) session.getAttribute(Aether.SessionAccountID);
    if (issSubId==null)return new HashMap<>();
    
    Map<String, Object> data=jsonMap.get(issSubId);
    if (data!=null)return data;
    data=loadUserJsonData(issSubId);
    jsonMap.put(issSubId,data);
    return data;
  }
  
  public static void setSessionData(WebSession session,Map<String, Object> data)
  {
    String issSubId=(String) session.getAttribute(Aether.SessionAccountID);
    if (issSubId==null)return;
    jsonMap.put(issSubId,data);
  }


  public static void listSessions()
  {
    System.out.println("Active Sessions:");
    sessionMap.forEach((id,session)->System.out.println("Session ID: "+id+", Created: "+session.getCreationTime()));
    System.out.println("User Cache:");
    jsonMap.forEach((issSubId,data)->System.out.println("User: "+issSubId+" (Sessions: "+issSubIdSessions.getOrDefault(issSubId,0)+"), Data Size: "+data.size()+" keys."));
  }

  public static int getActiveSessionCount()
  {
    return sessionMap.size();
  }
  
  public static void init()
  {
    Aether.reloadProperty();
    Map<String, Object> encryption=Aether.getProperty(PropEncryption);
    if (encryption == null)encryption = new HashMap<>();

    String masterKeyHex = (String)encryption.get(PROP_MASTER_KEY_HEX);
    String filenameSalt = (String)encryption.get(PROP_FILENAME_SALT);
    
    boolean saveProp=false;
    SecureRandom secureRandom = new SecureRandom();
    if (masterKeyHex == null || masterKeyHex.isEmpty())
    {
      byte[] masterKeyBytes = new byte[KEY_LENGTH_BITS / 8]; // 32 bytes for AES-256
      secureRandom.nextBytes(masterKeyBytes);
      masterKeyHex = byteArrayToHexString(masterKeyBytes);
      encryption.put(PROP_MASTER_KEY_HEX, masterKeyHex);
      saveProp=true;
    }
    if (filenameSalt == null || filenameSalt.isEmpty())
    {
      byte[] filenameSaltBytes = new byte[16]; // 16 bytes for a good salt (32 hex characters)
      secureRandom.nextBytes(filenameSaltBytes);
      filenameSalt = byteArrayToHexString(filenameSaltBytes);
      encryption.put(PROP_FILENAME_SALT, filenameSalt);
      saveProp=true;
    }
    if (saveProp)Aether.setProperty(PropEncryption,encryption);


    try
    {
      byte[] masterKeyBytes=hexStringToByteArray(masterKeyHex);
      if (masterKeyBytes.length*8!=KEY_LENGTH_BITS)  throw new IllegalArgumentException("Master key (from hex) must be "+KEY_LENGTH_BITS+"-bit long.");
      serverMasterKey=new SecretKeySpec(masterKeyBytes,"AES");
      serverSecretSaltForFilenames=filenameSalt;
      ing.aether.tools.VibedCrypto.init(serverMasterKey,serverSecretSaltForFilenames);
    }catch (IllegalArgumentException e)
    {
      System.err.println("FATAL ERROR: Failed to initialize secure data management components. User data cannot be secured.");
      e.printStackTrace(System.out);
    }

    System.out.println("Context Initialized.");
  }
    
    
   public static void shutdown()
  {
    System.out.println("Application stopped. Cleaning up.");
    // Park live agent runs first: they flush their logs and release their user pins
    ing.aether.tools.ai.run.RunManager.shutdown();
    ing.aether.data.TreeWatcher.shutdown();
    ing.aether.data.SshFileProvider.shutdown();
    for (Map.Entry<String,Map<String, Object>> entry:jsonMap.entrySet())
    {
      String issSubId=entry.getKey();
      Map<String, Object> userData=entry.getValue();
      if (userData==null)continue;
      keepUserJsonData(issSubId,userData);
    }
    sessionMap.clear();
    jsonMap.clear();
    issSubIdSessions.clear();
  }
   
   private static String byteArrayToHexString(byte[] bytes)
   {
     StringBuilder sb=new StringBuilder();
     for (byte b:bytes)
     {
       sb.append(String.format("%02x",b));
     }
     return sb.toString();
   }

   private static byte[] hexStringToByteArray(String hexString)
   {
     int len=hexString.length();
     byte[] data=new byte[len/2];
     for (int i=0;i<len;i+=2)
     {
       data[i/2]=(byte)((Character.digit(hexString.charAt(i),16)<<4)+Character.digit(hexString.charAt(i+1),16));
     }
     return data;
   }
   
   private static String getFilenameForUser(String issSubId) throws NoSuchAlgorithmException
   {
     MessageDigest digest=MessageDigest.getInstance("SHA-256");
     // Combine iss+sub ID with a server-side secret salt before hashing
     byte[] hashedBytes=digest.digest((issSubId+serverSecretSaltForFilenames).getBytes(StandardCharsets.UTF_8));
     return byteArrayToHexString(hashedBytes);
   }

   private static SecretKey deriveUserKey(String issSubId,byte[] salt) throws NoSuchAlgorithmException,InvalidKeySpecException
   {
     SecretKeyFactory factory=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
     // Use the serverMasterKey's encoded form as the password for PBKDF2
     PBEKeySpec spec=new PBEKeySpec(Base64.getEncoder().encodeToString(serverMasterKey.getEncoded()).toCharArray(),salt,PBKDF2_ITERATIONS,KEY_LENGTH_BITS);
     SecretKey tmp=factory.generateSecret(spec);
     return new SecretKeySpec(tmp.getEncoded(),"AES");
   }

   // When somebody leaves or the server stops, nobody is there to be told: that it failed stands in the log
   private static void keepUserJsonData(String issSubId,Map<String, Object> jsonObject)
   {
     // Nothing is known of what the file holds: it stays
     if (jsonObject.containsKey(KEY_UNREAD)&&!recover(issSubId,jsonObject))return;
     try {saveUserJsonData(issSubId,jsonObject);}catch (IOException e){}
   }

   private static void readAgain(String issSubId)
   {
     Map<String, Object> userData=jsonMap.get(issSubId);
     Object at=userData==null?null:userData.get(KEY_UNREAD);
     if (!(at instanceof Long)||(Long)at>System.currentTimeMillis())return;
     userData.put(KEY_UNREAD,System.currentTimeMillis()+UNREAD_RETRY_MILLIS);
     recover(issSubId,userData);
   }

   // Whether the tokens that could not be read before are there now. What was given meanwhile stays
   @SuppressWarnings("unchecked")
   private static boolean recover(String issSubId,Map<String, Object> userData)
   {
     Map<String, Object> stored=loadUserJsonData(issSubId);
     if (stored.containsKey(KEY_UNREAD))return false;
     userData.remove(KEY_UNREAD);
     for (Map.Entry<String, Object> e:stored.entrySet())
     {
       if (userData.get(e.getKey()) instanceof Map&&e.getValue() instanceof Map)
       {
         Map<String, Object> both=new HashMap<>((Map<String, Object>)e.getValue());
         both.putAll((Map<String, Object>)userData.get(e.getKey()));
         userData.put(e.getKey(),both);
       }else userData.putIfAbsent(e.getKey(),e.getValue());
     }
     return true;
   }

   // Before new tokens are stored where some lie that cannot be read: a file that is damaged for good is put aside, one
   // that only cannot be opened now is no reason to lose it
   private static void beforeStoring(String issSubId,Map<String, Object> userData) throws IOException
   {
     if (!userData.containsKey(KEY_UNREAD)||recover(issSubId,userData))return;
     try
     {
       File file=new File(getFilenameForUser(issSubId)+USER_DATA_FILE_EXTENSION);
       java.nio.file.Files.readAllBytes(file.toPath());
       java.nio.file.Files.move(file.toPath(),new File(file.getName()+".damaged").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
       System.out.println("WARN: a file with access tokens is damaged and was put aside as "+file.getName().substring(0,8)+"….damaged");
       userData.remove(KEY_UNREAD);
     }catch (NoSuchAlgorithmException|IOException e)
     {
       throw new IOException("the server cannot read the file with the access tokens ("+(e instanceof IOException?Aether.reason((IOException)e):e.getMessage())+")",e);
     }
   }

   // The file as it is with these tokens of one kind (mcpTokens, dropboxTokens). The ones in use stay what they are
   public static void saveUserJsonData(String issSubId,Map<String, Object> jsonObject,String kind,Map<String, Object> tokens) throws IOException
   {
     beforeStoring(issSubId,jsonObject);
     Map<String, Object> next=new HashMap<>();
     for (String key:new String[]{KEY_ACCESS_TOKEN,KEY_REFRESH_TOKEN,KEY_MCP_TOKENS,KEY_DROPBOX_TOKENS}) if (jsonObject.get(key)!=null) next.put(key,jsonObject.get(key));
     next.put(kind,tokens);
     saveUserJsonData(issSubId,next);
   }

   // Tokens that are not stored are gone after the server's next start: then it throws, with the reason in words
   public static void saveUserJsonData(String issSubId,Map<String, Object> jsonObject) throws IOException
   {
     if (serverMasterKey==null||serverSecretSaltForFilenames==null)
     {
       System.out.println("WARN: secure data management components are not initialized, user data not saved");
       throw new IOException("the server has no key to encrypt the access tokens with");
     }
     beforeStoring(issSubId,jsonObject);
     
     // Only keep tokens for persistence as per user request
     Map<String, Object> persistentData = new HashMap<>();
     if (jsonObject.containsKey(KEY_ACCESS_TOKEN)) persistentData.put(KEY_ACCESS_TOKEN, jsonObject.get(KEY_ACCESS_TOKEN));
     if (jsonObject.containsKey(KEY_REFRESH_TOKEN)) persistentData.put(KEY_REFRESH_TOKEN, jsonObject.get(KEY_REFRESH_TOKEN));
     if (jsonObject.get(KEY_MCP_TOKENS) instanceof Map && !((Map<?, ?>) jsonObject.get(KEY_MCP_TOKENS)).isEmpty()) persistentData.put(KEY_MCP_TOKENS, jsonObject.get(KEY_MCP_TOKENS));
     if (jsonObject.get(KEY_DROPBOX_TOKENS) instanceof Map && !((Map<?, ?>) jsonObject.get(KEY_DROPBOX_TOKENS)).isEmpty()) persistentData.put(KEY_DROPBOX_TOKENS, jsonObject.get(KEY_DROPBOX_TOKENS));
     
     String plainTextJson=json.toJSON(persistentData); 
     
     SecureRandom secureRandom=new SecureRandom();
     byte[] iv=new byte[GCM_IV_LENGTH];
     secureRandom.nextBytes(iv);

     byte[] pbkdf2Salt;
     try
     {
       pbkdf2Salt=MessageDigest.getInstance("SHA-256").digest(issSubId.getBytes(StandardCharsets.UTF_8));
       pbkdf2Salt=java.util.Arrays.copyOf(pbkdf2Salt,PBKDF2_SALT_LENGTH);
       SecretKey userKey=deriveUserKey(issSubId,pbkdf2Salt);
       Cipher cipher=Cipher.getInstance(ENCRYPTION_ALGORITHM);
       GCMParameterSpec gcmParameterSpec=new GCMParameterSpec(GCM_TAG_LENGTH*8,iv);
       cipher.init(Cipher.ENCRYPT_MODE,userKey,gcmParameterSpec);

       cipher.updateAAD(issSubId.getBytes(StandardCharsets.UTF_8));

       byte[] cipherText=cipher.doFinal(plainTextJson.getBytes(StandardCharsets.UTF_8));

       ByteBuffer byteBuffer=ByteBuffer.allocate(GCM_IV_LENGTH+PBKDF2_SALT_LENGTH+cipherText.length);
       byteBuffer.put(iv);
       byteBuffer.put(pbkdf2Salt);
       byteBuffer.put(cipherText);
       byte[] encryptedData=byteBuffer.array();

       String filename=getFilenameForUser(issSubId)+USER_DATA_FILE_EXTENSION;
       // Temp file + atomic move: a crash mid-write used to truncate the only copy of the tokens
       synchronized (filename.intern())
       {
         try
         {
           ing.aether.tools.VibedCrypto.atomicWrite(new File(filename),encryptedData);
         }catch (IOException e)
         {
           System.out.println("WARN: access tokens could not be stored: "+e);
           throw new IOException("the server cannot write the file with the access tokens ("+Aether.reason(e)+")",e);
         }
       }
     }catch (NoSuchAlgorithmException|InvalidKeySpecException|NoSuchPaddingException|InvalidKeyException|InvalidAlgorithmParameterException|IllegalBlockSizeException|BadPaddingException e)
     {
       e.printStackTrace(System.out);
       throw new IOException("the server cannot encrypt the access tokens",e);
     }


   }

   @SuppressWarnings("unchecked")
   public static Map<String, Object> loadUserJsonData(String issSubId)
   {
     if (serverMasterKey==null||serverSecretSaltForFilenames==null)
     {
       System.out.println("WARN: secure data management components are not initialized, user data not loaded");
       return new HashMap<>();
     }
     boolean there=false;
     try
     {

       String filename=getFilenameForUser(issSubId)+USER_DATA_FILE_EXTENSION;
       File userFile=new File(filename);
       if (userFile.exists())
       {
         there=true;
         // readAllBytes: a single read() may return fewer bytes than the file holds
         byte[] encryptedData=java.nio.file.Files.readAllBytes(userFile.toPath());

         ByteBuffer byteBuffer=ByteBuffer.wrap(encryptedData);

         byte[] iv=new byte[GCM_IV_LENGTH];
         byteBuffer.get(iv);

         byte[] pbkdf2Salt=new byte[PBKDF2_SALT_LENGTH];
         byteBuffer.get(pbkdf2Salt);

         byte[] cipherText=new byte[byteBuffer.remaining()];
         byteBuffer.get(cipherText);

         SecretKey userKey=deriveUserKey(issSubId,pbkdf2Salt);

         Cipher cipher=Cipher.getInstance(ENCRYPTION_ALGORITHM);
         GCMParameterSpec gcmParameterSpec=new GCMParameterSpec(GCM_TAG_LENGTH*8,iv);
         cipher.init(Cipher.DECRYPT_MODE,userKey,gcmParameterSpec);

         cipher.updateAAD(issSubId.getBytes(StandardCharsets.UTF_8));

         byte[] plainText=cipher.doFinal(cipherText);
         String plainTextJson=new String(plainText,StandardCharsets.UTF_8);

         return (Map<String, Object>)json.parse(new JSON.ReaderSource(new StringReader(plainTextJson)));       }
     }catch (NoSuchAlgorithmException|InvalidKeySpecException|NoSuchPaddingException|InvalidKeyException|InvalidAlgorithmParameterException|IllegalBlockSizeException|BadPaddingException|IOException|RuntimeException e)
     {
       e.printStackTrace(System.out);
     }
     if (there)
     {
       Map<String, Object> unread=new HashMap<>();
       unread.put(KEY_UNREAD,System.currentTimeMillis()+UNREAD_RETRY_MILLIS);
       return unread;
     }
     System.out.println("No data found for user "+issSubId);
     return new HashMap<>();
   }

 }
