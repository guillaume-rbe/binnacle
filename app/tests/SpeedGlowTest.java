package app.binnacle;

/** Plain-Java checks for the speed card's red over the limit (run by tests/run.sh). */
public class SpeedGlowTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < 1e-3; }

    /** Runs [ms] at this speed, a frame at a time. */
    private static SpeedGlow run(SpeedGlow g, int speed, int limit, int ms) {
        for (int t = 0; t < ms; t += 20) g.step(speed, limit, 20);
        return g;
    }

    public static void main(String[] args) {
        SpeedGlow g = run(new SpeedGlow(), 47, 50, 2000);
        check("under the limit: no red", g.red() == 0 && g.settled(47, 50));
        check("at the limit: still none", run(new SpeedGlow(), 50, 50, 2000).red() == 0);
        check("no limit known: never red", run(new SpeedGlow(), 130, 0, 2000).red() == 0);
        check("no speed known: never red", run(new SpeedGlow(), -1, 50, 2000).red() == 0);

        float one = run(new SpeedGlow(), 51, 50, 2000).red(), three = run(new SpeedGlow(), 53, 50, 2000).red(),
                five = run(new SpeedGlow(), 55, 50, 2000).red(), lots = run(new SpeedGlow(), 90, 50, 2000).red();
        check("1 over: a light red", one > 0.2f && one < 0.6f);
        check("redder the further over", one < three && three < five);
        check("full from 5 over, and no further", near(five, 1) && near(lots, 1));

        g = run(new SpeedGlow(), 47, 50, 200);
        g.step(60, 50, 20);
        check("fades in, no jump", g.red() > 0 && g.red() < 0.1f && !g.settled(60, 50));
        run(g, 60, 50, 250);
        check("half way after a quarter second", g.red() > 0.4f && g.red() < 0.7f);
        run(g, 60, 50, 400);
        check("all there within half a second or so", near(g.red(), 1) && g.settled(60, 50));

        run(g, 50, 50, 400);
        check("back at the limit: holds a moment", near(g.red(), 1) && !g.settled(50, 50));
        run(g, 50, 50, 2000);
        check("then fades away", g.red() == 0 && g.settled(50, 50));

        g = run(new SpeedGlow(), 51, 50, 1000);
        float low = 1;
        for (int i = 0; i < 10; i++) { run(g, 50, 50, 300); low = Math.min(low, g.red()); run(g, 51, 50, 300); }
        check("hovering round the limit doesn't blink", near(low, one));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
