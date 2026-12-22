<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.SearchBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
  <script id="searchScript">
    searchArrived(<%=AjaxText.script(bean.getAnswer())%>);
  </script>
</ajax>
