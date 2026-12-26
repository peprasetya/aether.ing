package ing.aether.beans;

import java.io.*;
import java.util.*;

import ing.aether.tools.JSON;

import ing.aether.*;
import ing.aether.tools.*;
import ing.aether.tools.Random;

@CommandRegister(value=AuthOpenIDBean.COMMAND,accessType=0,createSession=true,preventCache=true)
public class AuthOpenIDBean extends BeanObject
{
  public static final String COMMAND="authopenid";

  // Non-sensitive scopes only: signing in must not require Google verification. The Drive
  // grant is requested separately, and only for users who do not already hold one.
  public static final String LOGIN_SCOPE="openid email profile";

  public static final String PropAuthProvider="Provider";
  public static final String PropAuthDomain="Domain";
  public static final String PropAuthClientID="ClientId";
  public static final String PropAuthSecret="Secret";
  public static final String PropAuthScope="Scope";
  public static final String PropAuthPrompUser="Prompt";
  public static final String PropAuthPersistent="Persistent";





  private static final String HEADERREFERER="Referer";
  private static final String KeyIDToken="id_token";
  private static final String KeyEmail="email";
  private static final String KeyEmailVerified="email_verified";
  //private static final String KeyName="name";
  private static final String KeyISS="iss";
  private static final String KeySUB="sub";
  private static final String OpenIDSession="oidState";
  private static final String OpenIDProvider="oidProvider";
  private static final String OpenIDReferrer="oidReferrer";
  private static final String OpenIDRedirect="oidRedirect";
  private static final String OpenIDRefused="oidRefused";
  
  // Never changed, only replaced: others look into it while it is loaded again
  private static volatile ArrayList<OpenID> openIds=null;
  private static long configCheck=0;
  private static final JSON json = new JSON();

  public static void resetConfig()
  {
    openIds=null;
    configCheck=0;
  }

  @SuppressWarnings("unchecked")
  private static void initialize()
  {
    ArrayList<OpenID> loaded=new ArrayList<OpenID>();
    if (openIds==null || configCheck<System.currentTimeMillis()) try
    {
      Object[] auth=Aether.getProperties(Aether.PropAuth);
      if (auth==null || auth.length==0)
      {
        System.out.println("Authentication is not SET!!!!");
        openIds=loaded;
        return;
      }
      for (int i=0;i<auth.length;i++)
      {
        Map<String, Object> ath=(Map<String, Object>)auth[i];
        if (!ath.containsKey(PropAuthProvider))continue;
        if (!ath.containsKey(PropAuthClientID))continue;
        if (!ath.containsKey(PropAuthSecret))continue;
        String config=null;
        char provider=((String)ath.get(PropAuthProvider)).charAt(0);
        switch (provider)
        {
          case 'G':
            config="https://accounts.google.com/.well-known/openid-configuration";
            break;
          case 'M':
            config="https://login.microsoftonline.com/common/v2.0/.well-known/openid-configuration";
            break;
          case 'Y':
            config="https://api.login.yahoo.com/.well-known/openid-configuration";
            break;
        }
        if (config==null)continue;
        String scope="openid email profile";
        if (ath.containsKey(PropAuthScope))scope=(String)ath.get(PropAuthScope);
        ArrayList<String> options=new ArrayList<>();
        if (ath.containsKey(PropAuthPrompUser) && (Boolean)ath.get(PropAuthPrompUser))options.add("prompt=select_account");
        else if (provider == 'G') options.add("prompt=consent"); // Ensure consent for Google to get refresh token

        if (ath.containsKey(PropAuthPersistent) && (Boolean)ath.get(PropAuthPersistent))options.add("access_type=offline");
        else if (provider == 'G') options.add("access_type=offline"); // Default to offline for Google

        // The identity step needs no refresh token, so it must not force offline/consent -
        // account selection is the only option that still makes sense there
        ArrayList<String> loginOptions=new ArrayList<>();
        if (ath.containsKey(PropAuthPrompUser) && (Boolean)ath.get(PropAuthPrompUser))loginOptions.add("prompt=select_account");

        loaded.add(new OpenID(provider,ath.containsKey(PropAuthDomain)?(String)ath.get(PropAuthDomain):null,config,(String)ath.get(PropAuthClientID),(String)ath.get(PropAuthSecret),scope,String.join("&",options),String.join("&",loginOptions)));
      }
      if (loaded.size()==0)System.out.println("No Valid Authentication Config!!");
      //scope="openid email profile https://www.googleapis.com/auth/drive";
      openIds=loaded;
      configCheck=System.currentTimeMillis()+3600000L;
    } catch (IOException e)
    {
      System.out.println("WARN: auth config load failed: "+e.getMessage()+" (configs: "+loaded.size()+")");
      // What is known already goes on being used
      if (openIds==null) openIds=loaded;
    }

  }
  
  private static OpenID getOpenID(char provider,String domain)
  {
    ArrayList<OpenID> known=openIds;
    if (known!=null) for (OpenID ch:known)
      if (ch.getProviderCode()==provider && (ch.getDomain()==null || ch.getDomain().equals(domain)))return ch;
    return null;
  }
  
  // Whether the provider says that the address is this person's. One that says nothing about it has not checked it:
  // Microsoft lets every company write any address into its accounts. Its private accounts are checked, those of a company
  // where it says so (the optional claim xms_edov)
  static boolean isConfirmed(Map<String, Object> claim)
  {
    if (claim.get(KeyEmail)==null) return false;
    if (claim.containsKey(KeyEmailVerified)) return "true".equals(String.valueOf(claim.get(KeyEmailVerified)));
    if ((MICROSOFT+MICROSOFT_PRIVATE+"/v2.0").equals(claim.get(KeyISS))) return true;
    Object owned=claim.get("xms_edov");
    return String.valueOf(claim.get(KeyISS)).startsWith(MICROSOFT) && ("true".equals(String.valueOf(owned)) || "1".equals(String.valueOf(owned)));
  }

  private static final String MICROSOFT="https://login.microsoftonline.com/";
  private static final String MICROSOFT_PRIVATE="9188040d-6c67-4c5b-b112-36a304b66dad";

  String provcall=null;
  String oiCode=null;
  String oiState=null;
  String referrer;
  private String refused=null;
  private boolean signedIn=false;
  
  // Whether the provider has confirmed who it is. Without that the window must not say so, whatever the reason. Where
  // the reason is this server and not the provider, getMessage has it
  public boolean isSignedIn()
  {
    return signedIn;
  }

  // The address that may not sign in here, null when all is well; getMessage says why
  public String getRefused()
  {
    return refused;
  }

  public String getProvider()
  {
    return provcall;
  }

  public void setProvider(String newValue)
  {
    provcall=newValue;
  }
  
  public void setCode(String newValue)
  {
    oiCode=newValue;
  }
  
  public void setState(String newValue)
  {
    oiState=newValue; 
  }
  


  @SuppressWarnings("unchecked")
  protected void processData()
  {
    initialize();
    contentType="text/html";
    if (provcall!=null && provcall.length()>0)
    {
      OpenID openid=getOpenID(provcall.charAt(0),request.getServerName());
      if (openid!=null)
      {
        
        String state=Random.getAlphanumeric(14);
        session.setAttribute(OpenIDSession,state);
        session.setAttribute(OpenIDProvider,provcall);
        referrer=request.getHeader(HEADERREFERER);
        // How this server is reached from outside, only a page of its own can say. A link on another site says that one
        if (referrer==null || referrer.length()==0 || ing.aether.web.Dispatcher.foreignOrigin(request))
        {
          referrer=request.getRequestURL().toString();
          if (request.isSecure() && referrer.startsWith("http:")) referrer="https"+referrer.substring(4);
        }
        session.setAttribute(OpenIDReferrer,referrer);
        int idx=referrer.indexOf('/',9);
        String base=idx==-1?referrer:referrer.substring(0,idx+1);
        if (!base.endsWith("/")) base+="/";
        session.setAttribute(OpenIDRedirect,base+COMMAND);
        // Second character of the provider call selects the step: 'D' asks for the Drive
        // grant with the full configured scope, anything else is the identity-only login
        // Whoever was turned away is asked which account it shall be: Google would answer with the same one again
        boolean choose=session.getAttribute(OpenIDRefused)!=null;
        if (provcall.length()>1 && provcall.charAt(1)=='D')
          redirect=openid.getAuthorizationEndpoint(base+COMMAND,state,openid.getScope(),"access_type=offline&prompt="+(choose?"select_account%20":"")+"consent");
        else
          redirect=openid.getAuthorizationEndpoint(base+COMMAND,state,LOGIN_SCOPE,choose?"prompt=select_account":openid.getLoginOption());
        return;
      } else
      {
        command=Command.getCommand("welcome");
      }
    } else
    {
      //String oiCode=request.getParameter("code");
      String type=null;
      String state=null;
      if (
          oiCode!=null && oiCode.length()>0 && (type=(String)session.getAttribute(OpenIDProvider))!=null &&
          (state=(String)session.getAttribute(OpenIDSession))!=null && state.equals(oiState)
         ) try
      {
        // For another try from the window
        provcall=type;
        referrer=(String)session.getAttribute(OpenIDReferrer);
        session.removeAttribute(OpenIDSession);
        session.removeAttribute(OpenIDProvider);
        session.removeAttribute(OpenIDReferrer);
        String redirectURI=(String)session.getAttribute(OpenIDRedirect);
        session.removeAttribute(OpenIDRedirect);
        char provider=type.charAt(0);
        char mode='L';
        if (type.length()>1)mode=type.charAt(1);
        OpenID oconf=getOpenID(provider,request.getServerName());
        if (oconf==null)
        {
          System.out.println("WARN: sign-in failed, the provider's configuration could not be loaded ("+provider+")");
          return;
        }
        int tCount=0;
        for (tCount=0;tCount<3;tCount++)try
        {
          Map<String, Object> tokens=oconf.exchangeCode(oiCode,redirectURI);
          if (!tokens.containsKey(KeyIDToken))
          {
            System.out.println("WARN: OpenID code exchange returned no ID token ("+provider+")");
            return;
          }
          String idToken=(String)tokens.get(KeyIDToken);
          String[] idparts=idToken.split("\\.");
          if (idparts.length!=3)
          {
            System.out.println("WARN: malformed ID token, expected 3 parts ("+provider+")");
            return;
          }
          //JSONObject idHeader=new JSONObject(new JSONTokener(new String(Base64.getDecoder().decode(idparts[0]))));
          Map<String, Object> idClaim=(Map<String, Object>)json.parse(new JSON.ReaderSource(new StringReader(new String(Base64.getUrlDecoder().decode(idparts[1]),java.nio.charset.StandardCharsets.UTF_8))));
          String tEmai=idClaim.containsKey(KeyEmail)?(String)idClaim.get(KeyEmail):null;
          String issSubId=(idClaim.containsKey(KeyISS)?(String)idClaim.get(KeyISS):"")+"/"+(idClaim.containsKey(KeySUB)?(String)idClaim.get(KeySUB):"");
          if (issSubId==null || issSubId.length()<2) System.out.println("WARN: incomplete ISS/SUB claim from "+provider);

          // An address the provider has not confirmed may be anybody's
          boolean confirmed=isConfirmed(idClaim);
          Object[] adminArr=Aether.getProperties(Aether.PropAdmin);
          // On a new server the first to sign in becomes the administrator, but only for good: otherwise the server would
          // belong to whoever is the first after its next start
          if (confirmed && (adminArr==null || adminArr.length==0)) try { Aether.saveFirstAdministrator(tEmai); }
          catch (IOException e)
          {
            message="The first to sign in becomes the administrator of a new server, but that could not be saved: "+e.getMessage()+".";
            return;
          }
          // Nothing is kept of somebody who may not use this server, and who is signed in here already stays so
          if (!confirmed || !Aether.isAllowed(tEmai))
          {
            refused=tEmai==null?"This account":tEmai;
            message=confirmed?"is not on the list of people who may use this aether.ing. An administrator can add the address under Settings, Allowed Users.":"has no confirmed email address, so it cannot be used to sign in here.";
            session.setAttribute(OpenIDRefused,Boolean.TRUE);
            System.out.println("WARN: sign-in refused, "+(confirmed?"the account is not under Allowed Users":"its address is not confirmed")+" ("+provider+")");
            return;
          }
          
          // A session number that was in the browser before may have been put there by somebody else, who would now be signed in
          // with it. The old session is left to end by itself: a request that is on its way would otherwise get another one,
          // and its cookie would take the place of the new one
          Object before=session.getAttribute(Aether.SessionAccountID);
          if (!issSubId.equals(before))
          {
            if (before!=null) session.invalidate();
            session=request.newSession();
          }
          session.setAttribute(Aether.SessionEmail,tEmai);
          session.setAttribute(Aether.SessionAccountID,issSubId);
          session.setAttribute(Aether.SessionLoginProvider,String.valueOf(provider));
          signedIn=true;
          SessionTracker.sessionCheck(session);

          Map<String, Object> userData = SessionTracker.getSessionData(session);
          if (tokens.containsKey("access_token")) userData.put(SessionTracker.KEY_ACCESS_TOKEN, tokens.get("access_token"));
          if (tokens.containsKey("refresh_token"))
          {
            userData.put(SessionTracker.KEY_REFRESH_TOKEN, tokens.get("refresh_token"));
          } else if (mode=='D') {
            // Expected here and nowhere else: the identity step deliberately runs without
            // access_type=offline, so a missing refresh token is only a problem on step two
            System.out.println("WARN: Drive authorization returned no refresh token for " + tEmai);
          }

          // Register the Drive provider and load user settings (aether.ing.setting.json) right at login,
          // covering the first login where no persisted token existed during sessionCheck
          String refreshToken=(String)userData.get(SessionTracker.KEY_REFRESH_TOKEN);
          if (refreshToken!=null && tEmai!=null)
          {
            boolean connected=SessionTracker.registerGoogleProvider(issSubId,tEmai,refreshToken);
            // Just given: stored now, not only when the last login ends. It counts without that too, because nothing works
            // without the Drive. Only what Google refuses is not kept
            if (tokens.containsKey("refresh_token") && userData.containsKey(SessionTracker.KEY_REFRESH_TOKEN)) try { SessionTracker.saveUserJsonData(issSubId,userData); }
            catch (IOException e) { if (connected) ing.aether.socket.AetherWebSocket.notifyNextPage(session,"Google Drive is connected, but only until you sign out or the server restarts: "+e.getMessage()+"."); }
            ing.aether.data.UserSettings.ensureLoaded(issSubId,tEmai);
          }

          return;
        }catch (IOException e)
        {
          e.printStackTrace(System.out);
          try {Thread.sleep(1000);}catch (InterruptedException e1){}
        }
        
      }catch (NullPointerException e)
      {
        // The provider's answer was empty
        e.printStackTrace(System.out);
      } else
      {
        command=Command.getCommand("welcome");
      }
      //PrintWriter out = response.getWriter();
      //String target=request.getRequestURL().toString().replaceAll("auth","");
    }
  }
  
  public String getReferrer()
  {
    // Error paths never populate this, and a null target origin makes postMessage throw
    if (referrer==null || referrer.length()==0) return request.getRequestURL().toString();
    return referrer;
  }
}
