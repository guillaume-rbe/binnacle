package app.binnacle;

/**
 * When CarPlay auto-connect counts the driver at the car: only the brake waking the car (BrakeWake;
 * tests/run.sh). Doors and gears don't count (owner, 19 Dec).
 */
public class CarPlayAutoGateTest {
    static int fails;

    static void check(String name, boolean got, boolean want) {
        System.out.println((got == want ? "ok   " : "FAIL ") + name + (got == want ? "" : " (got " + got + ")"));
        if (got != want) fails++;
    }

    public static void main(String[] a) {
        BrakeWake w = new BrakeWake();
        check("one speed message (parked wake)", w.feed(1_000), false);
        check("second within the gap", w.feed(2_000), false);
        check("third within the gap: brake woke the car", w.feed(3_000), true);
        w = new BrakeWake();
        w.feed(0); w.feed(4_000);
        check("gap too long restarts the run", w.feed(9_500), false);
        check("run rebuilds after a gap", w.feed(10_000) || w.feed(11_000), true);
        w = new BrakeWake();
        w.feed(0); w.feed(100); w.reset();
        check("car slept: counting starts again", w.feed(200), false);
        w = new BrakeWake();
        check("stray messages minutes apart never count", w.feed(0) || w.feed(60_000) || w.feed(120_000), false);
        if (fails > 0) { System.out.println(fails + " failed"); System.exit(1); }
    }
}
