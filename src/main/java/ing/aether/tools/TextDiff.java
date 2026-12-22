package ing.aether.tools;

import java.util.ArrayList;
import java.util.List;

/** The difference of two texts as a unified diff, the form "git diff" prints. */
public class TextDiff
{
  private static final int CONTEXT = 3;
  // Texts further apart than this are shown as all removed and all added: comparing them would take too long
  private static final int MAX_EDITS = 3000;

  // before null: a new file; after null: a deleted one. Empty when nothing differs
  public static String unified(String name, String before, String after)
  {
    String[] a = lines(before), b = lines(after);
    int start = 0, endA = a.length, endB = b.length;
    while (start < endA && start < endB && a[start].equals(b[start])) start++;
    while (endA > start && endB > start && a[endA - 1].equals(b[endB - 1]))
    {
      endA--;
      endB--;
    }
    if (start == endA && start == endB && before != null && after != null) return "";
    List<String> script = new ArrayList<>();
    for (int i = Math.max(0, start - CONTEXT); i < start; i++) script.add(" " + a[i]);
    int lead = script.size();
    script.addAll(edits(a, start, endA, b, start, endB));
    for (int i = endA; i < Math.min(a.length, endA + CONTEXT); i++) script.add(" " + a[i]);

    StringBuilder out = new StringBuilder();
    out.append("--- ").append(before == null ? "/dev/null" : "a/" + name).append("\n+++ ").append(after == null ? "/dev/null" : "b/" + name).append("\n");
    // Cut into hunks wherever more than twice the context is unchanged
    int lineA = start - lead, lineB = start - lead, at = 0;
    while (at < script.size())
    {
      int first = at;
      while (first < script.size() && script.get(first).charAt(0) == ' ') first++;
      if (first == script.size()) break;
      int from = Math.max(at, first - CONTEXT);
      lineA += from - at;
      lineB += from - at;
      int last = first, same = 0, to = first;
      for (; to < script.size() && same <= CONTEXT * 2; to++)
      {
        if (script.get(to).charAt(0) == ' ') same++;
        else
        {
          same = 0;
          last = to;
        }
      }
      to = Math.min(script.size(), last + 1 + CONTEXT);
      int countA = 0, countB = 0;
      StringBuilder body = new StringBuilder();
      for (int i = from; i < to; i++)
      {
        char kind = script.get(i).charAt(0);
        if (kind != '+') countA++;
        if (kind != '-') countB++;
        body.append(script.get(i)).append('\n');
      }
      out.append("@@ -").append(countA == 0 ? lineA : lineA + 1).append(',').append(countA).append(" +").append(countB == 0 ? lineB : lineB + 1).append(',').append(countB).append(" @@\n").append(body);
      lineA += countA;
      lineB += countB;
      at = to;
    }
    return out.toString();
  }

  private static String[] lines(String text)
  {
    if (text == null || text.isEmpty()) return new String[0];
    String[] out = text.replace("\r\n", "\n").split("\n", -1);
    return out[out.length - 1].isEmpty() ? java.util.Arrays.copyOf(out, out.length - 1) : out;
  }

  // Myers' shortest edit script between two parts
  private static List<String> edits(String[] a, int a0, int a1, String[] b, int b0, int b1)
  {
    int n = a1 - a0, m = b1 - b0, max = Math.min(n + m, MAX_EDITS);
    List<String> out = new ArrayList<>();
    int[] v = new int[2 * max + 2];
    List<int[]> trace = new ArrayList<>();
    boolean found = n == 0 && m == 0;
    int d = 0;
    for (; d <= max && !found; d++)
    {
      trace.add(v.clone());
      for (int k = -d; k <= d; k += 2)
      {
        int x = k == -d || k != d && v[max + k - 1] < v[max + k + 1] ? v[max + k + 1] : v[max + k - 1] + 1;
        int y = x - k;
        while (x < n && y < m && a[a0 + x].equals(b[b0 + y]))
        {
          x++;
          y++;
        }
        v[max + k] = x;
        if (x >= n && y >= m)
        {
          found = true;
          break;
        }
      }
    }
    if (!found)
    {
      for (int i = a0; i < a1; i++) out.add("-" + a[i]);
      for (int i = b0; i < b1; i++) out.add("+" + b[i]);
      return out;
    }
    int x = n, y = m;
    for (int step = trace.size() - 1; step >= 0; step--)
    {
      int[] w = trace.get(step);
      int k = x - y;
      int before = k == -step || k != step && w[max + k - 1] < w[max + k + 1] ? k + 1 : k - 1;
      int px = step == 0 ? 0 : w[max + before], py = step == 0 ? 0 : px - before;
      while (x > px && y > py)
      {
        out.add(" " + a[a0 + --x]);
        y--;
      }
      if (step == 0) break;
      if (x == px) out.add("+" + b[b0 + --y]);
      else out.add("-" + a[a0 + --x]);
    }
    java.util.Collections.reverse(out);
    return out;
  }
}
