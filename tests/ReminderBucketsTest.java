package my.echovault.recorder;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

/** Which group a note lands in. Run: see "Test the Reminders list and morning brief" in the Android workflow. */
public class ReminderBucketsTest {
    private static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
    private static int failed = 0;

    private static long at(String t) {
        return LocalDateTime.parse(t).atZone(KL).toInstant().toEpochMilli();
    }

    private static void check(String now, String event, int want) {
        int got = ReminderBuckets.bucketOf(at(event), at(now), KL);
        if (got != want) failed++;
        System.out.println((got == want ? "ok   " : "FAIL ") + now + " -> " + event + " = " + got + (got == want ? "" : " (want " + want + ")"));
    }

    public static void main(String[] args) {
        String now = "2026-12-17T16:33";
        check(now, "2026-12-16T23:59", -1);
        check(now, "2026-12-17T00:00", ReminderBuckets.TODAY);   // earlier today still shows
        check(now, "2026-12-17T23:59", ReminderBuckets.TODAY);
        check(now, "2026-12-18T00:00", ReminderBuckets.TOMORROW);
        check(now, "2026-12-19T23:00", ReminderBuckets.TWO_DAYS);
        check(now, "2026-12-20T08:00", ReminderBuckets.WEEK);
        check(now, "2026-12-24T23:59", ReminderBuckets.WEEK);
        check(now, "2026-12-25T00:00", ReminderBuckets.MONTH);
        check(now, "2027-01-17T23:59", ReminderBuckets.MONTH);
        check(now, "2027-01-18T00:00", -1);
        check("2026-12-17T23:59", "2026-12-18T00:01", ReminderBuckets.TOMORROW); // by day, not by 24 h
        check("2027-01-31T10:00", "2027-02-28T10:00", ReminderBuckets.MONTH);
        check("2027-01-31T10:00", "2027-03-01T10:00", -1);
        if (ReminderBuckets.nextMidnight(at(now), KL) != at("2026-12-18T00:00")) { failed++; System.out.println("FAIL midnight"); }
        List<List<ReminderBuckets.Note>> g = ReminderBuckets.group(Arrays.asList(
                new ReminderBuckets.Note("b", at("2026-12-17T20:00"), "", ""),
                new ReminderBuckets.Note("a", at("2026-12-17T09:00"), "", "")), at(now), KL);
        if (g.size() != 5 || !g.get(0).get(0).id.equals("a")) { failed++; System.out.println("FAIL order"); }
        System.out.println(failed == 0 ? "all group tests passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
