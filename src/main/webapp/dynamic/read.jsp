<%@page import="ing.aether.beans.*,ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.DocumentBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
  <replacehtml id="current-filename"><%=AjaxText.html(bean.getFileName())%></replacehtml>
  <replacehtml id="file-content-buffer"><%=AjaxText.text(bean.getFileContent())%></replacehtml>
<% if (bean.isImage()) { %>
  <script id="loadScript">
    openImageViewer();
  </script>
<% } else if ("video".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openVideoViewer();
  </script>
<% } else if ("audio".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openAudioViewer();
  </script>
<% } else if ("3d".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openModelViewer();
  </script>
<% } else { %>
  <script id="loadScript">
    updateEditorFromBuffer();
  </script>
<% } %>
</ajax>
