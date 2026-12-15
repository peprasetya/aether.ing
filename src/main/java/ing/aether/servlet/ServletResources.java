package ing.aether.servlet;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import ing.aether.web.Resources;
import jakarta.servlet.ServletContext;

/** The web application's files as the container gives them: this also works when the war is not unpacked. */
public class ServletResources implements Resources
{
  private final ServletContext context;

  public ServletResources(ServletContext context)
  {
    this.context = context;
  }

  @Override
  public InputStream open(String path) throws IOException
  {
    return context.getResourceAsStream(path);
  }

  @Override
  public List<String> list(String folder)
  {
    List<String> files = new ArrayList<>();
    Set<String> paths = context.getResourcePaths(folder.endsWith("/") ? folder : folder + "/");
    if (paths != null) for (String path : paths) if (!path.endsWith("/")) files.add(path);
    Collections.sort(files);
    return files;
  }

  @Override
  public long lastModified(String path)
  {
    try
    {
      URL url = context.getResource(path);
      return url == null ? 0 : url.openConnection().getLastModified();
    }
    catch (IOException e)
    {
      return 0;
    }
  }
}
