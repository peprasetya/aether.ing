package ing.aether.server;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

import ing.aether.socket.SocketRouter;
import ing.aether.web.WebSocket;

/**
 * A WebSocket of Aether's own server (RFC 6455, no extensions): text messages in and out, pings answered,
 * the closing handshake. The thread of the connection reads; any thread may send.
 */
class ServerWebSocket extends WebSocket
{
  private static final String ACCEPT_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
  private static final int CONTINUATION = 0, TEXT = 1, BINARY = 2, CLOSE = 8, PING = 9, PONG = 10;
  private static final int NORMAL = 1000, GOING_AWAY = 1001, PROTOCOL_ERROR = 1002, UNSUPPORTED = 1003, BAD_TEXT = 1007, TOO_BIG = 1009;
  // How long the other side gets to answer a close before the connection is dropped
  private static final int CLOSE_WAIT_MILLIS = 5000;

  private final String id = UUID.randomUUID().toString();
  private final Socket socket;
  private final InputStream in;
  private final OutputStream out;
  // A lock and not "synchronized": a virtual thread blocked in a write must not hold on to its carrier
  private final ReentrantLock writing = new ReentrantLock();
  private volatile boolean open = true;
  private volatile boolean closeSent = false;
  // When the connection is dropped if the other side has not answered a close by then; 0: no close is waiting.
  // HttpServer's watchdog looks at it: a timeout set on the socket would not reach a read that is already waiting
  private volatile long closeDeadline = 0;

  ServerWebSocket(Socket socket, InputStream in, OutputStream out)
  {
    this.socket = socket;
    this.in = in;
    this.out = out;
  }

  // The value of Sec-WebSocket-Accept that proves the handshake was understood
  static String acceptKey(String key)
  {
    try
    {
      return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key.trim() + ACCEPT_GUID).getBytes(StandardCharsets.ISO_8859_1)));
    }
    catch (NoSuchAlgorithmException e)
    {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public String getId()
  {
    return id;
  }

  @Override
  public boolean isOpen()
  {
    return open;
  }

  @Override
  public void sendText(String text) throws IOException
  {
    if (!open) throw new IOException("socket closed");
    frame(TEXT, text.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public void close(int code, String reason) throws IOException
  {
    if (!open) return;
    open = false;
    sendClose(code, reason);
    // The reading thread ends the connection when the answer comes; the watchdog does after this wait
    closeDeadline = System.currentTimeMillis() + CLOSE_WAIT_MILLIS;
  }

  boolean closeOverdue(long now)
  {
    long deadline = closeDeadline;
    return deadline != 0 && now > deadline;
  }

  private void sendClose(int code, String reason)
  {
    if (closeSent) return;
    closeSent = true;
    byte[] text = reason == null ? new byte[0] : reason.getBytes(StandardCharsets.UTF_8);
    // A control frame carries at most 125 bytes
    int length = Math.min(text.length, 123);
    byte[] payload = new byte[2 + length];
    payload[0] = (byte) (code >> 8);
    payload[1] = (byte) code;
    System.arraycopy(text, 0, payload, 2, length);
    try
    {
      frame(CLOSE, payload);
    }
    catch (IOException e)
    {
      // The other side is gone already
    }
  }

  // The server's frames are sent whole and unmasked
  private void frame(int opcode, byte[] payload) throws IOException
  {
    byte[] head;
    if (payload.length < 126) head = new byte[] { (byte) (0x80 | opcode), (byte) payload.length };
    else if (payload.length < 65536) head = new byte[] { (byte) (0x80 | opcode), 126, (byte) (payload.length >> 8), (byte) payload.length };
    else
    {
      head = new byte[10];
      head[0] = (byte) (0x80 | opcode);
      head[1] = 127;
      for (int i = 0; i < 8; i++) head[9 - i] = (byte) ((long) payload.length >>> (8 * i));
    }
    writing.lock();
    try
    {
      out.write(head);
      out.write(payload);
      out.flush();
    }
    finally
    {
      writing.unlock();
    }
  }

  // Runs on the connection's thread until the socket is closed; the endpoints hear of everything through the router
  void run(String target, ing.aether.web.WebSession http)
  {
    try
    {
      SocketRouter.open(this, target, http);
      read();
    }
    catch (IOException e)
    {
      if (open && !(e instanceof EOFException)) SocketRouter.error(this, e);
    }
    catch (RuntimeException e)
    {
      SocketRouter.error(this, e);
    }
    finally
    {
      open = false;
      try
      {
        SocketRouter.closed(this);
      }
      catch (RuntimeException e)
      {
        e.printStackTrace(System.out);
      }
    }
  }

  // The server is stopping
  void goingAway()
  {
    try
    {
      close(GOING_AWAY, "server stopping");
    }
    catch (IOException e)
    {
      // Closing anyway
    }
  }

  private void read() throws IOException
  {
    ByteArrayOutputStream message = null;
    while (true)
    {
      int first = in.read();
      if (first < 0) return;
      int second = readByte();
      int opcode = first & 0x0f;
      boolean last = (first & 0x80) != 0;
      // No extension was agreed, so the reserved bits stay empty; a browser masks all it sends
      if ((first & 0x70) != 0 || (second & 0x80) == 0)
      {
        fail(PROTOCOL_ERROR, "frame");
        return;
      }
      long length = second & 0x7f;
      if (length == 126) length = (readByte() << 8) | readByte();
      else if (length == 127)
      {
        length = 0;
        for (int i = 0; i < 8; i++) length = (length << 8) | readByte();
      }
      boolean control = opcode >= 8;
      if (control && (!last || length > 125))
      {
        fail(PROTOCOL_ERROR, "control frame");
        return;
      }
      if (length < 0 || length + (message == null ? 0 : message.size()) > MAX_MESSAGE_BYTES)
      {
        fail(TOO_BIG, "message too large");
        return;
      }
      byte[] mask = new byte[4];
      readFully(mask);
      byte[] payload = new byte[(int) length];
      readFully(payload);
      for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
      if (opcode == CLOSE)
      {
        open = false;
        // The close is answered with the code it carried
        int code = payload.length >= 2 ? ((payload[0] & 0xff) << 8) | (payload[1] & 0xff) : NORMAL;
        sendClose(code, null);
        return;
      }
      if (opcode == PING)
      {
        if (open) frame(PONG, payload);
        continue;
      }
      if (opcode == PONG) continue;
      if (opcode == BINARY || (opcode != TEXT && opcode != CONTINUATION))
      {
        fail(UNSUPPORTED, "only text is understood");
        return;
      }
      if ((opcode == TEXT) == (message != null))
      {
        fail(PROTOCOL_ERROR, "message parts out of order");
        return;
      }
      if (message == null) message = new ByteArrayOutputStream(payload.length);
      message.write(payload, 0, payload.length);
      if (!last) continue;
      String text;
      try
      {
        text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(message.toByteArray())).toString();
      }
      catch (CharacterCodingException e)
      {
        fail(BAD_TEXT, "not UTF-8");
        return;
      }
      message = null;
      // After a close was sent, what still arrives is dropped
      if (open) SocketRouter.message(this, text);
    }
  }

  private void fail(int code, String why)
  {
    open = false;
    sendClose(code, why);
    // Dropping the connection while the other side is still sending would take the reason just sent with it:
    // what still comes is read away for a moment, so the close arrives
    try
    {
      socket.shutdownOutput();
      socket.setSoTimeout(CLOSE_WAIT_MILLIS);
      byte[] rest = new byte[16384];
      long deadline = System.currentTimeMillis() + CLOSE_WAIT_MILLIS;
      while (in.read(rest) >= 0 && System.currentTimeMillis() < deadline) continue;
    }
    catch (IOException e)
    {
      // Gone, or silent for too long
    }
  }

  private int readByte() throws IOException
  {
    int b = in.read();
    if (b < 0) throw new EOFException("connection closed inside a frame");
    return b;
  }

  private void readFully(byte[] bytes) throws IOException
  {
    for (int at = 0; at < bytes.length;)
    {
      int n = in.read(bytes, at, bytes.length - at);
      if (n < 0) throw new EOFException("connection closed inside a frame");
      at += n;
    }
  }
}
