package ing.aether.beans;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ing.aether.CommandRegister;
import ing.aether.data.FileProvider;
import ing.aether.data.FileProviderRegistry;
import ing.aether.data.FileSearch;
import ing.aether.data.PathMap;

/**
 * Finds files by name or by text (see FileSearch): in the working directory, or in all storages when there is none or
 * the user wants it so. searchArrived in scriptlib.js shows what search.jsp hands over.
 */
@CommandRegister(value="search", accessType=1, createSession=true, preventCache=true)
public class SearchBean extends BeanObject
{
  private String q = "";
  private String mode = "name";
  private String turn = "";
  private boolean everywhere = false;
  private final Map<String, Object> answer = new HashMap<>();

  public void setQ(String q)
  {
    this.q = q;
  }

  // "name" or "text"
  public void setMode(String mode)
  {
    this.mode = mode;
  }

  // Handed back, so the page can tell the answer to its last question from an older one
  public void setTurn(String turn)
  {
    this.turn = turn;
  }

  public void setEverywhere(String everywhere)
  {
    this.everywhere = "1".equals(everywhere);
  }

  public Map<String, Object> getAnswer()
  {
    return answer;
  }

  @Override
  protected void processData()
  {
    List<Object> hits = new ArrayList<>();
    List<String> problems = new ArrayList<>();
    boolean partial = false;
    String wd = (String) session.getAttribute("workingDirectory");
    boolean all = everywhere || wd == null;
    List<String> places = new ArrayList<>();
    if (all) places.addAll(FileProviderRegistry.getProviderNames(session));
    else places.add(wd);
    if (!q.trim().isEmpty()) for (String place : places)
    {
      PathMap map = new PathMap("x/" + place, session);
      FileProvider provider = map.getProvider();
      if (provider == null) continue;
      try
      {
        FileSearch.Result found = "text".equals(mode) ? FileSearch.text(provider, map.getSuffix(), q) : FileSearch.names(provider, map.getSuffix(), q);
        for (FileSearch.Hit h : found.hits) hits.add(h.toMap(map.getLibrary()));
        partial |= found.partial;
      }
      catch (Exception e)
      {
        problems.add(map.getLibrary() + ": " + e.getMessage());
        System.out.println("WARN: search in " + map.getLibrary() + " failed: " + e);
      }
    }
    answer.put("q", q);
    answer.put("mode", mode);
    answer.put("turn", turn);
    answer.put("everywhere", all);
    answer.put("project", wd);
    answer.put("partial", partial);
    answer.put("problems", problems);
    answer.put("hits", hits);
  }
}
