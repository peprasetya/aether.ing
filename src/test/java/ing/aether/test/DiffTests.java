package ing.aether.test;

import static ing.aether.test.UnitTests.check;
import static ing.aether.test.UnitTests.same;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import ing.aether.tools.TextDiff;

public class DiffTests
{
  public static void readsLikeGit()
  {
    same(TextDiff.unified("a.txt", "one\ntwo\nthree\n", "one\n2\nthree\n"), "--- a/a.txt\n+++ b/a.txt\n@@ -1,3 +1,3 @@\n one\n-two\n+2\n three\n", "a changed line");
    same(TextDiff.unified("a.txt", null, "new\n"), "--- /dev/null\n+++ b/a.txt\n@@ -0,0 +1,1 @@\n+new\n", "a new file");
    same(TextDiff.unified("a.txt", "old\n", null), "--- a/a.txt\n+++ /dev/null\n@@ -1,1 +0,0 @@\n-old\n", "a deleted file");
    same(TextDiff.unified("a.txt", "x\r\n", "x\n"), "", "line ends alone are no difference");
  }

  // The proof of a diff is that git can apply it
  public static void canBeApplied() throws Exception
  {
    if (!new java.io.File("/usr/bin/git").exists())
    {
      System.out.println("        (no git here: skipped)");
      return;
    }
    Random random = new Random(7);
    for (int round = 0; round < 60; round++)
    {
      StringBuilder a = new StringBuilder(), b = new StringBuilder();
      for (int i = 0; i < 80; i++)
      {
        String line = "line " + random.nextInt(12) + "\n";
        if (random.nextInt(9) != 0) a.append(line);
        if (random.nextInt(9) != 0) b.append(line);
      }
      Path dir = Files.createTempDirectory("aether-diff");
      Files.write(dir.resolve("f"), a.toString().getBytes());
      Files.write(dir.resolve("d"), TextDiff.unified("f", a.toString(), b.toString()).getBytes());
      Process p = new ProcessBuilder("git", "apply", "-p1", "d").directory(dir.toFile()).redirectErrorStream(true).start();
      check(p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0, "git refused round " + round + ": " + new String(p.getInputStream().readAllBytes()) + new String(Files.readAllBytes(dir.resolve("d"))));
      same(new String(Files.readAllBytes(dir.resolve("f"))), b.toString(), "round " + round);
    }
  }

  public static void hugeDifferencesEnd()
  {
    StringBuilder a = new StringBuilder(), b = new StringBuilder();
    for (int i = 0; i < 20000; i++)
    {
      a.append("a").append(i).append('\n');
      b.append("b").append(i).append('\n');
    }
    long began = System.currentTimeMillis();
    check(TextDiff.unified("f", a.toString(), b.toString()).length() > 1000, "something");
    check(System.currentTimeMillis() - began < 4000, "in reasonable time");
  }
}
