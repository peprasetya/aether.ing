<%@page import="ing.aether.beans.*,ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.DocumentBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<% if (bean.isImage() || bean.getMedia() != null) { %>
  <replacehtml id="current-filename"><%=AjaxText.html(bean.getFileName())%></replacehtml>
  <replacehtml id="file-content-buffer"><%=AjaxText.text(bean.getFileContent())%></replacehtml>
<% } %>
<% if (bean.isImage()) { %>
  <script id="loadScript">
    openImageViewer(<%=AjaxText.script(bean.getUrl())%>);
  </script>
<% } else if ("video".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openVideoViewer(<%=AjaxText.script(bean.getUrl())%>);
  </script>
<% } else if ("audio".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openAudioViewer(<%=AjaxText.script(bean.getUrl())%>);
  </script>
<% } else if ("3d".equals(bean.getMedia())) { %>
  <script id="loadScript">
    openModelViewer(<%=AjaxText.script(bean.getUrl())%>);
  </script>
<% } else { %>
<%-- The text as a script's string: XML would turn every CRLF into LF --%>
  <script id="loadScript">
    if (window.documentArrived) documentArrived(<%=AjaxText.script(bean.getDocument())%>);
    else location.reload(); // a page opened before the update of December 2026: its editor would stay empty
  </script>
<% } %>
</ajax>
