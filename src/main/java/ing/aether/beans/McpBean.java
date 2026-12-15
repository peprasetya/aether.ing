package ing.aether.beans;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ing.aether.Aether;
import ing.aether.CommandRegister;
import ing.aether.data.UserSettings;
import ing.aether.tools.ai.McpClient;

// The "MCP servers" dialog: the user's own list, kept in aether.ing.setting.json in their Drive; a server's access
// token goes to the encrypted .vibed file and is never shown again
@CommandRegister(value=McpBean.COMMAND, accessType=1, createSession=true, preventCache=true, postOnly=true)
public class McpBean extends BeanObject
{
  public static final String COMMAND="mcp";

  private String action;
  private String value;
  private String mcpname;
  private String mcpurl;
  private String mcptoken;
  private String mcptrusted;
  private List<Map<String, Object>> servers = new ArrayList<>();

  public void setAction(String action){this.action=action;}
  public void setValue(String value){this.value=value;}
  public void setMcpname(String mcpname){this.mcpname=mcpname;}
  public void setMcpurl(String mcpurl){this.mcpurl=mcpurl;}
  public void setMcptoken(String mcptoken){this.mcptoken=mcptoken;}
  public void setMcptrusted(String mcptrusted){this.mcptrusted=mcptrusted;}

  public String getMcpname(){return mcpname;}
  public String getMcpurl(){return mcpurl;}
  public List<Map<String, Object>> getServers(){return servers;}

  public boolean hasToken(String name)
  {
    return UserSettings.getMcpToken((String)session.getAttribute(Aether.SessionAccountID), name)!=null;
  }

  @Override
  protected void processData()
  {
    String issSubId=(String)session.getAttribute(Aether.SessionAccountID);
    String email=(String)session.getAttribute(Aether.SessionEmail);
    UserSettings.ensureLoaded(issSubId, email);

    if ("addServer".equals(action))
    {
      try
      {
        String name=mcpname==null ? "" : mcpname.trim();
        String url=mcpurl==null ? "" : mcpurl.trim();
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9 _-]{0,23}")) throw new Exception("Give the server a short name: letters, digits, spaces, - and _ (at most 24)");
        if (url.isEmpty()) throw new Exception("The server's address is required");
        // Two names the model could not tell apart ("My Server", "my_server") cannot both exist
        for (Map<String, Object> other:UserSettings.getMcpServers(issSubId))
        {
          String otherName=String.valueOf(other.get("name"));
          if (!otherName.equals(name) && otherName.replaceAll("[^A-Za-z0-9_-]", "_").equalsIgnoreCase(name.replaceAll("[^A-Za-z0-9_-]", "_"))) throw new Exception("The name is too close to your server \""+otherName+"\"");
        }
        McpClient.checkAddress(url, isAdmin());

        Map<String, Object> cfg=new HashMap<>();
        cfg.put("name", name);
        cfg.put("url", url);
        cfg.put("trusted", "1".equals(mcptrusted));
        UserSettings.addMcpServer(issSubId, cfg, mcptoken);
        McpClient.forget(issSubId, name);
        success=true;
        try
        {
          int count=McpClient.probe(session, cfg);
          message="Server added: it offers "+count+(count==1 ? " tool" : " tools");
          mcpname=null;
          mcpurl=null;
        } catch (Exception e)
        {
          // Kept all the same: the server may only be down for the moment
          success=false;
          message="Server saved, but it does not answer yet: "+e.getMessage();
        }
      } catch (Exception e) { success=false; message="Not added: "+e.getMessage(); }
      mcptoken=null;
    }
    else if ("removeServer".equals(action) && value!=null)
    {
      try
      {
        UserSettings.removeMcpServer(issSubId, value);
        McpClient.forget(issSubId, value);
        success=true;
        message="Server removed";
      } catch (Exception e) { success=false; message="Not removed: "+e.getMessage(); }
    }
    servers=UserSettings.getMcpServers(issSubId);
  }
}
