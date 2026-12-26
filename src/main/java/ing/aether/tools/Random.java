package ing.aether.tools;

public class Random
{
  // What comes out must not be foreseeable: a sign-in is recognized by it
  private static final java.util.Random random=new java.security.SecureRandom();

  public static String getAlphanumeric(int length)
  {
    String rst="";
    for (int i=0;i<length;i++)
    {
      int rnd=random.nextInt(36)+48;
      if (rnd>57) rnd+=7;
      rst+=(char)rnd;
    }
    return rst;
  }

  public static String getNumeric(int length)
  {
    String rst="";
    for (int i=0;i<length;i++)
    {
      int rnd=random.nextInt(10)+48;
      rst+=(char)rnd;
    }
    return rst;
  }

  public static java.util.Random getRandomizer()
  {
    return random;
  }
}
