package ing.aether.web;

import java.io.OutputStream;

/** A bean whose answer is not a page but bytes it writes itself: an image, a video, a voice sample. */
public interface DirectContent
{
  void writeTo(OutputStream out) throws Exception;
  // Whether the answer tells the player it may ask for parts (Accept-Ranges)
  boolean acceptsRanges();
}
