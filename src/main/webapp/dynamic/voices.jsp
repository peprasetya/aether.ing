<%@page import="ing.aether.beans.VoiceBean,ing.aether.tools.ai.AudioWorker,java.util.Map" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.VoiceBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<%-- The chat pane's voice select follows every answer, so a clone or a delete shows there at once --%>
<replacehtml id="audio-voice-select">
  <option value="">🗣 Voice: default</option>
<% for (Map<String, Object> v : bean.getVoices()) { %>
  <option value="<%=VoiceBean.html(v.get("id"))%>">🗣 Voice: <%=VoiceBean.html(v.get("id"))%></option>
<% } %>
</replacehtml>
<% if (!"options".equals(bean.getAction())) { %>
<replacehtml id="dialog-content">
<div class="modal-header">
  <h3>🎙️ Voices</h3>
  <button type="button" class="close-btn" onclick="this.closest('dialog').close()">×</button>
</div>
<div class="modal-body" id="voices-panel" data-model="<%=VoiceBean.html(bean.getModel())%>">
  <div class="setup-content">
    <p>The voice library of the speech model server. The Audio Studio speaks in these voices; a voice is cloned from 5–20 seconds of one person speaking naturally.</p>
<% if (bean.getNotice() != null) { %>
    <div class="provider-msg <%=bean.isSuccess() ? "ok" : "error"%>"><%=VoiceBean.html(bean.getNotice())%></div>
<% } %>
    <div class="settings-section">
      <h3>Library</h3>
<% if (bean.getListError() != null) { %>
      <p class="admin-note">Voice library unavailable: <%=VoiceBean.html(bean.getListError())%></p>
<% } else if (bean.getVoices().isEmpty()) { %>
      <p class="admin-note">No voices yet.</p>
<% } %>
      <ul class="voice-list">
<% for (Map<String, Object> v : bean.getVoices()) {
     String owner = v.get("owner") == null ? "" : v.get("owner").toString().trim();
     String spoken = v.get("transcript") == null ? "" : v.get("transcript").toString().trim();
%>
        <li class="voice-row">
          <div class="voice-head">
            <b><%=VoiceBean.html(v.get("id"))%></b>
            <span class="voice-meta"><%=v.get("duration_sec") != null ? VoiceBean.html(v.get("duration_sec")) + " s" : ""%><%=owner.isEmpty() ? "" : " · " + VoiceBean.html(owner)%></span>
<% if (bean.mayDelete(v.get("id"))) { %>
            <button type="button" class="remove-btn" data-voice="<%=VoiceBean.html(v.get("id"))%>" onclick="deleteVoice(this.dataset.voice)">Delete</button>
<% } %>
          </div>
          <div class="voice-meta">Consent: <%=VoiceBean.html(v.get("consent"))%></div>
<% if (!spoken.isEmpty()) { %>
          <div class="voice-transcript">“<%=VoiceBean.html(spoken)%>”</div>
<% } %>
          <audio controls preload="none" src="/voices?action=audio&amp;name=<%=VoiceBean.url(v.get("id"))%>&amp;model=<%=VoiceBean.url(bean.getModel())%>"></audio>
        </li>
<% } %>
      </ul>
    </div>

    <div class="settings-section">
      <h3>Clone a voice</h3>
      <form id="voice-clone-form" class="formtable" onsubmit="return submitVoiceClone(this)">
        <input type="hidden" name="model" value="<%=VoiceBean.html(bean.getModel())%>" />
        <div class="form-field">
          <label for="voice-sample">Recording in the project (audio or video):</label>
          <input type="text" id="voice-sample" name="sample" class="input-field" value="<%=VoiceBean.html(bean.getSample())%>" placeholder="Open or tick a recording, or upload one below" />
        </div>
        <div class="form-field">
          <label for="voice-file">Or upload from this device:</label>
          <input type="file" id="voice-file" name="file" accept="audio/*,video/*" class="input-field" />
        </div>
        <div class="form-field">
          <label for="voice-name">Name:</label>
          <input type="text" id="voice-name" name="name" class="input-field" required pattern="[a-z0-9][a-z0-9_\-]{0,63}" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="maria (lowercase letters, digits, - or _)" />
        </div>
        <div class="form-field">
          <label for="voice-owner">Whose voice:</label>
          <input type="text" id="voice-owner" name="owner" class="input-field" placeholder="Maria" />
        </div>
        <div class="form-field">
          <label for="voice-consent">Consent (required):</label>
          <input type="text" id="voice-consent" name="consent" class="input-field" required placeholder="my own voice / recorded with Maria's permission for …" />
          <p class="admin-note">Clone only a voice whose owner agreed. The consent is stored with the voice and shown wherever it is listed.</p>
        </div>
        <div class="form-field">
          <label for="voice-language">Language spoken in the recording:</label>
          <select id="voice-language" name="language" class="input-field">
            <option value="">Detect</option>
<% for (Map.Entry<String, String> l : AudioWorker.LANGUAGES.entrySet()) { %>
            <option value="<%=l.getKey()%>"><%=l.getValue()%></option>
<% } %>
          </select>
        </div>
        <div class="form-field">
          <label for="voice-transcript">What is said (optional):</label>
          <textarea id="voice-transcript" name="transcript" class="input-field" rows="2" placeholder="Leave empty to have it transcribed; giving it makes the clone closer"></textarea>
        </div>
        <div class="form-field">
          <button type="submit" class="button btn-primary" id="voice-clone-btn">Clone voice</button>
        </div>
      </form>
    </div>
  </div>
</div>
</replacehtml>
<% } %>
<script id="pageScript">
  if (typeof applyAudioVoice === 'function') applyAudioVoice('<%=VoiceBean.html(bean.getAdded())%>');
</script>
</ajax>
