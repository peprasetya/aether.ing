package ing.aether.server;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import ing.aether.web.Resources;

/** The web application's files read straight from aether.war: nothing is unpacked. */
class WarResources implements Resources
{
  private final JarFile war;

  WarResources(File file) throws IOException
  {
    this.war = new JarFile(file);
  }

  private JarEntry entry(String path)
  {
    if (path.contains("..") && ing.aether.web.Dispatcher.climbs(path)) return null;
    JarEntry entry = war.getJarEntry(path.startsWith("/") ? path.substring(1) : path);
    return entry == null || entry.isDirectory() ? null : entry;
  }

  @Override
  public InputStream open(String path) throws IOException
  {
    JarEntry entry = entry(path);
    return entry == null ? null : war.getInputStream(entry);
  }

  @Override
  public List<String> list(String folder)
  {
    List<String> files = new ArrayList<>();
    String prefix = (folder.startsWith("/") ? folder.substring(1) : folder) + (folder.endsWith("/") ? "" : "/");
    for (Enumeration<JarEntry> entries = war.entries(); entries.hasMoreElements();)
    {
      String name = entries.nextElement().getName();
      if (name.startsWith(prefix) && !name.endsWith("/") && name.indexOf('/', prefix.length()) < 0) files.add("/" + name);
    }
    Collections.sort(files);
    return files;
  }

  @Override
  public long lastModified(String path)
  {
    JarEntry entry = entry(path);
    return entry == null ? 0 : Math.max(0, entry.getTime());
  }
}
