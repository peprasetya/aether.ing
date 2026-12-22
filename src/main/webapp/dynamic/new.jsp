<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.NewBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<%-- The new row arrives over the WebSocket (tree_change); treeOpDone only reloads the folder when it is down --%>
<% if (bean.isSuccess()) { %>
  <script>
    treeOpDone(<%=bean.getFoldersJson()%>, true);
<% if (bean.getCreated() != null) { %>
    openNewFile(<%=AjaxText.script(bean.getCreated())%>);
<% } %>
  </script>
<% } %>
</ajax>
