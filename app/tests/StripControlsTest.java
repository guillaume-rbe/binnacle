package app.binnacle;

import java.util.Arrays;

/** Plain-Java checks for the LED strip's page: what Ruban LED says, and the orders it can be given (run by tests/run.sh). */
public class StripControlsTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static int[] told(int pct) { return new int[] {1, 1, 332, 87, pct, 1, 1, 19, 7, 20}; }

    public static void main(String[] args) {
        StripControls s = new StripControls();
        check("nothing heard: no page", !s.available(0));
        check("an older Ruban LED says nothing of it: no page", !s.hear(null, 1000) && !s.available(1000));
        check("heard", s.hear(told(60), 1000) && s.available(1000) && s.linked() && s.on() && s.pct() == 60 && s.hold());
        check("the same again changes nothing", !s.hear(told(60), 3000));
        check("gone quiet: no page", !s.available(3000 + StripControls.STALE_MS));
        check("back again is news", s.hear(told(60), 3000 + StripControls.STALE_MS));
        check("night", !s.night() && s.nightText().equals("Nuit à 19 h"));
        int[] n = told(20);
        n[6] = 2;
        s.hear(n, 20_000);
        check("at night, when it ends", s.night() && s.nightText().equals("Nuit jusqu'à 7 h"));
        n[6] = 0;
        s.hear(n, 20_000);
        check("no night mode", s.nightText().equals("Mode nuit"));

        s.hear(told(60), 21_000);
        check("brighter: to the next ten", Arrays.equals(s.brighter(1), new int[] {StripControls.PCT, 70, 0}) && s.pct() == 70);
        s.hear(told(65), 22_000);
        check("from between two tens, up", s.brighter(1)[1] == 70);
        s.hear(told(65), 23_000);
        check("and down", s.brighter(-1)[1] == 60);
        s.hear(told(100), 24_000);
        check("full: nothing to send", s.brighter(1) == null);
        s.hear(told(10), 25_000);
        check("never off by dimming", s.brighter(-1)[1] == 5 && s.brighter(-1) == null);
        check("up again", s.brighter(1)[1] == 10);

        check("the owner's own colour comes first", s.colourAt(0)[0] == 332 && s.colourAt(0)[1] == 87 && s.chosen() == 0);
        check("another colour", Arrays.equals(s.pick(3), new int[] {StripControls.COLOUR, s.colourAt(3)[0], s.colourAt(3)[1]}) && s.chosen() == 3);
        check("the same one again: nothing to send", s.pick(3) == null);
        int[] blue = told(60);
        blue[2] = 222; blue[3] = 71;
        s.hear(blue, 26_000);
        check("a colour made in Ruban LED takes the first place", s.chosen() == 0 && s.colourAt(0)[0] == 222 && s.own() == (222 << 8 | 71));
        StripControls again = new StripControls();
        again.setOwn(222 << 8 | 71);
        check("and is remembered", again.colourAt(0)[0] == 222);
        again.setOwn(-1);
        check("no memory: as it was", again.colourAt(0)[0] == 222);

        check("off", Arrays.equals(s.toggle(), new int[] {StripControls.ON, 0, 0}) && !s.on());
        check("on", Arrays.equals(s.toggle(), new int[] {StripControls.ON, 1, 0}) && s.on());
        check("no animation at a stop", Arrays.equals(s.toggleHold(), new int[] {StripControls.HOLD, 0, 0}) && !s.hold());
        check("a broken message is refused", !s.hear(new int[3], 27_000));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
