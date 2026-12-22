<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.UploadBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
  <result><%=bean.getResult()%></result>
  <reason><%=AjaxText.html(bean.getReason())%></reason>
</ajax>
