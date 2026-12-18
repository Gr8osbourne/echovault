package my.echovault.recorder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sorts notes with a time into the Reminders widget's five groups, by calendar day on this phone:
 * today, tomorrow, in 2 days, within 1 week (days 3 to 7) and within 1 month (after that, up to the
 * same date next month). Each note is in one group only. No Android classes, so it runs in a plain test.
 */
final class ReminderBuckets {
    static final int TODAY = 0, TOMORROW = 1, TWO_DAYS = 2, WEEK = 3, MONTH = 4, COUNT = 5;

    static final class Note {
        final String id, title, place, say; // say: a few words on what the note is for, for reading aloud
        final long at;
        final boolean allDay; // a day with no time; at is the start of that day

        Note(String id, long at, String title, String place) {
            this(id, at, title, place, "");
        }

        Note(String id, long at, String title, String place, String say) {
            this(id, at, title, place, say, false);
        }

        Note(String id, long at, String title, String place, String say, boolean allDay) {
            this.allDay = allDay;
            this.id = id;
            this.at = at;
            this.title = title;
            this.place = place;
            this.say = say;
        }
    }

    private ReminderBuckets() {}

    /** The group for an event, or -1 when it's before today or more than a month ahead. */
    static int bucketOf(long at, long now, ZoneId zone) {
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        LocalDate day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate();
        long ahead = ChronoUnit.DAYS.between(today, day);
        if (ahead < 0) return -1;
        if (ahead <= 2) return (int) ahead;
        if (ahead <= 7) return WEEK;
        return day.isAfter(today.plusMonths(1)) ? -1 : MONTH;
    }

    /** Always five lists, soonest first in each. */
    static List<List<Note>> group(List<Note> notes, long now, ZoneId zone) {
        List<List<Note>> out = new ArrayList<>();
        for (int i = 0; i < COUNT; i++) out.add(new ArrayList<>());
        for (Note n : notes) {
            int b = bucketOf(n.at, now, zone);
            if (b >= 0) out.get(b).add(n);
        }
        for (List<Note> l : out) l.sort(Comparator.comparingLong(n -> n.at));
        return out;
    }

    /** The next local midnight, when every group moves on by a day. */
    static long nextMidnight(long now, ZoneId zone) {
        return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
                .atStartOfDay(zone).toInstant().toEpochMilli();
    }
}
