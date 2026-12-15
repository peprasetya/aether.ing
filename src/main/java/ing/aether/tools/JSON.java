package ing.aether.tools;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aether's own JSON reader and writer. It has the shape of the class it replaced (ing.aether.tools.JSON),
 * so the callers did not change: new JSON().parse(new JSON.ReaderSource(reader)) and new JSON().toJSON(object).
 *
 * Reading gives the same types as before, which the whole application casts to:
 * an object is a HashMap<String, Object>, an array an Object[], a whole number a Long, any other number a Double,
 * then String, Boolean and null. Like the old class it also accepts comments, a comma before a closing bracket
 * and undefined / NaN (both read as null), because hand-edited config files and model answers contain them.
 * Otherwise it is strict: text the old class read by accident ("[1 2]", an unclosed string, "--1") is refused.
 *
 * Writing takes maps, collections, arrays, numbers, booleans and strings; anything else is written as its
 * toString() text. Text keeps its characters as they are: only the quote, the backslash and control characters
 * are escaped.
 *
 * An instance holds no state, so one may be shared between threads.
 */
public class JSON
{
  private static final int MAX_DEPTH = 512;

  /** Where parse reads from. */
  public interface Source
  {
    boolean hasNext();
    char next();
    char peek();
  }

  public static class ReaderSource implements Source
  {
    private final Reader reader;
    private int ahead = -2; // -2: nothing read ahead yet, -1: end

    public ReaderSource(Reader reader)
    {
      this.reader = reader;
    }

    private int ahead()
    {
      if (ahead == -2)
      {
        try
        {
          ahead = reader.read();
        }
        catch (IOException e)
        {
          throw new IllegalStateException(e);
        }
      }
      return ahead;
    }

    @Override
    public boolean hasNext()
    {
      return ahead() >= 0;
    }

    @Override
    public char next()
    {
      int c = ahead();
      if (c < 0) throw new IllegalStateException("unexpected end of JSON");
      ahead = -2;
      return (char) c;
    }

    @Override
    public char peek()
    {
      int c = ahead();
      if (c < 0) throw new IllegalStateException("unexpected end of JSON");
      return (char) c;
    }
  }

  public static class StringSource implements Source
  {
    private final CharSequence text;
    private int at = 0;

    public StringSource(CharSequence text)
    {
      this.text = text;
    }

    @Override
    public boolean hasNext()
    {
      return at < text.length();
    }

    @Override
    public char next()
    {
      if (at >= text.length()) throw new IllegalStateException("unexpected end of JSON");
      return text.charAt(at++);
    }

    @Override
    public char peek()
    {
      if (at >= text.length()) throw new IllegalStateException("unexpected end of JSON");
      return text.charAt(at);
    }
  }

  // ---------- reading ----------

  /** The first value in the source; null when it holds nothing but blanks and comments. */
  public Object parse(Source source)
  {
    if (!skip(source)) return null;
    return value(source, 0);
  }

  public Object fromJSON(CharSequence text)
  {
    return parse(new StringSource(text));
  }

  // Passes blanks and comments; false at the end of the source
  private static boolean skip(Source source)
  {
    while (source.hasNext())
    {
      char c = source.peek();
      if (c == '/')
      {
        source.next();
        char kind = source.next();
        if (kind == '/')
        {
          while (source.hasNext() && source.peek() != '\n' && source.peek() != '\r') source.next();
        }
        else if (kind == '*')
        {
          char before = 0;
          while (true)
          {
            char now = source.next();
            if (before == '*' && now == '/') break;
            before = now;
          }
        }
        else throw new IllegalStateException("unexpected '/" + kind + "' in JSON");
      }
      else if (Character.isWhitespace(c)) source.next();
      else return true;
    }
    return false;
  }

  private Object value(Source source, int depth)
  {
    if (depth > MAX_DEPTH) throw new IllegalStateException("JSON is nested too deeply");
    if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
    char c = source.peek();
    switch (c)
    {
      case '{': return object(source, depth);
      case '[': return array(source, depth);
      case '"': return string(source);
      case '-': return number(source);
      case 't': word(source, "true"); return Boolean.TRUE;
      case 'f': word(source, "false"); return Boolean.FALSE;
      case 'n': word(source, "null"); return null;
      case 'u': word(source, "undefined"); return null;
      case 'N': word(source, "NaN"); return null;
      default:
        if (c >= '0' && c <= '9') return number(source);
        throw new IllegalStateException("unexpected '" + c + "' in JSON");
    }
  }

  private static void word(Source source, String word)
  {
    for (int i = 0; i < word.length(); i++)
    {
      if (!source.hasNext() || source.next() != word.charAt(i)) throw new IllegalStateException("expected '" + word + "' in JSON");
    }
  }

  private Map<String, Object> object(Source source, int depth)
  {
    source.next();
    Map<String, Object> map = new HashMap<>();
    if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
    if (source.peek() == '}')
    {
      source.next();
      return map;
    }
    while (true)
    {
      if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
      char quote = source.peek();
      if (quote == '}' && !map.isEmpty())
      {
        source.next();
        return map;
      }
      if (quote != '"') throw new IllegalStateException("expected a name but found '" + quote + "' in JSON");
      String name = string(source);
      if (!skip(source) || source.next() != ':') throw new IllegalStateException("expected ':' after \"" + name + "\" in JSON");
      map.put(name, value(source, depth + 1));
      if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
      char c = source.next();
      if (c == '}') return map;
      if (c != ',') throw new IllegalStateException("expected ',' or '}' but found '" + c + "' in JSON");
    }
  }

  private Object[] array(Source source, int depth)
  {
    source.next();
    List<Object> list = new ArrayList<>();
    if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
    if (source.peek() == ']')
    {
      source.next();
      return new Object[0];
    }
    while (true)
    {
      if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
      if (source.peek() == ']' && !list.isEmpty())
      {
        source.next();
        return list.toArray();
      }
      list.add(value(source, depth + 1));
      if (!skip(source)) throw new IllegalStateException("unexpected end of JSON");
      char c = source.next();
      if (c == ']') return list.toArray();
      if (c != ',') throw new IllegalStateException("expected ',' or ']' but found '" + c + "' in JSON");
    }
  }

  private static String string(Source source)
  {
    source.next();
    StringBuilder sb = new StringBuilder();
    while (true)
    {
      char c = source.next();
      if (c == '"') return sb.toString();
      if (c != '\\')
      {
        sb.append(c);
        continue;
      }
      char e = source.next();
      switch (e)
      {
        case 'n': sb.append('\n'); break;
        case 'r': sb.append('\r'); break;
        case 't': sb.append('\t'); break;
        case 'f': sb.append('\f'); break;
        case 'b': sb.append('\b'); break;
        case 'u':
          int code = 0;
          for (int i = 0; i < 4; i++)
          {
            int digit = Character.digit(source.next(), 16);
            if (digit < 0) throw new IllegalStateException("bad \\u escape in JSON");
            code = code * 16 + digit;
          }
          sb.append((char) code);
          break;
        default: sb.append(e);
      }
    }
  }

  // A whole number that fits is a Long; one with a fraction or an exponent, or too large, is a Double
  private static Number number(Source source)
  {
    StringBuilder sb = new StringBuilder();
    boolean whole = true;
    while (source.hasNext())
    {
      char c = source.peek();
      if (c >= '0' && c <= '9') sb.append(c);
      else if (c == '-' || c == '+') sb.append(c);
      else if (c == '.' || c == 'e' || c == 'E')
      {
        sb.append(c);
        whole = false;
      }
      else break;
      source.next();
    }
    String text = sb.toString();
    try
    {
      if (whole)
      {
        try
        {
          return Long.valueOf(text);
        }
        catch (NumberFormatException tooLarge)
        {
          return Double.valueOf(text);
        }
      }
      return Double.valueOf(text);
    }
    catch (NumberFormatException e)
    {
      throw new IllegalStateException("bad number '" + text + "' in JSON");
    }
  }

  // ---------- writing ----------

  public String toJSON(Object object)
  {
    StringBuilder sb = new StringBuilder();
    append(sb, object);
    return sb.toString();
  }

  public void append(StringBuilder sb, Object object)
  {
    if (object == null) sb.append("null");
    else if (object instanceof Map) appendMap(sb, (Map<?, ?>) object);
    else if (object instanceof Collection) appendArray(sb, (Collection<?>) object);
    else if (object.getClass().isArray()) appendArray(sb, object);
    else if (object instanceof Number) appendNumber(sb, (Number) object);
    else if (object instanceof Boolean) sb.append(((Boolean) object).booleanValue() ? "true" : "false");
    else appendString(sb, object.toString());
  }

  private void appendMap(StringBuilder sb, Map<?, ?> map)
  {
    sb.append('{');
    boolean first = true;
    for (Map.Entry<?, ?> e : map.entrySet())
    {
      if (!first) sb.append(',');
      first = false;
      appendString(sb, String.valueOf(e.getKey()));
      sb.append(':');
      append(sb, e.getValue());
    }
    sb.append('}');
  }

  private void appendArray(StringBuilder sb, Collection<?> items)
  {
    sb.append('[');
    boolean first = true;
    for (Object item : items)
    {
      if (!first) sb.append(',');
      first = false;
      append(sb, item);
    }
    sb.append(']');
  }

  private void appendArray(StringBuilder sb, Object array)
  {
    sb.append('[');
    int length = Array.getLength(array);
    for (int i = 0; i < length; i++)
    {
      if (i > 0) sb.append(',');
      append(sb, Array.get(array, i));
    }
    sb.append(']');
  }

  // JSON has no word for "not a number" or infinity: they are written as null, which every reader accepts
  private static void appendNumber(StringBuilder sb, Number number)
  {
    if (number instanceof Double && (((Double) number).isNaN() || ((Double) number).isInfinite())) sb.append("null");
    else if (number instanceof Float && (((Float) number).isNaN() || ((Float) number).isInfinite())) sb.append("null");
    else sb.append(number);
  }

  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private static void appendString(StringBuilder sb, String text)
  {
    sb.append('"');
    for (int i = 0; i < text.length(); i++)
    {
      char c = text.charAt(i);
      switch (c)
      {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        case '\f': sb.append("\\f"); break;
        case '\b': sb.append("\\b"); break;
        default:
          if (c < 0x20 || c == 0x7f) sb.append("\\u00").append(HEX[c >> 4]).append(HEX[c & 15]);
          else sb.append(c);
      }
    }
    sb.append('"');
  }
}
