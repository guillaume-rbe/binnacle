package app.binnacle;

/** Plain-Java checks for the trip and the real range (run by tests/run.sh). */
public class TripLogTest {
    private static int failures;
    private static final int P = 0, D = 3;
    private static final long MIN = 60_000;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static boolean near(double a, double b, double by) { return Math.abs(a - b) <= by; }

    /** Elapsed clock; the wall clock runs beside it. */
    private static long at;
    private static final long WALL = 1_700_000_000_000L;

    private static void feed(TripLog t, float kmh, int gear, int soc, boolean charging) {
        t.feed(at, WALL + at, kmh, gear, soc, charging);
    }

    /** Drives [km] at 60 km/h, a reading a second, the battery falling 1 % every [perPct] km from [soc]. */
    private static int drive(TripLog t, double km, int soc, double perPct) {
        int n = (int) Math.round(km * 60);
        for (int i = 0; i < n; i++) {
            at += 1000;
            feed(t, 60, D, soc - (int) ((i + 1) / 60.0 / perPct), false);
        }
        return soc - (int) (n / 60.0 / perPct);
    }

    public static void main(String[] args) {
        TripLog t = new TripLog();
        check("nothing yet", !t.any() && t.used() == -1 && Float.isNaN(t.kmPerPercent()));
        at = 1000;
        feed(t, 0, P, 80, false);
        check("parked: still no trip", !t.any());

        at += 1000;
        feed(t, 60, D, 80, false);
        long started = WALL + at;
        int soc = drive(t, 20, 80, 4);
        check("20 km", near(t.km(), 20, 0.05));
        check("started when it moved off", t.startWall() == started);
        check("20 min", near(t.driveMs(at), 20 * MIN, 1500));
        check("average 60 km/h", near(t.averageKmh(at), 60, 0.5));
        check("5 % used", t.used() == 5 && soc == 75);
        check("4 km per %", near(t.kmPerPercent(), 4, 0.05));
        check("real range 300 km", near(t.rangeKm(), 300, 4));

        feed(t, 0, D, 75, false);                       // a red light: the car says nothing for 40 s
        at += 40_000;
        check("the light counts while it lasts", near(t.driveMs(at), 20 * MIN + 40_000, 1500));
        feed(t, 0, D, 75, false);
        check("and once it is over", near(t.driveMs(at), 20 * MIN + 40_000, 1500));

        double before = t.km();
        feed(t, 60, D, 75, false);
        at += 60_000;                                   // a minute without data while moving: not guessed
        feed(t, 60, D, 75, false);
        check("a hole in the data isn't guessed", near(t.km(), before, 0.01));

        feed(t, 0, P, 75, false);
        long drove = t.driveMs(at);
        at += 10 * MIN;
        feed(t, 0, P, 75, false);
        check("parked time doesn't count", t.driveMs(at) == drove);
        at += 1000;
        feed(t, 30, D, 75, false);
        check("off again after 10 min: the same trip", t.startWall() == started);

        feed(t, 0, P, 75, false);
        String saved = t.save(WALL + at);
        TripLog r = new TripLog();
        r.load(saved);
        check("saved and read back", r.startWall() == started && near(r.km(), t.km(), 0.01) && r.used() == 5
                && near(r.kmPerPercent(), 4, 0.05));
        at += 5 * MIN;
        feed(r, 30, D, 75, false);
        check("the dash restarted: the same trip", r.startWall() == started);

        feed(r, 0, P, 75, false);
        at += TripLog.END_PARK_MS;
        feed(r, 30, D, 74, false);
        check("half an hour in Park: a new trip", r.startWall() > started && r.km() < 0.01 && r.used() == 0);
        check("the real range is kept from one trip to the next", near(r.kmPerPercent(), 4, 0.05));

        feed(r, 0, P, 74, true);                        // plugged in for a moment
        at += MIN;
        feed(r, 0, P, 90, true);
        check("a charge isn't negative use", r.used() == 0);
        long second = r.startWall();
        at += MIN;
        feed(r, 30, D, 90, false);
        check("after a charge: a new trip", r.startWall() > second && r.used() == 0);

        // the % that was already part gone when the car set off doesn't count towards the rate
        TripLog s = new TripLog();
        at += 1000;
        feed(s, 60, D, 50, false);
        for (int i = 0; i < 60; i++) { at += 1000; feed(s, 60, D, i < 30 ? 50 : 49, false); }
        check("one step is no rate", Float.isNaN(s.kmPerPercent()));

        // recent driving: harder now than before
        TripLog h = new TripLog();
        at += 1000;
        feed(h, 60, D, 90, false);
        int left = drive(h, 60, 90, 5);
        drive(h, 60, left, 3);
        check("the rate follows recent driving", near(h.kmPerPercent(), 3, 0.35));

        // a long way down: the battery comes back up, the last rate known stays
        TripLog down = new TripLog();
        at += 1000;
        feed(down, 60, D, 60, false);
        int low = drive(down, 20, 60, 4);
        for (int i = 1; i <= 3; i++) for (int k = 0; k < 60; k++) { at += 1000; feed(down, 60, D, low + i, false); }
        check("regained % leave the rate as it was", near(down.kmPerPercent(), 4, 1.6));
        TripLog back = new TripLog();
        back.load(down.save(WALL + at));
        check("after a restart too", near(back.kmPerPercent(), down.kmPerPercent(), 0.01));

        TripLog bad = new TripLog();
        bad.load("rubbish|x");
        bad.load("");
        bad.load(null);
        check("an unreadable save is no trip", !bad.any() && Float.isNaN(bad.kmPerPercent()));

        TripLog c = new TripLog();
        c.load(saved);
        c.feed(at + 1000, 5000, 30, D, 75, false);      // the unit's clock went back to 1970
        check("a clock gone back starts afresh", c.startWall() == 5000);

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
