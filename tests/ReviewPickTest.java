package my.echovault.recorder;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Which notes the weekly review brings back, when, and what it says. */
public class ReviewPickTest {
    private static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
    private static int failed = 0;

    private static long at(String t) {
        return LocalDateTime.parse(t).atZone(KL).toInstant().toEpochMilli();
    }

    private static void same(Object got, Object want) {
        boolean ok = got.equals(want);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + got + (ok ? "" : "\n     want " + want));
    }

    private static String ids(List<ReviewPick.Note> l) {
        StringBuilder b = new StringBuilder();
        for (ReviewPick.Note n : l) b.append(n.id);
        return b.toString();
    }

    public static void main(String[] args) {
        long now = at("2026-12-20T21:00"); // a Sunday
        List<ReviewPick.Note> notes = Arrays.asList(
                new ReviewPick.Note("e", at("2026-12-19T10:00"), "new", ""),
                new ReviewPick.Note("b", at("2026-12-02T10:00"), "Semak insurans", "semak insurans kereta"),
                new ReviewPick.Note("a", at("2026-12-01T10:00"), "Beli hadiah untuk mak.", ""),
                new ReviewPick.Note("c", at("2026-12-03T10:00"), "c", ""),
                new ReviewPick.Note("d", at("2026-12-04T10:00"), "d", ""));
        Map<String, Long> asked = new HashMap<>();
        same(ids(ReviewPick.pick(notes, asked, now, ReviewPick.MIN_AGE)), "abc");
        asked.put("a", at("2026-12-13T21:00"));
        asked.put("b", at("2026-12-06T21:00"));
        asked.put("c", at("2026-12-13T21:00"));
        same(ids(ReviewPick.pick(notes, asked, now, ReviewPick.MIN_AGE)), "dba"); // ignored ones go to the back
        same(ids(ReviewPick.pick(notes, new HashMap<>(), now, 0)), "abc");
        same(ids(ReviewPick.pick(Collections.emptyList(), asked, now, 0)), "");
        same(ReviewPick.nextAt(at("2026-12-17T19:25"), 7, 1260, KL), now);
        same(ReviewPick.nextAt(now - 1, 7, 1260, KL), now);
        same(ReviewPick.nextAt(now, 7, 1260, KL), at("2026-12-27T21:00")); // not twice on one day
        same(ReviewPick.ringAt(at("2026-12-21T09:00"), 60, now), at("2026-12-21T08:00"));
        same(ReviewPick.ringAt(at("2026-12-20T21:30"), 60, now), at("2026-12-20T21:30"));
        long monday = at("2026-12-21T00:00");
        same(ReviewPick.ringAllDay(monday, 60, now - 86400000L, true, KL), 0L);
        same(ReviewPick.ringAllDay(monday, 60, now - 86400000L, false, KL), at("2026-12-21T09:00"));
        same(ReviewPick.ringAllDay(monday, 1440, now - 86400000L, true, KL), at("2026-12-20T09:00"));
        same(ReviewPick.ringAllDay(monday, 1440, now, true, KL), 0L);
        same(ReviewPick.spoken(Arrays.asList(notes.get(2), notes.get(1)), 21, true), "Selamat malam. Ada 2 nota belum ada masa: Beli hadiah untuk mak, dan semak insurans kereta.");
        same(ReviewPick.spoken(Arrays.asList(notes.get(2)), 21, false), "Good evening. 1 note has no time yet: Beli hadiah untuk mak.");
        System.out.println(failed == 0 ? "all review tests passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
