package ing.aether.beans;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import ing.aether.CommandRegister;
import ing.aether.tools.ai.AudioWorker;

/** Speech to text for the message box: the recording (a WAV file) as the request's body, its words as the answer. */
@CommandRegister(value=DictateBean.COMMAND, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class DictateBean extends BeanObject
{
  public static final String COMMAND = "dictate";
  private static final int MAX_BYTES = 30 * 1024 * 1024;

  private String text = "";
  private String reason = "";

  public String getText()
  {
    return text;
  }

  public String getReason()
  {
    return reason;
  }

  @Override
  protected void processData()
  {
    try (InputStream in = request.getInputStream())
    {
      ByteArrayOutputStream sound = new ByteArrayOutputStream();
      byte[] buffer = new byte[65536];
      for (int n; (n = in.read(buffer)) > 0; )
      {
        if (sound.size() + n > MAX_BYTES) throw new Exception("the recording is too long");
        sound.write(buffer, 0, n);
      }
      if (sound.size() < 1000) throw new Exception("nothing was recorded");
      text = AudioWorker.dictate(session, sound.toByteArray()).trim();
      success = true;
    }
    catch (Exception e)
    {
      reason = e.getMessage() == null ? e.toString() : e.getMessage();
      System.out.println("WARN: dictation failed: " + reason);
    }
  }
}
