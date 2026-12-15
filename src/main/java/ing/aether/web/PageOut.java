package ing.aether.web;

/** What a page writes to: the whole page is collected first, so an AJAX answer can be wrapped and its length is known. */
public class PageOut
{
  private final StringBuilder text = new StringBuilder(8192);

  public void write(String s)
  {
    text.append(s);
  }

  public void print(String s)
  {
    text.append(s);
  }

  public void print(Object o)
  {
    text.append(o);
  }

  public void print(char[] c)
  {
    text.append(c);
  }

  public void print(char c)
  {
    text.append(c);
  }

  public void print(boolean b)
  {
    text.append(b);
  }

  public void print(int i)
  {
    text.append(i);
  }

  public void print(long l)
  {
    text.append(l);
  }

  public void print(float f)
  {
    text.append(f);
  }

  public void print(double d)
  {
    text.append(d);
  }

  public void println(String s)
  {
    text.append(s).append('\n');
  }

  public void println(Object o)
  {
    text.append(o).append('\n');
  }

  public void println()
  {
    text.append('\n');
  }

  @Override
  public String toString()
  {
    return text.toString();
  }
}
