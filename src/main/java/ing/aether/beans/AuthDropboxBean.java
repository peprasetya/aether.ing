package ing.aether.beans;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.CommandRegister;
import ing.aether.data.DropboxProvider;
import ing.aether.data.UserSettings;
import ing.aether.socket.AetherWebSocket;

// Connects a Dropbox account as storage. Two visits: with "dropboxname" the user is sent to Dropbox to allow the
// connection; Dropbox sends them back here with "code" and "state". The address of this command is what the
// administrator enters as redirect URI of the Dropbox app: https://<host>/authdropbox
@CommandRegister(value=AuthDropboxBean.COMMAND, accessType=1, createSession=true, preventCache=true)
public class AuthDropboxBean extends BeanObject
{
  public static final String COMMAND="authdropbox";
  private static final String SessionState="DropboxState";
  private static final String SessionName="DropboxName";
  private static final String SessionVerifier="DropboxVerifier";
  private static final String SessionRedirect="DropboxRedirect";
  private static final SecureRandom random=new SecureRandom();

  private String dropboxname;
  private String code;
  private String state;
  private String error;

  public void setDropboxname(String dropboxname){this.dropboxname=dropboxname;}
  public void setCode(String code){this.code=code;}
  public void setState(String state){this.state=state;}
  public void setError(String error){this.error=error;}

  private static String token(int bytes)
  {
    byte[] b=new byte[bytes];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  // Told on the page the user lands on: the answer to a connection is a new page, not a dialog
  private void done(String text)
  {
    AetherWebSocket.notifyNextPage(session, text);
    redirect="/";
  }

  @Override
  protected void processData()
  {
    contentType="text/html";
    String issSubId=(String)session.getAttribute(Aether.SessionAccountID);
    String email=(String)session.getAttribute(Aether.SessionEmail);
    try
    {
      if (code!=null || error!=null)
      {
        // Back from Dropbox. Only the visit that this session started is accepted, and only once
        String expected=(String)session.getAttribute(SessionState);
        String name=(String)session.getAttribute(SessionName);
        String verifier=(String)session.getAttribute(SessionVerifier);
        String redirectUri=(String)session.getAttribute(SessionRedirect);
        session.removeAttribute(SessionState);
        session.removeAttribute(SessionName);
        session.removeAttribute(SessionVerifier);
        session.removeAttribute(SessionRedirect);
        if (expected==null || state==null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) throw new Exception("the answer from Dropbox does not belong to a connection started here; try again");
        if (error!=null) throw new Exception("access_denied".equals(error) ? "you did not allow it at Dropbox" : "Dropbox said: "+error);

        Map<String, Object> tokens=DropboxProvider.exchangeCode(code, redirectUri, verifier);
        if (!(tokens.get("refresh_token") instanceof String)) throw new Exception("Dropbox gave no lasting permission (no refresh token)");
        String refreshToken=(String)tokens.get("refresh_token");
        String account=null;
        try { account=new DropboxProvider(email, name, refreshToken).accountEmail(); } catch (Exception e) {}
        UserSettings.ensureLoaded(issSubId, email);
        UserSettings.addDropbox(issSubId, email, name, account, refreshToken);
        done("Dropbox \""+name+"\" is connected"+(account!=null ? " ("+account+")" : "")+".");
        return;
      }

      // A connection is started by the form in Storage Providers only, never by a link
      if (!"POST".equalsIgnoreCase(request.getMethod()))
      {
        redirect="/";
        return;
      }
      if (!DropboxProvider.isConfigured()) throw new Exception("Dropbox is not set up on this server: an administrator must enter the Dropbox app's key and secret in Settings");
      String name=dropboxname==null || dropboxname.trim().isEmpty() ? "Dropbox" : dropboxname.trim();
      if (!name.matches("[A-Za-z0-9][A-Za-z0-9 ._-]{0,31}")) throw new Exception("give the storage a short name: letters, digits, spaces, . - and _ (at most 32)");
      UserSettings.ensureLoaded(issSubId, email);
      for (Map<String, Object> p:UserSettings.getProviders(issSubId)) if (name.equals(String.valueOf(p.get("name"))) && !"dropbox".equals(String.valueOf(p.get("type")))) throw new Exception("you already have a storage named \""+name+"\"; choose another name");

      String host=request.getHeader("Host");
      if (host==null || host.isEmpty()) throw new Exception("the request names no host");
      String redirectUri=(request.isSecure() ? "https://" : "http://")+host+"/"+COMMAND;
      String newState=token(24);
      String verifier=token(48);
      String challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
      session.setAttribute(SessionState, newState);
      session.setAttribute(SessionName, name);
      session.setAttribute(SessionVerifier, verifier);
      session.setAttribute(SessionRedirect, redirectUri);
      redirect=DropboxProvider.authorizeUrl(redirectUri, newState, challenge);
    } catch (Exception e)
    {
      System.out.println("WARN: Dropbox connection failed: "+e.getMessage());
      done("Dropbox was not connected: "+e.getMessage()+".");
    }
  }
}
