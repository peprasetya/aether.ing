<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.DictateBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
  <result><%=bean.isSuccess() ? "ok" : "failed"%></result>
  <words><%=AjaxText.html(bean.getText())%></words>
  <reason><%=AjaxText.html(bean.getReason())%></reason>
</ajax>
