<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.SaveBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<%-- Read by sendDocument in scriptlib.js; an answer without <result> means the save never reached SaveBean --%>
  <result><%=bean.getResult()%></result>
  <version><%=AjaxText.html(bean.getVersion())%></version>
  <reason><%=AjaxText.html(bean.getReason())%></reason>
</ajax>
