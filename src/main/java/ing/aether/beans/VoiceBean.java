package ing.aether.beans;

import java.io.OutputStream;
import java.util.*;

import ing.aether.CommandRegister;
import ing.aether.tools.FileUploadParser;
import ing.aether.tools.ai.AudioWorker;
import ing.aether.tools.ai.ImageWorker;

// The voice library of the speech model server, behind the Voices dialog (dynamic/voices.jsp): list, clone
// from a recording (a project file, or one uploaded from the device and never stored), delete. The model
// server is only reachable from here, so the play buttons get a voice's sample through this bean too
// (action=audio, a plain GET answered by content/voices.jsp). action=options re-renders only the voice
// select of the chat pane
@CommandRegister(value=VoiceBean.COMMAND, accessType=1, createSession=true, preventCache=true)
public class VoiceBean extends BeanObject implements ing.aether.web.DirectContent
{
  public static final String COMMAND = "voices";

  private String action = "list";
  private String model = null;
  private String name = null;
  private String consent = null;
  private String owner = null;
  private String transcript = null;
  private String language = null;
  private String sample = null;
  private List<Map<String, Object>> voices = new ArrayList<>();
  private String listError = null;
  // The result of an action, for the banner in the dialog. Not BeanObject's message: that becomes a toast, which
  // cannot be read behind the dialog's backdrop
  private String notice = null;
  private String added = null;
  private byte[] audio = null;
  private int offset = 0;
  private int length = 0;

  public void setAction(String action) { this.action = blank(action) ? "list" : action; }
  public void setModel(String model) { this.model = blank(model) ? null : model; }
  public void setName(String name) { this.name = blank(name) ? null : name.trim(); }
  public void setConsent(String consent) { this.consent = blank(consent) ? null : consent.trim(); }
  public void setOwner(String owner) { this.owner = blank(owner) ? null : owner.trim(); }
  public void setTranscript(String transcript) { this.transcript = blank(transcript) ? null : transcript.trim(); }
  public void setLanguage(String language) { this.language = blank(language) ? null : language.trim(); }
  public void setSample(String sample) { this.sample = blank(sample) ? null : sample.trim(); }

  public String getAction() { return action; }
  public String getModel() { return model; }
  public String getSample() { return sample; }
  public List<Map<String, Object>> getVoices() { return voices; }
  public String getListError() { return listError; }
  public String getNotice() { return notice; }
  // Whether the Delete button is shown for a voice
  public boolean mayDelete(Object voice) { return voice != null && AudioWorker.mayDeleteVoice(session, voice.toString()); }
  // The voice cloned by this request: the chat pane switches to it
  public String getAdded() { return added; }

  @Override
  protected void processData()
  {
    model = AudioWorker.speechModel(session, model);
    if ("audio".equals(action))
    {
      contentType = "text/plain";
      try
      {
        audio = AudioWorker.voiceAudio(model, name);
        contentType = "audio/wav";
        length = audio.length;
        contentLength = length;
        range();
      }
      catch (Exception e)
      {
        System.out.println("WARN: voice sample of " + name + " not available: " + e.getMessage());
      }
      return;
    }

    try
    {
      // Changes only by POST, as scriptlib.js sends them: a link or picture address in a page cannot make them
      boolean change = "clone".equals(action) || "delete".equals(action);
      if (change && (request == null || !"POST".equalsIgnoreCase(request.getMethod()))) throw new Exception("The voice library was not changed: the request did not come from the Voices dialog.");
      if ("clone".equals(action)) cloneVoice();
      else if ("delete".equals(action))
      {
        if (!AudioWorker.mayDeleteVoice(session, name)) throw new Exception("Voice \"" + name + "\" was added by someone else: only they or an administrator can delete it.");
        AudioWorker.deleteVoice(model, name);
        Object issSubId = session.getAttribute(ing.aether.Aether.SessionAccountID);
        if (issSubId instanceof String) ing.aether.data.UserSettings.removeVoice((String) issSubId, name);
        notice = "Voice \"" + name + "\" deleted.";
        success = true;
      }
    }
    catch (Exception e)
    {
      notice = e.getMessage();
      success = false;
    }

    try
    {
      voices = AudioWorker.voices(model);
    }
    catch (Exception e)
    {
      listError = e.getMessage();
    }
  }

  // The recording comes from the device when one was uploaded, else from the project path in the form
  private void cloneVoice() throws Exception
  {
    FileUploadParser.MultipartItem upload = null;
    if (uploads != null) for (FileUploadParser.MultipartItem u : uploads) if (!u.isFormField() && u.getFileContent() != null && u.getFileContent().length > 0 && upload == null) upload = u;
    byte[] data;
    String fileName;
    if (upload != null)
    {
      data = upload.getFileContent();
      fileName = upload.getFileName();
    }
    else
    {
      if (sample == null) throw new Exception("Choose a recording: open or tick an audio file before opening this dialog, or upload one from this device.");
      data = AudioWorker.readSample(session, sample);
      fileName = ImageWorker.nameOf(sample);
    }
    Map<String, Object> v = AudioWorker.cloneVoice(model, name, data, fileName, consent, transcript, language, owner);
    notice = "Voice \"" + v.get("id") + "\" added (" + v.get("duration_sec") + " s of the recording used). It is now chosen in the Audio Studio.";
    String unrecorded = AudioWorker.rememberVoice(session, v.get("id"));
    if (unrecorded != null) notice += " " + unrecorded;
    success = true;
    added = v.get("id") == null ? null : v.get("id").toString();
  }

  // Safari plays an <audio> only from a server that answers byte ranges, as MediaBean does for project files
  private void range()
  {
    String header = request != null ? request.getHeader("Range") : null;
    if (header == null || !header.startsWith("bytes=")) return;
    try
    {
      String[] parts = header.substring(6).split(",")[0].trim().split("-", 2);
      int size = audio.length;
      int from = parts[0].isEmpty() ? Math.max(0, size - Integer.parseInt(parts[1])) : Integer.parseInt(parts[0]);
      int to = parts[0].isEmpty() || parts.length < 2 || parts[1].isEmpty() ? size - 1 : Math.min(Integer.parseInt(parts[1]), size - 1);
      if (from < 0 || from >= size || to < from) return;
      offset = from;
      length = to - from + 1;
      partial = true;
      contentRange = "bytes " + from + "-" + to + "/" + size;
      contentLength = length;
    } catch (NumberFormatException e) {}
  }

  public boolean isAudio()
  {
    return audio != null;
  }

  @Override
  public boolean acceptsRanges()
  {
    return isAudio();
  }

  @Override
  public void writeTo(OutputStream out) throws Exception
  {
    if (audio != null) out.write(audio, offset, length);
  }

  private static boolean blank(String s)
  {
    return s == null || s.trim().isEmpty();
  }
}
