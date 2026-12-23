package app.binnacle;

/** Plain-Java checks for the LED strip's line under the speed (run by tests/run.sh). */
public class StripLineTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static int[] all(int c) { int[] a = new int[StripLine.N]; java.util.Arrays.fill(a, c); return a; }

    /** Runs the drawing for [ms], a frame at a time, from [from]. */
    private static long run(StripLine s, long from, int ms) {
        for (int t = 0; t < ms; t += 16) s.step(from + t, 16);
        return from + ms;
    }

    public static void main(String[] args) {
        StripLine s = new StripLine();
        check("nothing heard: dark, nothing to animate", !s.step(0, 16) && !s.lit());

        check("a picture is taken", s.hear(all(0xffff0000), 1000));
        check("the same one again changes nothing", !s.hear(all(0xffff0000), 1500));
        long t = run(s, 1500, 600);
        check("full red, settled", s.colours()[0] == 0xffff0000 && s.lit() && !s.step(t, 16));

        s.hear(all(0xff0000ff), t);
        s.step(t, 16);
        int c = s.colours()[7];
        check("moves to the next colour, no jump", (c & 0xff) > 0 && (c & 0xff) < 255 && (c >> 16 & 0xff) > 0);
        t = run(s, t, 600);
        check("and gets there", s.colours()[7] == 0xff0000ff);

        s.hear(all(0x33ff0000), t);                       // 20 % at night
        t = run(s, t, 600);
        int a = s.colours()[0] >>> 24;
        check("a dim strip stays visible, dimmer than full", a > 90 && a < 160);

        int[] one = all(0x00ff0000);
        one[3] = 0xffff0000;
        s.hear(one, t);
        t = run(s, t, 600);
        check("each segment on its own", s.colours()[3] >>> 24 == 255 && s.colours()[4] >>> 24 == 0);

        run(s, t + StripLine.STALE_MS, 1000);
        check("Ruban LED gone quiet: dark", !s.lit());

        check("a broken message is refused", !s.hear(null, 0) && !s.hear(new int[3], 0));
        int[] mine = all(0xffffffff);
        StripLine k = new StripLine();
        k.hear(mine, 0);
        mine[0] = 0;
        run(k, 0, 600);
        check("the sender's array is copied", k.colours()[0] == 0xffffffff);
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
