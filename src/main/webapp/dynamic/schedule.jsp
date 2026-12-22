<%@page import="ing.aether.web.AjaxText,java.util.Map" pageEncoding="UTF-8" %><jsp:useBean id="bean" scope="request" class="ing.aether.beans.ScheduleBean" /><?xml version="1.0" encoding="UTF-8" ?>
<ajax>
<replacehtml id="dialog-content">
<div class="modal-header">
  <h3>⏰ Schedules</h3>
  <button type="button" class="close-btn" onclick="this.closest('dialog').close()" aria-label="Close">×</button>
</div>
<div class="modal-body">
  <div class="setup-content">
    <p>The AI starts by itself at set times, also while no browser is open. Each run gets a chat of its own in its project.</p>
<% if (bean.getMessage() != null) { %>
    <div class="provider-msg <%=bean.isSuccess() ? "ok" : "error"%>"><%=AjaxText.html(bean.getMessage())%></div>
<% } %>
    <div class="settings-section">
      <h3>Your Schedules</h3>
      <ul class="settings-list">
<% if (bean.getSchedules().isEmpty()) { %>
        <li><span class="admin-note">None yet.</span></li>
<% }
   for (Map<String, Object> s : bean.getSchedules()) {
     boolean on = !Boolean.FALSE.equals(s.get("enabled"));
     String where = String.valueOf(s.get("workingDir"));
     String next = bean.next(s);
%>
        <li class="schedule-row">
          <span><b><%=AjaxText.html(s.get("name"))%></b> · <%=AjaxText.html(where.substring(where.lastIndexOf('/') + 1))%><br>
          <small><%=AjaxText.html(String.valueOf(s.get("days")).toLowerCase())%> at <%=AjaxText.html(s.get("time"))%><%=!bean.isHere(s) ? " · runs on another server" : !on ? " · switched off" : next.isEmpty() ? "" : " · next: " + AjaxText.html(next)%><%=Boolean.TRUE.equals(s.get("edits")) ? " · may change files" : ""%></small></span>
          <span class="schedule-actions">
<% if (bean.isHere(s)) { %>
            <button type="button" class="p-btn" data-id="<%=AjaxText.html(s.get("id"))%>" onclick="makeRequest('schedule','action=run&id='+encodeURIComponent(this.dataset.id),false)">Run now</button>
            <button type="button" class="p-btn" data-id="<%=AjaxText.html(s.get("id"))%>" onclick="makeRequest('schedule','action=toggle&id='+encodeURIComponent(this.dataset.id),false)"><%=on ? "Switch off" : "Switch on"%></button>
<% } %>
            <button type="button" class="remove-btn" data-id="<%=AjaxText.html(s.get("id"))%>" onclick="makeRequest('schedule','action=remove&id='+encodeURIComponent(this.dataset.id),false)">Remove</button>
          </span>
        </li>
<% } %>
      </ul>
    </div>
<% if (bean.getProject() == null) { %>
    <p class="admin-note">Open a project folder to add a schedule for it.</p>
<% } else { %>
    <div class="settings-section">
      <h3>New Schedule for <%=AjaxText.html(bean.getProject().substring(bean.getProject().lastIndexOf('/') + 1))%></h3>
      <form action="/schedule" method="post" class="formtable" onsubmit="this.elements.zone.value=Intl.DateTimeFormat().resolvedOptions().timeZone;return ajaxSubmit('schedule', this, false)">
        <input type="hidden" name="action" value="add" />
        <input type="hidden" name="zone" value="" />
        <div class="form-field">
          <label for="schedule-name">Name:</label>
          <input type="text" id="schedule-name" name="name" class="input-field" maxlength="60" placeholder="Morning summary" value="<%=AjaxText.html(bean.getName())%>" required />
        </div>
        <div class="form-field">
          <label for="schedule-prompt">What to do:</label>
          <textarea id="schedule-prompt" name="prompt" class="input-field" rows="4" placeholder="Read the notes of yesterday and write a summary into summary.md" required><%=AjaxText.html(bean.getPrompt())%></textarea>
        </div>
        <div class="form-field">
          <label for="schedule-days">When:</label>
          <span class="schedule-when">
          <select id="schedule-days" name="days" class="input-field">
            <option value="daily">Every day</option>
            <option value="weekdays">Monday to Friday</option>
<% for (java.time.DayOfWeek d : java.time.DayOfWeek.values()) { %>
            <option value="<%=d.name()%>">Every <%=d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)%></option>
<% } %>
          </select>
          <input type="time" name="time" class="input-field" value="07:00" aria-label="Time" required />
          </span>
        </div>
        <div class="form-field">
          <label for="schedule-agent">Agent:</label>
          <select id="schedule-agent" name="agent" class="input-field">
<% for (Map<String, Object> a : bean.getAgentList()) { %>
            <option value="<%=AjaxText.html(a.get("id"))%>" <%=String.valueOf(a.get("id")).equals(bean.chosen("agent_id")) ? "selected" : ""%>><%=AjaxText.html(a.get("name"))%></option>
<% } %>
          </select>
        </div>
        <div class="form-field">
          <label for="schedule-model">Model:</label>
          <select id="schedule-model" name="model" class="input-field">
<% for (String m : bean.getTextModels()) { %>
            <option value="<%=AjaxText.html(m)%>" <%=m.equals(bean.chosen("model")) ? "selected" : ""%>><%=AjaxText.html(m.replace("::", " · "))%></option>
<% } %>
          </select>
        </div>
        <div class="form-field">
          <label for="schedule-edits"><input type="checkbox" id="schedule-edits" name="edits" value="1" /> May change files of the project without asking</label>
          <p class="admin-note">Its changes can be undone afterwards. Without this the run waits for your answer, on any device. Deleting files and running commands always ask.</p>
        </div>
        <div class="form-field">
          <button type="submit" class="button btn-primary">Add Schedule</button>
        </div>
      </form>
    </div>
<% } %>
  </div>
</div>
</replacehtml>
</ajax>
