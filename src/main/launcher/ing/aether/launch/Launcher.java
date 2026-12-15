package ing.aether.launch;

import java.io.File;
import java.lang.reflect.InvocationTargetException;

/**
 * What  java -jar aether.war  starts. A war keeps its classes in WEB-INF/classes and its libraries in
 * WEB-INF/lib, where Java does not look: this class, at the top of the war, makes them loadable and hands over
 * to ing.aether.server.Main. Inside a servlet container it is never used.
 */
public class Launcher
{
  public static void main(String[] args) throws Exception
  {
    File war = new File(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    // The platform loader as parent: nothing else from the top of the war is meant to be loaded as a class
    ClassLoader loader = new WarClassLoader(war, ClassLoader.getPlatformClassLoader());
    Thread.currentThread().setContextClassLoader(loader);
    try
    {
      loader.loadClass("ing.aether.server.Main").getMethod("run", File.class, String[].class).invoke(null, war, args);
    }
    catch (InvocationTargetException e)
    {
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      System.err.println("aether.ing did not start: " + cause);
      cause.printStackTrace();
      System.exit(1);
    }
  }
}
