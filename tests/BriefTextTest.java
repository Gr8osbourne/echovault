package my.echovault.recorder;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;

/** What the morning brief says, and when. */
public class BriefTextTest {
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

    public static void main(String[] args) {
        long now = at("2026-12-17T07:30");
        ReminderBuckets.Note ali = new ReminderBuckets.Note("a", at("2026-12-17T15:00"), "Jumpa Ali di Mid Valley esok pukul 3 petang", "Mid Valley", "Jumpa Ali");
        ReminderBuckets.Note farid = new ReminderBuckets.Note("b", at("2026-12-17T20:30"), "Call Farid", "", "Call Farid");
        ReminderBuckets.Note rent = new ReminderBuckets.Note("c", at("2026-12-17T21:00"), "Bayar sewa", "", "");
        same(BriefText.spoken(Arrays.asList(ali), now, true, KL), "Selamat pagi. Hari ini ada 1 perkara: pukul 3 petang, Jumpa Ali.");
        same(BriefText.spoken(Arrays.asList(ali, farid), now, false, KL), "Good morning. You have 2 things today. First, at 3 PM, Jumpa Ali. Then Call Farid.");
        same(BriefText.spoken(Arrays.asList(ali, farid, rent), now, true, KL), "Selamat pagi. Hari ini ada 3 perkara. Mula pukul 3 petang, Jumpa Ali. Kemudian Call Farid, dan Bayar sewa.");
        same(BriefText.spoken(Arrays.asList(ali, farid, rent, farid, rent, farid), now, true, KL), "Selamat pagi. Hari ini ada 6 perkara. Mula pukul 3 petang, Jumpa Ali. Kemudian Call Farid, Bayar sewa, Call Farid, dan 2 lagi.");
        ReminderBuckets.Note fa = new ReminderBuckets.Note("d", at("2026-12-17T00:00"), "Buat FA", "", "Buat FA", true);
        same(BriefText.spoken(Arrays.asList(fa, ali), now, true, KL), "Selamat pagi. Hari ini ada 2 perkara. Mula pukul 3 petang, Jumpa Ali. Kemudian Buat FA.");
        same(BriefText.spoken(Arrays.asList(fa), now, true, KL), "Selamat pagi. Hari ini ada 1 perkara: bila-bila masa hari ini, Buat FA.");
        same(BriefText.spoken(Collections.emptyList(), now, true, KL), "Selamat pagi. Hari ini tiada peringatan.");
        same(BriefText.time(at("2026-12-17T12:05"), true, KL), "pukul 12:05 tengah hari");
        same(BriefText.time(at("2026-12-17T00:00"), false, KL), "at 12 AM");
        same(BriefText.nextAt(at("2026-12-17T07:29"), 450, KL), at("2026-12-17T07:30"));
        same(BriefText.nextAt(now, 450, KL), at("2026-12-18T07:30")); // not twice on one day
        same(BriefText.quietReason(true, false, false, false, false), "");
        same(BriefText.quietReason(true, true, false, false, false), "Do Not Disturb is on");
        same(BriefText.quietReason(true, true, true, false, false), ""); // overridden for Morning brief
        same(BriefText.quietReason(false, true, true, false, false), "the phone is on silent or vibrate");
        same(BriefText.quietReason(true, true, true, true, false), "in a call");
        same(BriefText.volumeFor(3, 25, 70), 18);
        same(BriefText.volumeFor(22, 25, 70), 22); // never turns it down
        same(BriefText.volumeFor(0, 15, 100), 15);
        System.out.println(failed == 0 ? "all brief tests passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
