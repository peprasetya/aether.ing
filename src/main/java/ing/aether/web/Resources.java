package ing.aether.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * The files of the web application (what is inside aether.war), wherever they are: a container's unpacked
 * folder, the war file itself when Aether runs alone. Paths start with "/", as in "/WEB-INF/agents/coder.json".
 */
public interface Resources
{
  // Null when there is no such file
  InputStream open(String path) throws IOException;
  // The files directly in a folder, as full paths; empty when there is no such folder
  List<String> list(String folder);
  // Milliseconds, 0 when unknown
  long lastModified(String path);
}
