<%@page import="ing.aether.beans.DocMediaBean,java.util.Map" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.DocMediaBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<% if (bean.isUpload()) { %>
<script id="pageScript">
  onDocMediaSaved(<%=bean.getSavedJson()%>, <%=bean.getProblemJson()%>);
</script>
<% } else { %>
<replacehtml id="dialog-content">
<div class="modal-header">
  <h3>🖼️ Add to <%=DocMediaBean.html(bean.getDocName())%></h3>
  <button type="button" class="close-btn" onclick="this.closest('dialog').close()">×</button>
</div>
<div class="modal-body">
  <div class="setup-content">
    <div id="doc-media-msg" class="provider-msg error<%=bean.getProblem() == null ? " hidden" : ""%>"><%=DocMediaBean.html(bean.getProblem())%></div>
    <div class="form-field">
      <label for="doc-media-alt">Description (optional):</label>
      <input type="text" id="doc-media-alt" class="input-field" placeholder="What it shows; goes into the document with it" />
    </div>

    <div class="settings-section">
      <h3>From this device</h3>
      <form id="doc-media-form" class="formtable" onsubmit="return submitDocMedia()">
        <div class="form-field">
          <input type="file" id="doc-media-file" accept="image/*,video/*,audio/*" multiple class="input-field" />
        </div>
        <div class="form-field">
          <label for="doc-media-folder">Save in a sub folder (optional):</label>
          <input type="text" id="doc-media-folder" class="input-field" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="Empty: beside the document. Or for example images" />
        </div>
        <div class="form-field">
          <button type="submit" class="button btn-primary" id="doc-media-upload-btn">Upload and add</button>
        </div>
      </form>
    </div>

    <div class="settings-section">
      <h3>From the project</h3>
      <p class="admin-note">This document's folder and its sub folders, newest first. Tap one to add it.</p>
<% if (bean.getItems().isEmpty() && bean.getProblem() == null) { %>
      <p class="admin-note">No images, videos or sounds here yet.</p>
<% } %>
      <div class="doc-media-grid">
<% for (Map<String, Object> item : bean.getItems()) {
     String kind = String.valueOf(item.get("kind"));
%>
        <button type="button" class="doc-media-item" data-rel="<%=DocMediaBean.html(item.get("rel"))%>" data-kind="<%=kind%>" title="<%=DocMediaBean.html(item.get("rel"))%>" onclick="pickDocMedia(this)">
<% if ("image".equals(kind)) { %>
          <img loading="lazy" src="<%=DocMediaBean.html(item.get("url"))%>" alt="" />
<% } else { %>
          <span class="doc-media-icon"><%="video".equals(kind) ? "🎬" : "🔊"%></span>
<% } %>
          <span class="doc-media-name"><%=DocMediaBean.html(item.get("rel"))%></span>
        </button>
<% } %>
      </div>
<% if (bean.isTruncated()) { %>
      <p class="admin-note">Only part of this folder is shown: it is very large.</p>
<% } %>
    </div>
  </div>
</div>
</replacehtml>
<script id="pageScript">
  if (typeof initDocMediaDialog === 'function') initDocMediaDialog();
</script>
<% } %>
</ajax>
