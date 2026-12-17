package my.echovault.recorder;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Which notes with no time come up in the weekly review, when, and in what words. No Android classes. */
final class ReviewPick {
    static final int MAX = 3;
    /** Younger notes are still under "On your mind" in Today. */
    static final long MIN_AGE = 48 * 3_600_000L;

    static final class Note {
        final String id, title, say;
        final long created;

        Note(String id, long created, String title, String say) {
            this.id = id;
            this.created = created;
            this.title = title;
            this.say = say;
        }
    }

    private ReviewPick() {}

    /** Never-asked notes first, then those asked about longest ago; the oldest note first within each. */
    static List<Note> pick(List<Note> notes, Map<String, Long> lastAsked, long now, long minAge) {
        List<Note> out = new ArrayList<>();
        for (Note n : notes) if (n.created <= now - minAge) out.add(n);
        out.sort((a, b) -> {
            int c = Long.compare(asked(lastAsked, a), asked(lastAsked, b));
            return c != 0 ? c : Long.compare(a.created, b.created);
        });
        return new ArrayList<>(out.subList(0, Math.min(MAX, out.size())));
    }

    private static long asked(Map<String, Long> lastAsked, Note n) {
        Long at = lastAsked.get(n.id);
        return at == null ? 0 : at;
    }

    /** The next time it's this weekday (1 = Monday to 7 = Sunday) and minute of the day, always after now. */
    static long nextAt(long now, int weekday, int minuteOfDay, ZoneId zone) {
        LocalTime t = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60);
        DayOfWeek d = DayOfWeek.of(weekday);
        LocalDate day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(TemporalAdjusters.nextOrSame(d));
        long at = day.atTime(t).atZone(zone).toInstant().toEpochMilli();
        return at > now ? at : day.plusWeeks(1).atTime(t).atZone(zone).toInstant().toEpochMilli();
    }

    /** When a reminder rings: the usual time before, or at the time itself if that has passed. */
    static long ringAt(long at, int leadMinutes, long now) {
        long early = at - leadMinutes * 60_000L;
        return early > now + 30_000L ? early : at;
    }

    /**
     * The same for a note that's all day (dayStart: its midnight), or 0 for no ring: a day or two before
     * counts back from 9:00; else 9:00 that morning, unless the morning brief reads it out anyway.
     */
    static long ringAllDay(long dayStart, int leadMinutes, long now, boolean brief, ZoneId zone) {
        long nine = Instant.ofEpochMilli(dayStart).atZone(zone).with(LocalTime.of(9, 0)).toInstant().toEpochMilli();
        long early = nine - leadMinutes * 60_000L;
        if (leadMinutes >= 1440 && early > now + 30_000L) return early;
        return brief || nine <= now + 30_000L ? 0 : nine;
    }

    static String title(int count, boolean malay) {
        if (malay) return "Ada " + count + " nota belum ada masa";
        return count == 1 ? "1 note has no time yet" : count + " notes have no time yet";
    }

    static String spoken(List<Note> notes, int hour, boolean malay) {
        StringBuilder b = new StringBuilder(BriefText.greeting(hour, malay)).append(". ").append(title(notes.size(), malay)).append(": ");
        for (int i = 0; i < notes.size(); i++) {
            if (i > 0) b.append(i == notes.size() - 1 ? (malay ? ", dan " : ", and ") : ", ");
            Note n = notes.get(i);
            String say = (n.say.isEmpty() ? n.title : n.say).replaceAll("[.\\s]+$", "");
            b.append(say.isEmpty() ? (malay ? "nota suara" : "a voice note") : say);
        }
        return b.append('.').toString();
    }
}
