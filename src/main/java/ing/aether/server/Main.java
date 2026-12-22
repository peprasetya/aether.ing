package ing.aether.server;

import java.io.File;
import java.io.IOException;
import java.net.BindException;

import ing.aether.Aether;
import ing.aether.web.Resources;

/**
 * Aether without a servlet container:  java -jar aether.war [--port 8080] [--host 127.0.0.1]
 * The launcher at the top of the war calls run with the war; from classes in a folder, main needs --webapp.
 * Data (aether.json and the encrypted .vibed files) is kept in the folder the program is started in.
 */
public class Main
{
  private static final String USAGE =
    "aether.ing " + Aether.version + "\n" +
    "  java -jar aether.war [--port <number>] [--host <address>]\n" +
    "  java -jar aether.war --local <folder> [--port <number>]\n\n" +
    "  --local    work on a folder of this computer, for yourself: no Google login, no setup.\n" +
    "             The address to open is printed; it answers this computer's browser only\n" +
    "  --port     the port to listen on (default 8080, or AETHER_PORT)\n" +
    "  --host     the address to listen on (default 127.0.0.1, or AETHER_HOST); 0.0.0.0 accepts other machines\n" +
    "  --webapp   a folder with the web application's files, when not started from the war\n\n" +
    "Data is kept in the folder the program is started in. The server speaks plain http:\n" +
    "for https, and for signing in from other machines, put a proxy in front of it.\n" +
    "The same aether.war also deploys as ROOT.war into Jetty 12 or Tomcat 10.1 and later.";

  public static void main(String[] args) throws Exception
  {
    run(null, args);
  }

  public static void run(File war, String[] args) throws Exception
  {
    String host = System.getenv("AETHER_HOST") != null ? System.getenv("AETHER_HOST") : "127.0.0.1";
    String port = System.getenv("AETHER_PORT") != null ? System.getenv("AETHER_PORT") : "8080";
    File webapp = null;
    File local = null;
    for (int i = 0; i < args.length; i++)
    {
      String option = args[i];
      if (option.equals("--help") || option.equals("-h")) exit(0, USAGE);
      else if (option.equals("--version")) exit(0, "aether.ing " + Aether.version);
      else if (i + 1 >= args.length) exit(2, "Option " + option + " is not understood.\n\n" + USAGE);
      else if (option.equals("--port")) port = args[++i];
      else if (option.equals("--host")) host = args[++i];
      else if (option.equals("--local")) local = new File(args[++i]);
      else if (option.equals("--webapp")) webapp = new File(args[++i]);
      else exit(2, "Option " + option + " is not understood.\n\n" + USAGE);
    }
    int portNumber = -1;
    try
    {
      portNumber = Integer.parseInt(port.trim());
    }
    catch (NumberFormatException e)
    {
      // Said below
    }
    if (portNumber < 0 || portNumber > 65535) exit(2, "The port must be a number from 0 to 65535, not \"" + port + "\".");
    if (local != null)
    {
      String wrong = ing.aether.LocalMode.start(local, host);
      if (wrong != null) exit(2, wrong);
    }
    Resources resources = null;
    if (webapp != null)
    {
      if (!new File(webapp, "WEB-INF").isDirectory()) exit(2, "No web application in " + webapp.getAbsolutePath() + " (it has no WEB-INF folder).");
      resources = new FolderResources(webapp);
    }
    else if (war != null && war.isFile()) resources = new WarResources(war);
    else if (war != null && war.isDirectory()) resources = new FolderResources(war);
    else exit(2, "Start with  java -jar aether.war , or name the web application's folder with --webapp.");

    HttpServer server = null;
    try
    {
      // The port first: when it is taken, nothing else has been started yet
      server = new HttpServer(host, portNumber, resources);
    }
    catch (BindException e)
    {
      exit(1, "Cannot listen on " + host + ":" + portNumber + " (" + e.getMessage() + "). Is another program using the port? Choose another with --port.");
    }
    catch (IOException e)
    {
      exit(1, "Cannot listen on " + host + ":" + portNumber + ": " + e.getMessage());
    }
    final HttpServer running = server;
    Aether.start(resources);
    Runtime.getRuntime().addShutdownHook(new Thread(() ->
    {
      running.stop();
      Aether.stop();
    }, "aether-shutdown"));
    running.start();
    if (local != null)
    {
      System.out.println("\naether.ing " + Aether.version + " works on " + local.getCanonicalPath() + "\nfor this computer only. Open this address in your browser:\n\n  " + ing.aether.LocalMode.address(running.port()) + "\n\nSettings are kept in " + new File("").getAbsolutePath() + ". Ctrl+C ends it.\n");
      return;
    }
    if (Aether.getProperties(Aether.PropAuth) == null) System.out.println("\nNothing is set up yet. To try aether.ing on this computer, without a login, start it with  --local <folder>\nFor other people and devices, open the address below through https and follow the setup.\n");
    System.out.println("aether.ing is running at http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + running.port() + "/  (data in " + new File("").getAbsolutePath() + ")");
  }

  private static void exit(int code, String message)
  {
    (code == 0 ? System.out : System.err).println(message);
    System.exit(code);
  }
}
