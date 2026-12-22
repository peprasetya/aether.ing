<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.FileOpBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<%-- The changed rows arrive over the WebSocket (tree_change); treeOpDone only reloads those folders when it is down --%>
<% if (bean.isSuccess()) { %>
  <script>
    <%=AjaxText.script(bean.getNews())%>.forEach(documentNews);
    treeOpDone(<%=bean.getFoldersJson()%>);
  </script>
<% } %>
</ajax>
