package ing.aether.data;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * A text file as it lies in the storage: its text together with the encoding it is written in, so that saving it
 * again changes only what was edited. Files are UTF-8 nearly always; one that is not would otherwise have every
 * accented letter replaced by the first save.
 */
public class TextFile
{
  public static final String UTF8 = "UTF-8";
  // Larger files are not for a text editor in a browser
  public static final long MAX_BYTES = 10L * 1024 * 1024;
  // How much of a file is looked at to tell text from binary
  private static final int PROBE_BYTES = 8000;
  // Saving one file is one step (look at the version, write, take the new version); files share a few locks
  private static final Object[] LOCKS = new Object[64];
  static { for (int i = 0; i < LOCKS.length; i++) LOCKS[i] = new Object(); }

  // The text, line ends and byte order mark included
  public final String text;
  public final String charset;

  private TextFile(String text, String charset)
  {
    this.text = text;
    this.charset = charset;
  }

  public static Object lock(FileProvider provider, String path)
  {
    return LOCKS[Math.floorMod((provider.getProviderId() + "|" + provider.getRootDisplayName() + "|" + path).hashCode(), LOCKS.length)];
  }

  public static TextFile read(FileProvider provider, String path) throws Exception
  {
    try (InputStream is = provider.getInputStream(path))
    {
      return decode(is.readAllBytes());
    }
  }

  // Null when the bytes are not text
  public static TextFile decode(byte[] bytes)
  {
    if (bytes.length >= 2 && bytes.length % 2 == 0)
    {
      int mark = (bytes[0] & 0xff) << 8 | bytes[1] & 0xff;
      if (mark == 0xfffe || mark == 0xfeff)
      {
        String name = mark == 0xfffe ? "UTF-16LE" : "UTF-16BE";
        String wide = strict(bytes, Charset.forName(name));
        if (wide != null) return new TextFile(wide, name);
      }
    }
    if (isBinary(bytes)) return null;
    String text = strict(bytes, StandardCharsets.UTF_8);
    if (text != null) return new TextFile(text, UTF8);
    text = strict(bytes, Charset.forName("windows-1252"));
    if (text != null) return new TextFile(text, "windows-1252");
    // Every byte is a character here, so nothing is lost whatever the file really is
    return new TextFile(new String(bytes, StandardCharsets.ISO_8859_1), "ISO-8859-1");
  }

  private static boolean isBinary(byte[] bytes)
  {
    int end = Math.min(bytes.length, PROBE_BYTES);
    for (int i = 0; i < end; i++) if (bytes[i] == 0) return true;
    return false;
  }

  private static String strict(byte[] bytes, Charset charset)
  {
    try
    {
      return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }
    catch (CharacterCodingException e)
    {
      return null;
    }
  }

  // The bytes to store. A character the file's encoding does not have is an error, never a question mark in the file
  public static byte[] encode(String text, String charset) throws EncodingException
  {
    Charset target = charset == null || charset.isEmpty() ? StandardCharsets.UTF_8 : Charset.forName(charset);
    if (target.equals(StandardCharsets.UTF_8)) return text.getBytes(StandardCharsets.UTF_8);
    CharsetEncoder encoder = target.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
    try
    {
      ByteBuffer out = encoder.encode(CharBuffer.wrap(text));
      byte[] bytes = new byte[out.remaining()];
      out.get(bytes);
      return bytes;
    }
    catch (CharacterCodingException e)
    {
      String missing = "";
      for (int i = 0; i < text.length() && missing.isEmpty(); )
      {
        int c = text.codePointAt(i);
        String one = new String(Character.toChars(c));
        if (!target.newEncoder().canEncode(one)) missing = one;
        i += one.length();
      }
      throw new EncodingException("This file is stored as " + target.name() + ", which has no \"" + missing + "\"");
    }
  }

  public static byte[] write(FileProvider provider, String path, String text, String charset) throws Exception
  {
    byte[] bytes = encode(text, charset);
    try (OutputStream os = provider.getOutputStream(path))
    {
      os.write(bytes);
    }
    return bytes;
  }

  public static class EncodingException extends Exception
  {
    private static final long serialVersionUID = 1L;

    public EncodingException(String message)
    {
      super(message);
    }
  }
}
