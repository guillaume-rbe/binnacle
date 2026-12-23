package app.binnacle;

/** Plain-Java checks for the charge's figures, worked out from the % alone (run by tests/run.sh). */
public class ChargeLogTest {
    private static int failures;
    private static final long MIN = 60_000, T0 = 1_700_000_000_000L;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static boolean near(double a, double b, double by) { return Math.abs(a - b) <= by; }

    public static void main(String[] args) {
        ChargeLog c = new ChargeLog();
        c.feed(T0, false, 40, 1000);
        check("not charging: nothing", !c.active());
        c.feed(T0, true, 40, 1000);
        check("plugged in", c.active() && c.gained() == 0 && c.sinceMs(T0 + 5 * MIN) == 5 * MIN);
        check("no rate yet", Float.isNaN(c.perHour(T0)) && c.etaWall(T0) == -1);

        // 1 % every 3 min = 20 % an hour; the first step comes early, the % was part way
        long t = T0 + MIN;
        c.feed(t, true, 41, 1000);
        check("one step is no rate", Float.isNaN(c.perHour(t)));
        for (int soc = 42; soc <= 50; soc++) { t += 3 * MIN; c.feed(t, true, soc, 1000); }
        check("20 % an hour", near(c.perHour(t), 20, 0.1));
        check("10 % gained", c.gained() == 10);
        check("80 % in an hour and a half", c.target() == 80 && near(c.etaWall(t) - t, 90 * MIN, MIN));
        check("a rate that stops coming falls", c.perHour(t + 60 * MIN) < 10);

        String saved = c.save();
        ChargeLog r = new ChargeLog();
        r.load(saved);
        t += 60 * MIN;                                  // the screen slept for an hour
        r.feed(t, true, 70, 1000);
        check("the same charge after a sleep", r.gained() == 30 && near(r.perHour(t), 20, 0.5));
        t += 40 * MIN;
        r.feed(t, true, 82, 1000);
        check("past 80 %: 100 % is next", r.target() == 100);
        r.feed(t + MIN, true, 100, 1000);
        check("full: no time left to give", r.etaWall(t + MIN) == -1);

        ChargeLog other = new ChargeLog();
        other.load(saved);
        other.feed(t, true, 60, 1042);
        check("driven since: another charge", other.gained() == 0 && other.sinceMs(t) == 0);

        ChargeLog off = new ChargeLog();
        off.load(saved);
        off.feed(t, false, 50, 1000);
        off.feed(t + 1000, true, 50, 1000);
        check("a flicker of the plug is the same charge", off.gained() == 10);
        off.feed(t + 2000, false, 50, 1000);
        off.feed(t + 2000 + ChargeLog.OFF_MS, true, 50, 1000);
        check("unplugged a while: another charge", off.gained() == 0);

        ChargeLog bad = new ChargeLog();
        bad.load("x|y");
        bad.load(null);
        check("an unreadable save is no charge", !bad.active());
        bad.feed(T0, true, -1, 1000);
        check("% unknown: waits", !bad.active());

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
