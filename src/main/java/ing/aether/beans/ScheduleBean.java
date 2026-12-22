package ing.aether.beans;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ing.aether.Aether;
import ing.aether.CommandRegister;
import ing.aether.data.UserSettings;
import ing.aether.tools.ai.LlmProviders;
import ing.aether.tools.ai.run.Scheduler;

/** The Schedules dialog: AI runs that start by themselves in the project that is open (see Scheduler). */
@CommandRegister(value=ScheduleBean.COMMAND, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class ScheduleBean extends BeanObject
{
  public static final String COMMAND = "schedule";
  private static final int MAX_SCHEDULES = 20;

  private String action, id, name, prompt, agent, model, days, time, zone;
  private boolean edits = false;
  private List<Map<String, Object>> schedules = new ArrayList<>();

  public void setAction(String action) { this.action = action; }
  public void setId(String id) { this.id = id; }
  public void setName(String name) { this.name = name; }
  public void setPrompt(String prompt) { this.prompt = prompt; }
  public void setAgent(String agent) { this.agent = agent; }
  public void setModel(String model) { this.model = model; }
  public void setDays(String days) { this.days = days; }
  public void setTime(String time) { this.time = time; }
  public void setZone(String zone) { this.zone = zone; }
  public void setEdits(String edits) { this.edits = "1".equals(edits); }

  public String getName() { return name; }
  public String getPrompt() { return prompt; }
  public List<Map<String, Object>> getSchedules() { return schedules; }

  // The text of the last message, offered as what to do
  public String getProject()
  {
    return (String) session.getAttribute("workingDirectory");
  }

  public List<String> getTextModels()
  {
    return LlmProviders.filterKind(models, LlmProviders.KindText);
  }

  public String chosen(String key)
  {
    return aiConfig == null || aiConfig.get(key) == null ? "" : aiConfig.get(key);
  }

  public boolean isHere(Map<String, Object> schedule)
  {
    return Scheduler.serverId().equals(schedule.get("server"));
  }

  public String next(Map<String, Object> schedule)
  {
    long at = Scheduler.nextOf((String) session.getAttribute(Aether.SessionAccountID), String.valueOf(schedule.get("id")));
    if (at == 0 || at == Long.MAX_VALUE) return "";
    java.time.ZonedDateTime when = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.of(String.valueOf(schedule.get("zone"))));
    return when.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.ENGLISH));
  }

  @Override
  protected void processData()
  {
    String user = (String) session.getAttribute(Aether.SessionAccountID);
    String email = (String) session.getAttribute(Aether.SessionEmail);
    UserSettings.ensureLoaded(user, email);
    loadAIData();
    try
    {
      if ("add".equals(action)) add(user);
      else if ("remove".equals(action))
      {
        List<Map<String, Object>> all = UserSettings.getSchedules(user);
        if (all.removeIf(s -> String.valueOf(s.get("id")).equals(id))) UserSettings.saveSchedules(user, all);
        message = "Schedule removed";
      }
      else if ("toggle".equals(action))
      {
        List<Map<String, Object>> all = UserSettings.getSchedules(user);
        for (Map<String, Object> s : all) if (String.valueOf(s.get("id")).equals(id)) s.put("enabled", Boolean.FALSE.equals(s.get("enabled")));
        UserSettings.saveSchedules(user, all);
      }
      else if ("run".equals(action))
      {
        for (Map<String, Object> s : UserSettings.getSchedules(user)) if (String.valueOf(s.get("id")).equals(id))
        {
          if (Scheduler.run(session, user, s) == null) throw new Exception("the run did not start");
          message = "Started: it works in a chat of its own, see the list of agent runs";
        }
      }
      success = true;
    }
    catch (Exception e)
    {
      message = "Error: " + (e.getMessage() == null ? e.toString() : e.getMessage());
    }
    if (action != null) Scheduler.sync(user, email, (String) session.getAttribute(Aether.SessionLoginProvider));
    schedules = UserSettings.getSchedules(user);
  }

  private void add(String user) throws Exception
  {
    if (getProject() == null) throw new Exception("open a project folder first");
    if (name == null || name.trim().isEmpty() || prompt == null || prompt.trim().isEmpty()) throw new Exception("a name and what to do are needed");
    if (time == null || !time.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw new Exception("the time is not one");
    if (ing.aether.tools.ai.AgentWorker.findAgent(agent) == null) throw new Exception("there is no such agent");
    if (!models.contains(model)) throw new Exception("there is no such model");
    List<Map<String, Object>> all = UserSettings.getSchedules(user);
    if (all.size() >= MAX_SCHEDULES) throw new Exception("there can be " + MAX_SCHEDULES + " schedules at most");
    Map<String, Object> s = new HashMap<>();
    s.put("id", UUID.randomUUID().toString());
    s.put("name", name.trim());
    s.put("prompt", prompt.trim());
    s.put("agent", agent);
    s.put("model", model);
    s.put("thinking", chosen("thinking_mode").isEmpty() ? null : chosen("thinking_mode"));
    s.put("workingDir", getProject());
    s.put("days", days == null ? "daily" : days);
    s.put("time", time);
    s.put("zone", java.time.ZoneId.getAvailableZoneIds().contains(String.valueOf(zone)) ? zone : java.time.ZoneId.systemDefault().getId());
    s.put("edits", edits);
    s.put("enabled", Boolean.TRUE);
    s.put("server", Scheduler.serverId());
    Scheduler.next(s, System.currentTimeMillis()); // says when the days make no sense
    all.add(s);
    UserSettings.saveSchedules(user, all);
    message = "Schedule added";
    name = null;
    prompt = null;
  }
}
