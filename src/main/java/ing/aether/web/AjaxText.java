package ing.aether.web;

/**
 * What every AJAX answer (the pages under /dynamic) goes through before it is sent: the content of
 * <replacehtml> and <script> is wrapped in CDATA, so the pages write plain HTML and JavaScript, and a bean's
 * message is added as <message> for the client's toast.
 */
public class AjaxText
{
  public static final String EMPTY = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?><ajax></ajax>";

  public static String wrap(String data)
  {
    if (data == null || data.isEmpty())
    {
      return "";
    }

    StringBuilder sb = new StringBuilder(data.length() + 256);
    int start = 0;
    int cursor = 0;
    String[] tags = {"replacehtml", "script"};

    while (cursor < data.length())
    {
      int begin = -1;
      String utag = null;

      for (String tag : tags)
      {
        int pos = data.indexOf("<" + tag, cursor);
        if (pos != -1 && (begin == -1 || pos < begin))
        {
          int next = pos + tag.length() + 1;
          if (next < data.length())
          {
            char c = data.charAt(next);
            if (c == ' ' || c == '>')
            {
              begin = pos;
              utag = tag;
            }
          }
        }
      }

      if (begin == -1)
      {
        break;
      }

      sb.append(data, start, begin);

      int end = -1;
      boolean inQuote = false;
      char quoteChar = 0;
      for (int i = begin; i < data.length(); i++)
      {
        char ch = data.charAt(i);
        if ((ch == '"' || ch == '\'') && (i == begin || data.charAt(i - 1) != '\\'))
        {
          if (!inQuote)
          {
            inQuote = true;
            quoteChar = ch;
          }
          else if (ch == quoteChar) inQuote = false;
        }
        if (ch == '>' && !inQuote)
        {
          end = i;
          break;
        }
      }

      if (end == -1)
      {
        System.out.println("AjaxWrapper Error: Malformed tag at index " + begin + ". Missing '>'");
        start = begin;
        break;
      }
      sb.append(data, begin, end + 1);

      String closeTag = "</" + utag + ">";
      int closePos = data.indexOf(closeTag, end);
      if (closePos == -1)
      {
        System.out.println("AjaxWrapper Error: Missing closing tag " + closeTag + " for tag at index " + begin);
        start = end + 1;
        cursor = start;
        continue;
      }

      sb.append("<![CDATA[");
      sb.append(data.substring(end + 1, closePos).replace(GUARDED, "</").replace("]]>", "]]]]><![CDATA[>"));
      sb.append("]]>");

      start = closePos;
      cursor = closePos;
    }

    sb.append(data, start, data.length());
    return sb.toString();
  }

  // How text() writes "</" so that wrap() does not take it for the end of an element
  private static final String GUARDED = "<\u0000/";

  // Text that is not Aether's own (the content of a file), to be placed inside <replacehtml> as it is: whatever it
  // holds, it cannot end the element and add a <script> or <replacehtml> of its own. wrap() puts it back unchanged
  public static String text(String value)
  {
    if (value == null) return "";
    return value.replace("\u0000", "").replace("</", GUARDED);
  }

  // A name that is not Aether's own (a file, a folder, a parameter) for HTML text or an attribute value: shown as
  // written, never read as markup
  public static String html(Object value)
  {
    if (value == null) return "";
    return String.valueOf(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
  }

  // A value (text, map, list) as a JavaScript literal inside a page's <script>: nothing in it can end the script,
  // and characters XML cannot carry, or would change on the way (a carriage return), arrive as they are
  public static String script(Object value)
  {
    String json = new ing.aether.tools.JSON().toJSON(value);
    StringBuilder out = new StringBuilder(json.length() + 64);
    for (int i = 0; i < json.length(); i++)
    {
      char c = json.charAt(i);
      boolean paired = Character.isHighSurrogate(c) ? i + 1 < json.length() && Character.isLowSurrogate(json.charAt(i + 1)) : Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(json.charAt(i - 1));
      if (c == '<' || c == '\u2028' || c == '\u2029' || c >= '\ufffe' || (Character.isSurrogate(c) && !paired)) out.append(String.format("\\u%04x", (int) c));
      else out.append(c);
    }
    return out.toString();
  }

  // The bean's message as the first element of <ajax>
  public static String withMessage(String data, String text)
  {
    if (text == null || text.isEmpty()) return data;
    String message = "<message>" + xmlText(text) + "</message>";
    int ajaxPos = data.indexOf("<ajax>");
    if (ajaxPos != -1) return data.substring(0, ajaxPos + 6) + message + data.substring(ajaxPos + 6);
    System.out.println("AjaxModifier: Missing <ajax> tag in response");
    return data;
  }

  // A message can hold anything (a file name, a server's error) and the CDATA wrapping does not cover this element:
  // one raw "&" or "<" makes the whole answer unreadable, scripts included. Control characters XML cannot carry are dropped
  private static String xmlText(String text)
  {
    return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
