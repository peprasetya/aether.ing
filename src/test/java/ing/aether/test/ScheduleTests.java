package ing.aether.test;

import static ing.aether.test.UnitTests.same;

import java.time.ZonedDateTime;
import java.util.Map;

import ing.aether.tools.ai.run.Scheduler;

public class ScheduleTests
{
  private static String next(String days, String time, String zone, String after)
  {
    return ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(Scheduler.next(Map.of("days", days, "time", time, "zone", zone), ZonedDateTime.parse(after).toInstant().toEpochMilli())), java.time.ZoneId.of(zone)).toString();
  }

  public static void nextTimes()
  {
    same(next("daily", "07:00", "Europe/Berlin", "2026-12-22T06:59:00+01:00"), "2026-12-22T07:00+01:00[Europe/Berlin]", "later today");
    same(next("daily", "07:00", "Europe/Berlin", "2026-12-22T07:00:00+01:00"), "2026-12-23T07:00+01:00[Europe/Berlin]", "not twice");
    same(next("weekdays", "07:00", "Europe/Berlin", "2026-12-25T08:00:00+01:00"), "2026-12-28T07:00+01:00[Europe/Berlin]", "over the weekend");
    same(next("SUNDAY", "23:30", "Asia/Jakarta", "2026-12-27T17:00:00Z"), "2027-01-03T23:30+07:00[Asia/Jakarta]", "the day where the user lives");
    same(next("daily", "07:00", "Europe/Berlin", "2027-03-27T12:00:00+01:00"), "2027-03-28T07:00+02:00[Europe/Berlin]", "seven stays seven when the clocks change");
    same(next("daily", "02:30", "Europe/Berlin", "2027-03-27T12:00:00+01:00"), "2027-03-28T03:30+02:00[Europe/Berlin]", "an hour that does not exist");
  }
}
