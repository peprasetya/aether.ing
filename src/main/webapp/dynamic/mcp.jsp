<%@page import="ing.aether.beans.McpBean,ing.aether.web.AjaxText" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.McpBean" /><?xml version="1.0" ?>
<ajax>
<replacehtml id="dialog-content">
<div class="modal-header">
  <h3>🔌 MCP Servers</h3>
  <button type="button" class="close-btn" onclick="this.closest('dialog').close()">×</button>
</div>
<div class="modal-body" id="mcp-panel">
  <div class="setup-content">
    <p>An MCP server gives the AI agents more tools (a database, an issue tracker, a search service). The list is stored in <code>aether.ing.setting.json</code> <%=bean.getSettingsPlace()%>; an access token is kept encrypted on the server and never shown again.</p>

<% if (bean.getMessage() != null) { %>
    <div class="provider-msg <%=bean.isSuccess() ? "ok" : "error"%>"><%=AjaxText.html(bean.getMessage())%></div>
<% } %>

    <div class="settings-section">
      <h3>Your Servers</h3>
      <ul class="settings-list">
<%
  java.util.List<java.util.Map<String,Object>> servers = bean.getServers();
  if (servers.isEmpty()) {
%>
        <li><span class="admin-note">No MCP servers yet.</span></li>
<%
  }
  for (java.util.Map<String,Object> s : servers) {
    String sname = String.valueOf(s.get("name"));
%>
        <li>
          <span><%=AjaxText.html(sname)%> &mdash; <code><%=AjaxText.html(s.get("url"))%></code><%=bean.hasToken(sname) ? " (token set)" : ""%><%=Boolean.TRUE.equals(s.get("trusted")) ? " &middot; runs without asking" : " &middot; asks before each call"%></span>
          <button type="button" class="remove-btn" onclick="makeRequest('mcp', 'action=removeServer&value=<%=java.net.URLEncoder.encode(sname, "UTF-8")%>', false)">Remove</button>
        </li>
<%
  }
%>
      </ul>
    </div>

    <div class="settings-section">
      <h3>Add Server</h3>
      <form action="/mcp" method="post" class="formtable" onsubmit="return ajaxSubmit('mcp', this, false)">
        <input type="hidden" name="action" value="addServer" />
        <input type="hidden" name="ajaxcall" value="1" />
        <div class="form-field">
          <label for="mcpname">Name:</label>
          <input type="text" id="mcpname" name="mcpname" class="input-field" placeholder="docs" maxlength="24" value="<%=AjaxText.html(bean.getMcpname())%>" required />
        </div>
        <div class="form-field">
          <label for="mcpurl">Address:</label>
          <input type="text" id="mcpurl" name="mcpurl" class="input-field" placeholder="https://mcp.example.com/mcp" value="<%=AjaxText.html(bean.getMcpurl())%>" required />
          <p class="admin-note">Servers reached over HTTP only (not programs started on this machine). A server on this machine's own network can be added by an administrator only.</p>
        </div>
        <div class="form-field">
          <label for="mcptoken">Access token (optional):</label>
          <input type="password" id="mcptoken" name="mcptoken" class="input-field" autocomplete="new-password" />
          <p class="admin-note">Sent to this server as <code>Authorization: Bearer …</code>. To change it, add the server again under the same name.</p>
        </div>
        <div class="form-field">
          <label for="mcptrusted"><input type="checkbox" id="mcptrusted" name="mcptrusted" value="1" /> Run this server's tools without asking me</label>
          <p class="admin-note">Leave this off unless you run the server yourself: its tools then act with whatever the AI passes to them, without you seeing each call first.</p>
        </div>
        <div class="form-field">
          <button type="submit" class="button btn-primary">Add Server</button>
        </div>
      </form>
    </div>
  </div>
</div>
</replacehtml>
</ajax>
