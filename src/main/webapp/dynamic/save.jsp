<%@page import="ing.aether.beans.SaveBean,ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.SaveBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<%-- Read by sendDocument in scriptlib.js; an answer without <result> means the save never reached SaveBean --%>
  <result><%=bean.getResult()%></result>
  <version><%=AjaxText.html(bean.getVersion())%></version>
  <reason><%=AjaxText.html(bean.getReason())%></reason>
<% if (bean.isOldPage()) { %>
  <message><%=SaveBean.OK.equals(bean.getResult()) ? "Saved successfully" : "Error: not saved. Aether was updated: copy your last words, then reload this page."%></message>
<% } %>
</ajax>
