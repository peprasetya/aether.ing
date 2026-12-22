<%@page import="ing.aether.beans.*,ing.aether.data.FileItem,ing.aether.tools.JSON,ing.aether.web.AjaxText,ing.aether.data.*,java.util.Map,java.util.List" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.BrowseBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax><%String account=bean.getAccount();
  FileItem[] files=bean.listFiles();
  
  JSON json = new JSON();
  String agentsJson = json.toJSON(bean.getAgentList());
  agentsJson = agentsJson.replace("'", "&#39;");
%>
<%-- Replaces only the agent select: targeting the whole header-selectors bar wiped out the
     chat-history button and its dropdown, which live in maintemplate.jsp and are not re-rendered here --%>
<replacehtml id="agent-select-container">
  <select id="agent-select" class="agent-select" onchange="onAgentChange()" data-agents='<%=agentsJson%>'>
    <% for (Map<String, Object> agent : bean.getAgentList()) { %>
      <option value="<%= agent.get("id") %>"><%= agent.get("name") %></option>
    <% } %>
  </select>
</replacehtml>
<%-- Text models drive the chat; image models only the image tools, and onAgentChange shows that
     second select for image agents. Embedding models belong in neither and are left out --%>
<replacehtml id="ai-selectors">
  <select id="model-select" class="model-select" onchange="renderThinkingOptions()">
    <% for (String model : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.KindText)) {
      int sepIdx = model.indexOf("::");
      String label = sepIdx > 0 ? "[" + model.substring(0, sepIdx) + "] " + model.substring(sepIdx + 2) : model;
    %>
      <option value="<%= model %>"><%= label %></option>
    <% } %>
  </select>
  <select id="image-model-select" class="model-select hidden" title="Image model">
    <% for (String model : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.KindImage)) {
      int sepIdx = model.indexOf("::");
      String label = sepIdx > 0 ? "🖼️ [" + model.substring(0, sepIdx) + "] " + model.substring(sepIdx + 2) : "🖼️ " + model;
    %>
      <option value="<%= model %>"><%= label %></option>
    <% } %>
  </select>
  <%-- Video and 3D models, shown by onAgentChange for agents that declare "video" / "model3d" --%>
  <select id="video-model-select" class="model-select hidden" title="Video model" onchange="renderMediaParams('video')">
    <% for (String model : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.KindVideo)) {
      int sepIdx = model.indexOf("::");
      String label = sepIdx > 0 ? "🎬 [" + model.substring(0, sepIdx) + "] " + model.substring(sepIdx + 2) : "🎬 " + model;
    %>
      <option value="<%= model %>"><%= label %></option>
    <% } %>
  </select>
  <select id="model3d-model-select" class="model-select hidden" title="3D model" onchange="renderMediaParams('model3d')">
    <% for (String model : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.Kind3d)) {
      int sepIdx = model.indexOf("::");
      String label = sepIdx > 0 ? "🧊 [" + model.substring(0, sepIdx) + "] " + model.substring(sepIdx + 2) : "🧊 " + model;
    %>
      <option value="<%= model %>"><%= label %></option>
    <% } %>
  </select>
  <%-- Speech models, shown by onAgentChange for agents that declare "audio"; the voices follow the chosen model --%>
  <select id="audio-model-select" class="model-select hidden" title="Speech model" onchange="loadVoiceOptions()">
    <% for (String model : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.KindSpeech)) {
      int sepIdx = model.indexOf("::");
      String label = sepIdx > 0 ? "🔊 [" + model.substring(0, sepIdx) + "] " + model.substring(sepIdx + 2) : "🔊 " + model;
    %>
      <option value="<%= model %>"><%= label %></option>
    <% } %>
  </select>
  <select id="thinking-mode" class="thinking-select">
     <option value="off">🧠 Thinking: off</option>
     <option value="low">🧠 Thinking: low</option>
     <option value="medium">🧠 Thinking: medium</option>
     <option value="high">🧠 Thinking: high</option>
  </select>
</replacehtml>
<replacehtml id="chat-history">
  <%
     java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("HH:mm");
     if (bean.getChatHistory().isEmpty()) {
  %>
    <div class="msg ai">Aether AI initialized.</div>
  <% } else { %>
    <% for (Map<String, Object> msg : bean.getChatHistory()) {
         String role = (String)msg.get("role");
         Object timeObj = msg.get("time");
         String time = timeObj != null ? sdf.format(new java.util.Date((Long)timeObj)) : "";
    %>
      <div class="msg <%= AjaxText.html(role) %>">
        <div class="msg-meta">
          <span class="msg-role"><%= AjaxText.html("tool".equals(role) ? "🛠️ " + msg.get("tool") : role.toUpperCase()) %></span>
          <span class="msg-time"><%= time %></span>
        </div>
        <% if (msg.get("thinking") != null && !((String)msg.get("thinking")).isEmpty()) { %>
          <div class="thinking-block collapsed" onclick="this.classList.toggle('collapsed'); this.querySelector('.thinking-content').style.display = this.classList.contains('collapsed') ? 'none' : '';">
            <div class="thinking-header" onclick="event.stopPropagation(); this.closest('.thinking-block').classList.toggle('collapsed'); this.nextElementSibling.style.display = this.closest('.thinking-block').classList.contains('collapsed') ? 'none' : '';">Thought Process ▾</div>
            <div class="thinking-content" style="display:none;"><%= AjaxText.html(msg.get("thinking")) %></div>
          </div>
        <% } %>
        <div class="msg-content"><%= AjaxText.html(msg.get("content")) %></div>
      </div>
    <% } %>
  <% } %>
</replacehtml>
<replacehtml id="profile-menu-container">
      <div id="profile-dropdown" class="profile-dropdown">
        <% if (bean.isAdmin()) { %>
        <div class="dropdown-item" onclick="showSettings()">Settings</div>
        <div class="dropdown-item" onclick="toggleMonitor()">H/w Monitor</div>
        <% 
          Object[] auths = ing.aether.Aether.getProperties(ing.aether.Aether.PropAuth);
          if (auths == null || auths.length == 0) { 
        %>
        <div class="dropdown-item" onclick="if(typeof showView === 'function')showView('browser');makeRequest('setup','')">System Setup</div>
        <% } %>
        <% } %>
        <div class="dropdown-item" onclick="enablePushNotifications()">Enable Notifications</div>
        <div class="dropdown-item logout" onclick="logout()">Logout</div>
      </div>
</replacehtml>
<% if (!"1".equals(request.getParameter("noTree"))) { %>
<replacehtml id="menu">
  <ul class="tree-root">
<%
  if (files!=null)for (FileItem file:files)
  {
    String icon = "📄 ";
    if (file.getType() == FileItem.TYPEVOLUMES || file.getPath().equals("mydrive") || file.getPath().equals("shared-drives") || file.getPath().equals("shared-with-me") || file.getPath().equals("computers")) 
    {
       String name = file.getName().toLowerCase();
       if (name.contains("my drive")) icon = "👤 ";
       else if (name.contains("shared drive")) icon = "👥 ";
       else if (name.contains("shared with me")) icon = "📩 ";
       else if (name.contains("computer")) icon = "💻 ";
       else if (name.contains("drive")) icon = "☁️ ";
       else icon = "💾 ";
    } else if (file.getType() == FileItem.TYPEDIRECTORY) icon = "📁 ";
    
    if (file.getType() == FileItem.TYPEFILE) {
%>
    <li class="file-item" data-url="<%=AjaxText.html(file.getPath())%>" data-id="<%=AjaxText.html(file.getId())%>" data-type="<%=file.getType()%>" onclick="treeItemClick(event)" title="<%=AjaxText.html(file.getName())%>">
      <input type="checkbox" class="ctx-toggle" onclick="event.stopPropagation()">
      <span class="tree-file-name"><%=icon%><%=AjaxText.html(file.getName())%></span>
      <span class="tree-kebab" onclick="event.stopPropagation();showItemMenu(event, this)">⋮</span>
    </li>
<%
    } else {
      String typeClass = (file.getType() == FileItem.TYPEVOLUMES) ? "tree-provider" : "tree-folder";
      boolean isDirectory = (file.getType() == FileItem.TYPEDIRECTORY);
      boolean isPinnable = "true".equals(file.getAttributes().get("isPinnable"));
%>
    <li class="<%=typeClass%> collapsed" data-url="<%=AjaxText.html(file.getPath())%>" data-id="<%=AjaxText.html(file.getId())%>" data-type="<%=file.getType()%>" data-pinnable="<%=isDirectory && isPinnable%>" onclick="treeItemClick(event)" title="<%=AjaxText.html(file.getName())%>">
      <span class="tree-folder-name"><%=icon%><%=AjaxText.html(file.getName())%></span>
      <%if (file.getType() != FileItem.TYPEVOLUMES) {%><span class="tree-kebab" onclick="event.stopPropagation();showItemMenu(event, this)">⋮</span><%}%>
    </li>
    <ul class="folder-content collapsed"></ul>
<%
    }
  }
%>
  </ul>
</replacehtml>
<% } %>
<script id="pageScript">
document.body.classList.remove('logged-out');
document.body.classList.add('logged-in');
document.body.classList.remove('show-footer');

<%
  String wd = bean.getLastWorkingDirectory();
  String lf = bean.getLastFilePath();
  List<String> ep = bean.getLastExpansionParents();
  String epJson = "[]";
  if (ep != null) {
    epJson = new JSON().toJSON(ep).replace("</", "<\\/");
  }
  // What each video / 3D model says about itself (title, parameters): the chat pane builds its settings form from it
  Map<String, Object> mediaInfo = new java.util.HashMap<>();
  for (String m : bean.getModels())
  {
    String kind = ing.aether.tools.ai.LlmProviders.modelKind(m);
    if (!ing.aether.tools.ai.LlmProviders.KindVideo.equals(kind) && !ing.aether.tools.ai.LlmProviders.Kind3d.equals(kind)) continue;
    Map<String, Object> info = ing.aether.tools.ai.LlmProviders.modelInfo(m);
    if (info != null) mediaInfo.put(m, info);
  }
  String mediaInfoJson = new JSON().toJSON(mediaInfo).replace("</", "<\\/");
  // What each chat model says about its thinking: the selector offers only that. A model of a provider that
  // describes its models but reports no thinking is listed as false; a model that is not listed keeps the fixed choices
  Map<String, Object> thinkingInfo = new java.util.HashMap<>();
  for (String m : ing.aether.tools.ai.LlmProviders.filterKind(bean.getModels(), ing.aether.tools.ai.LlmProviders.KindText))
  {
    if (ing.aether.tools.ai.LlmProviders.modelInfo(m) == null) continue;
    Map<String, Object> thinking = ing.aether.tools.ai.LlmProviders.thinkingInfo(m);
    thinkingInfo.put(m, thinking != null ? thinking : Boolean.FALSE);
  }
  String thinkingInfoJson = new JSON().toJSON(thinkingInfo).replace("</", "<\\/");
  Map<String, String> aiCfg = bean.getAiConfig();
  String aiCfgJson = "{}";
  if (aiCfg != null) {
    aiCfgJson = new JSON().toJSON(aiCfg).replace("</", "<\\/");
  }
  // A folder or file name can hold a quote: written as JSON strings, never pasted between quotes
  String wdJson = new JSON().toJSON(wd != null ? wd : "").replace("</", "<\\/");
  String lfJson = new JSON().toJSON(lf != null ? lf : "").replace("</", "<\\/");
%>
(function() {
  window.aetherUser = "<%=bean.getUserKey()%>";
  window.storageNames = <%=AjaxText.script(bean.getStorageNames())%>;
  if (<%=wdJson%>) window.workingDir = <%=wdJson%>;
  if (<%=lfJson%>) window.openedFile = <%=lfJson%>;
  window.expandParents = <%=epJson%>;
  window.aiConfig = <%=aiCfgJson%>;
  window.mediaModelInfo = <%=mediaInfoJson%>;
  window.thinkingInfo = <%=thinkingInfoJson%>;
  if (typeof updateActionButtons === 'function') updateActionButtons();
  if (typeof restoreAIConfig === 'function') restoreAIConfig();
  if (typeof renderChatHistory === 'function') renderChatHistory();
})();

if (typeof initEditor === 'function') initEditor();
</script>
<command>initMenu</command>
</ajax>
