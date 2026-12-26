package ing.aether.test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

/** Runs every public static method without parameters of the test classes. No framework: a failed check throws. */
public class UnitTests
{
  private static final Class<?>[] CLASSES = { StorageTests.class, SearchTests.class, DiffTests.class, ScheduleTests.class, ApprovalTests.class, AccessTests.class, SettingsTests.class, ToolTests.class, WebTests.class };

  public static void check(boolean ok, String text)
  {
    if (!ok) throw new AssertionError(text);
  }

  public static void same(Object is, Object should, String text)
  {
    if (is == null ? should != null : !is.equals(should)) throw new AssertionError(text + ": is " + is + ", should be " + should);
  }

  public static void main(String[] args) throws Exception
  {
    int failed = 0;
    for (Class<?> type : CLASSES)
    {
      Method[] methods = type.getDeclaredMethods();
      Arrays.sort(methods, Comparator.comparing(Method::getName));
      for (Method m : methods)
      {
        if (!java.lang.reflect.Modifier.isPublic(m.getModifiers()) || m.getParameterCount() > 0) continue;
        try
        {
          m.invoke(null);
          System.out.println("  ok    " + type.getSimpleName() + "." + m.getName());
        }
        catch (InvocationTargetException e)
        {
          failed++;
          System.out.println("  FAIL  " + type.getSimpleName() + "." + m.getName());
          e.getCause().printStackTrace(System.out);
        }
      }
    }
    System.exit(failed == 0 ? 0 : 1);
  }
}
