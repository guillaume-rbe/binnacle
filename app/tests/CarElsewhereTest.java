package app.binnacle;

/** Plain-Java checks for when the "car on another phone" note shows (run by tests/run.sh). */
public class CarElsewhereTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        long a = CarElsewhere.AFTER_MS;

        CarElsewhere c = new CarElsewhere();
        check("car connected: no note", !c.step(0, true, true, true, true));
        check("car just gone: no note yet", !c.step(1000, true, true, false, true));
        check("still gone just short of the wait", !c.step(1000 + a - 1, true, true, false, true));
        check("gone for the whole wait: note", c.step(1000 + a, true, true, false, true));
        check("only once per stretch", !c.step(1000 + 3 * a, true, true, false, true));
        check("car back: no note", !c.step(1000 + 4 * a, true, true, true, true));
        check("gone again: a new stretch starts", !c.step(2000 + 4 * a, true, true, false, true));
        check("and shows again after the wait", c.step(2000 + 5 * a, true, true, false, true));

        c = new CarElsewhere();
        check("no CarPlay: no note", !c.step(0, false, true, false, true) && !c.step(2 * a, false, true, false, true));
        check("CarPlay starts: the wait starts then", !c.step(2 * a + 1, true, true, false, true));
        check("note after the wait from CarPlay's start", c.step(3 * a + 1, true, true, false, true));

        c = new CarElsewhere();
        c.step(0, true, true, false, true);
        check("screen off resets the stretch", !c.step(a, true, false, false, true));
        check("screen on again: waits again", !c.step(a + 1, true, true, false, true) && c.step(2 * a + 1, true, true, false, true));

        c = new CarElsewhere();
        c.step(0, true, true, false, false);
        check("never seen the car on the dash: no note", !c.step(10 * a, true, true, false, false));

        c = new CarElsewhere();
        c.step(0, true, true, false, true);
        c.reset();   // CarPlay ended 20 s into a wait
        check("after a reset the wait starts again", !c.step(10 * a, true, true, false, true) && !c.step(11 * a - 1, true, true, false, true));
        c.step(11 * a, true, true, false, true);
        c.reset();
        check("a note in the last session doesn't block the next one", !c.step(20 * a, true, true, false, true) && c.step(21 * a, true, true, false, true));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("CarElsewhereTest: all ok");
    }
}
