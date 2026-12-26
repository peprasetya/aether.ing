<%@page import="ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.RunBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<script id="pageScript">
openRunDeepLink(<%=AjaxText.script(bean.getRunId())%>, <%=AjaxText.script(bean.getWorkingDir())%>, <%=AjaxText.script(bean.getChatSessionId())%>);
</script>
</ajax>
