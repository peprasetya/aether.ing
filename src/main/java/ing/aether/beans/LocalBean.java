package ing.aether.beans;

import ing.aether.CommandRegister;
import ing.aether.LocalMode;

/** /local?key=(key): the address the program prints when it is started with --local. The key opens it, nothing else. */
@CommandRegister(value=LocalBean.COMMAND, accessType=0, createSession=true, preventCache=true)
public class LocalBean extends BeanObject
{
  public static final String COMMAND = "local";

  private String key;

  public void setKey(String key)
  {
    this.key = key;
  }

  @Override
  protected void processData()
  {
    if (LocalMode.opens(key))
    {
      // Not with a session number that was in the browser before (see AuthOpenIDBean)
      if (session.getAttribute(ing.aether.Aether.SessionAccountID) == null) session = request.newSession();
      LocalMode.login(session);
    }
    redirect = "/";
  }
}
