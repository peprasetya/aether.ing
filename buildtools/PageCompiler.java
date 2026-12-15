import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Turns the pages (*.jsp under src/main/webapp) into plain Java classes at build time, so the war needs no JSP
 * engine. Run by build.sh:  java buildtools/PageCompiler.java <webapp folder> <output folder for sources>
 *
 * "/dynamic/tree.jsp" becomes ing.aether.pages.DynamicTree, an ing.aether.web.Page. It understands exactly what
 * Aether's pages use and stops the build with the file and line for anything else:
 *   <%@page import="a.B,c.*" ...%>      imports (other attributes are ignored: output is always UTF-8)
 *   <jsp:useBean id="bean" scope="request" class="x.Y" />   the typed bean
 *   <% code %>   <%= expression %>   <%-- comment --%>      and text, which is written as it stands
 * Inside a page, "bean", "request" (WebRequest), "response" (WebResponse) and "out" (PageOut) are available.
 */
public class PageCompiler
{
  private static final Pattern USE_BEAN = Pattern.compile("<jsp:useBean\\s+id=\"bean\"\\s+scope=\"request\"\\s+class=\"([\\w.]+)\"\\s*/>");
  private static final Pattern IMPORT = Pattern.compile("\\bimport\\s*=\\s*\"([^\"]*)\"");
  private static final int CHUNK = 4000;

  public static void main(String[] args) throws IOException
  {
    Path webapp = Paths.get(args[0]);
    Path out = Paths.get(args[1]).resolve("ing/aether/pages");
    Files.createDirectories(out);
    List<Path> pages;
    try (Stream<Path> walk = Files.walk(webapp))
    {
      pages = walk.filter(p -> p.toString().endsWith(".jsp")).sorted().collect(Collectors.toList());
    }
    for (Path page : pages)
    {
      String path = "/" + webapp.relativize(page).toString().replace('\\', '/');
      String name = className(path);
      Files.write(out.resolve(name + ".java"), translate(path, name, new String(Files.readAllBytes(page), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
    }
    System.out.println("pages: " + pages.size() + " compiled to Java");
  }

  // "/dynamic/tree.jsp" -> "DynamicTree": the same rule as ing.aether.web.PageRenderer.className
  static String className(String path)
  {
    StringBuilder name = new StringBuilder();
    boolean upper = true;
    for (char c : path.substring(0, path.length() - 4).toCharArray())
    {
      if (!Character.isLetterOrDigit(c))
      {
        upper = true;
        continue;
      }
      name.append(upper ? Character.toUpperCase(c) : c);
      upper = false;
    }
    return name.toString();
  }

  private static String translate(String path, String name, String source)
  {
    List<String> imports = new ArrayList<>();
    StringBuilder body = new StringBuilder();
    String beanClass = null;
    int pos = 0;
    while (pos < source.length())
    {
      int tag = source.indexOf("<%", pos);
      int bean = source.indexOf("<jsp:", pos);
      int next = tag < 0 ? bean : bean < 0 ? tag : Math.min(tag, bean);
      if (next < 0) next = source.length();
      text(body, source.substring(pos, next));
      if (next == source.length()) break;
      int line = 1 + (int) source.substring(0, next).chars().filter(c -> c == '\n').count();
      if (next == bean)
      {
        Matcher m = USE_BEAN.matcher(source);
        if (!m.find(next) || m.start() != next) fail(path, line, "only <jsp:useBean id=\"bean\" scope=\"request\" class=\"...\" /> is understood");
        if (beanClass != null) fail(path, line, "a page has one bean");
        beanClass = m.group(1);
        pos = m.end();
        continue;
      }
      boolean comment = source.startsWith("<%--", next);
      int end = source.indexOf(comment ? "--%>" : "%>", next);
      if (end < 0) fail(path, line, "this tag is never closed");
      pos = end + (comment ? 4 : 2);
      if (comment) continue;
      char kind = next + 2 < source.length() ? source.charAt(next + 2) : ' ';
      String inner = source.substring(next + (kind == '@' || kind == '=' || kind == '!' ? 3 : 2), end);
      if (kind == '!') fail(path, line, "declarations (<%! %>) are not understood: put the method in the bean");
      else if (kind == '@')
      {
        if (!inner.trim().startsWith("page")) fail(path, line, "only the page directive is understood");
        Matcher m = IMPORT.matcher(inner);
        while (m.find()) for (String one : m.group(1).split(",")) if (!one.trim().isEmpty()) imports.add(one.trim());
      }
      else if (kind == '=') body.append("    out.print(").append(inner.trim()).append("); // ").append(path).append(':').append(line).append('\n');
      else body.append("    // ").append(path).append(':').append(line).append('\n').append(inner).append('\n');
    }
    if (beanClass == null) fail(path, 1, "the page names no bean (<jsp:useBean ... />)");
    StringBuilder java = new StringBuilder();
    java.append("// Generated by buildtools/PageCompiler.java from src/main/webapp").append(path).append(": change that file, not this one\n");
    java.append("package ing.aether.pages;\n\n");
    for (String one : imports) java.append("import ").append(one).append(";\n");
    java.append("\n@SuppressWarnings({\"unused\", \"unchecked\", \"rawtypes\"})\npublic final class ").append(name).append(" implements ing.aether.web.Page\n{\n");
    java.append("  @Override\n  public void render(ing.aether.beans.BeanObject pageBean, ing.aether.web.WebRequest request, ing.aether.web.WebResponse response, ing.aether.web.PageOut out) throws Exception\n  {\n");
    java.append("    ").append(beanClass).append(" bean = pageBean != null ? (").append(beanClass).append(") pageBean : new ").append(beanClass).append("();\n");
    java.append(body);
    java.append("  }\n}\n");
    return java.toString();
  }

  // Text between the tags, as Java string constants (a constant has a size limit, so long text is cut up)
  private static void text(StringBuilder body, String text)
  {
    for (int at = 0; at < text.length();)
    {
      int end = Math.min(text.length(), at + CHUNK);
      // Not between the two halves of a character outside the basic plane
      if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
      body.append("    out.write(\"");
      for (int i = at; i < end; i++)
      {
        char c = text.charAt(i);
        if (c == '"') body.append("\\\"");
        else if (c == '\\') body.append("\\\\");
        else if (c == '\n') body.append("\\n");
        else if (c == '\r') body.append("\\r");
        else if (c == '\t') body.append("\\t");
        else if (c < 0x20 || c > 0x7e) body.append(String.format("\\u%04x", (int) c));
        else body.append(c);
      }
      body.append("\");\n");
      at = end;
    }
  }

  private static void fail(String path, int line, String why)
  {
    System.err.println("PageCompiler: " + path + ":" + line + ": " + why);
    System.exit(1);
  }
}
