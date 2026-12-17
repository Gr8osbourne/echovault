package my.echovault.recorder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The words of the morning brief, in Malay or English, and when it's next due. No Android classes. */
final class BriefText {
    /** The spoken brief is one short rundown: this many hints, then how many are left. */
    static final int MAX_READ = 4;

    private BriefText() {}

    /** The next time the clock shows this minute of the day, always after now. */
    static long nextAt(long now, int minuteOfDay, ZoneId zone) {
        LocalTime t = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60);
        LocalDate day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        long at = day.atTime(t).atZone(zone).toInstant().toEpochMilli();
        return at > now ? at : day.plusDays(1).atTime(t).atZone(zone).toInstant().toEpochMilli();
    }

    /** Why the brief should stay quiet, for the log, or "" if it may talk. */
    static String quietReason(boolean ringerOn, boolean dnd, boolean overridesDnd, boolean inCall, boolean recording) {
        if (recording) return "a note is being recorded";
        if (inCall) return "in a call";
        if (dnd && !overridesDnd) return "Do Not Disturb is on";
        if (!ringerOn) return "the phone is on silent or vibrate";
        return "";
    }

    /** The volume step to talk at: at least this percent of the loudest, never lower than it is now. */
    static int volumeFor(int current, int max, int percent) {
        return Math.max(current, Math.min(max, (max * percent + 99) / 100));
    }

    static String title(int count, boolean malay) {
        if (malay) return count == 0 ? "Tiada peringatan hari ini" : "Hari ini ada " + count + " perkara";
        return count == 0 ? "No reminders today" : count == 1 ? "1 thing today" : count + " things today";
    }

    /**
     * "Selamat pagi. Hari ini ada 5 perkara. Mula pukul 9 pagi, hantar kereta servis. Kemudian jumpa Ali,
     * bayar sewa, call Farid, dan 1 lagi." Only the first gets its time; the notification has them all.
     * Notes for the whole day come after those with a time.
     */
    static String spoken(List<ReminderBuckets.Note> notes, long now, boolean malay, ZoneId zone) {
        StringBuilder b = new StringBuilder(greeting(Instant.ofEpochMilli(now).atZone(zone).getHour(), malay)).append(". ");
        List<ReminderBuckets.Note> today = new ArrayList<>();
        for (ReminderBuckets.Note x : notes) if (!x.allDay) today.add(x);
        for (ReminderBuckets.Note x : notes) if (x.allDay) today.add(x);
        int n = today.size();
        if (n == 0) return b.append(malay ? "Hari ini tiada peringatan." : "You have no reminders today.").toString();
        String first = (today.get(0).allDay ? (malay ? "bila-bila masa hari ini" : "any time today") : time(today.get(0).at, malay, zone)) + ", " + hint(today.get(0), malay) + ".";
        if (n == 1) return b.append(malay ? "Hari ini ada 1 perkara: " : "One thing today: ").append(first).toString();
        b.append(malay ? "Hari ini ada " + n + " perkara. Mula " : "You have " + n + " things today. First, ").append(first);
        b.append(malay ? " Kemudian " : " Then ");
        int said = Math.min(n, MAX_READ);
        int left = n - said;
        for (int i = 1; i < said; i++) {
            if (i > 1) b.append(i == said - 1 && left == 0 ? (malay ? ", dan " : ", and ") : ", ");
            b.append(hint(today.get(i), malay));
        }
        if (left > 0) b.append(malay ? ", dan " + left + " lagi" : ", and " + left + " more");
        return b.append('.').toString();
    }

    private static String hint(ReminderBuckets.Note n, boolean malay) {
        String say = (n.say.isEmpty() ? n.title : n.say).replaceAll("[.\\s]+$", "");
        return say.isEmpty() ? (malay ? "nota suara" : "a voice note") : say;
    }

    static String greeting(int hour, boolean malay) {
        if (malay) return hour < 12 ? "Selamat pagi" : hour < 14 ? "Selamat tengah hari" : hour < 19 ? "Selamat petang" : "Selamat malam";
        return hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
    }

    /** "pukul 3:30 petang" or "at 3:30 PM". */
    static String time(long at, boolean malay, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(at).atZone(zone);
        int h = t.getHour(), m = t.getMinute();
        String clock = (h % 12 == 0 ? 12 : h % 12) + (m == 0 ? "" : String.format(Locale.ROOT, ":%02d", m));
        if (!malay) return "at " + clock + (h < 12 ? " AM" : " PM");
        return "pukul " + clock + (h == 0 ? " tengah malam" : h < 12 ? " pagi" : h < 14 ? " tengah hari" : h < 19 ? " petang" : " malam");
    }
}
