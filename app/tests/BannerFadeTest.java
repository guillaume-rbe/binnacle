package app.binnacle;

/** Plain-Java checks for the banner's fade (run by tests/run.sh). Made-up roads and names only. */
public class BannerFadeTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        float f = BannerFade.FADE_MS;
        Route.Turn left300 = new Route.Turn("300", "m", 1, "Queen St", "Queen St");
        Route.Turn left200 = new Route.Turn("200", "m", 1, "Queen St", "Queen St");
        Route.Turn right = new Route.Turn("1.2", "km", 2, "King Rd", "King Rd");
        PhoneAlert msg = new PhoneAlert(7, "Messages", "Sam", "On my way", false);

        BannerFade b = new BannerFade();
        b.step(null, 16);
        check("nothing to show: settled", b.shown == null && b.settled(null));

        b.step(left300, 16);
        check("a new turn starts invisible", b.shown == left300 && b.level == 0 && !b.settled(left300));
        b.step(left300, f / 2);
        check("half way in", Math.abs(b.level - 0.5f) < 1e-4);
        b.step(left300, f);
        check("fully in, settled", b.level == 1 && b.settled(left300));

        b.step(left200, 16);
        check("a new distance changes in place", b.shown == left200 && b.level == 1 && b.settled(left200));

        b.step(right, f / 2);
        check("a different turn: the old one fades out first", b.shown == left200 && Math.abs(b.level - 0.5f) < 1e-4);
        b.step(right, f);
        check("then the new one takes its place", b.shown == right && b.level == 0);
        b.step(right, f);
        check("and fades in", b.shown == right && b.level == 1);

        b.step(msg, f);
        b.step(msg, f);
        check("a notification takes over the card", b.shown == msg && b.level == 1);
        b.step(new PhoneAlert(7, "Messages", "Sam", "On my way", false), 16);
        check("the same notification again: no fade", b.level == 1 && b.settled(b.shown));

        check("a reused uid with a different message is a new notification",
                !BannerFade.sameSlot(msg, new PhoneAlert(7, "Messages", "Alex", "Running late", false)));

        b.step(null, f / 4);
        check("gone: fades out", b.shown instanceof PhoneAlert && Math.abs(b.level - 0.75f) < 1e-4);
        b.step(null, f);
        check("then nothing", b.shown == null && b.level == 0 && b.settled(null));

        b.step(right, f);
        b.step(right, f);
        b.step(null, f / 2);
        b.step(right, f / 4);
        check("back before it was gone: fades in again from where it was", b.shown == right && Math.abs(b.level - 0.75f) < 1e-4);

        if (failures > 0) {
            System.out.println(failures + " failed");
            System.exit(1);
        }
        System.out.println("all banner fade checks passed");
    }
}
