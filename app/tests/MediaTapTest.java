package app.binnacle;

/** Plain-Java checks for what a tap on a swipe card does (run by tests/run.sh). */
public class MediaTapTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check("playing: pause", MediaTap.onMedia(true, true, true, false, true) == MediaTap.PAUSE);
        check("playing while CarPlay is on screen: pause", MediaTap.onMedia(true, true, true, false, false) == MediaTap.PAUSE);
        check("paused here: play", MediaTap.onMedia(false, true, true, true, true) == MediaTap.PLAY);
        check("paused elsewhere (the car's own music): CarPlay, not play",
                MediaTap.onMedia(false, true, true, false, true) == MediaTap.OPEN);
        check("paused elsewhere, CarPlay already on screen: nothing",
                MediaTap.onMedia(false, true, true, false, false) == MediaTap.NONE);
        check("no media controls: CarPlay", MediaTap.onMedia(true, false, true, false, true) == MediaTap.OPEN);
        check("session not streaming: nothing", MediaTap.onMedia(true, true, false, false, false) == MediaTap.NONE);
        check("navigation: CarPlay", MediaTap.onNavigation(true) == MediaTap.OPEN);
        check("navigation, CarPlay on screen or not connected: nothing", MediaTap.onNavigation(false) == MediaTap.NONE);

        long g = MediaTap.PausedHere.GRACE_MS, lim = MediaTap.PausedHere.LIMIT_MS;
        MediaTap.PausedHere p = new MediaTap.PausedHere();
        check("nothing paused yet", !p.resumable(false, true, 0));
        p.paused(1000);
        check("paused here, car listening: resumable", p.resumable(false, true, 1500));
        check("car's Bluetooth audio gone: not resumable", !p.resumable(false, false, 1500));
        check("not while it still plays", !p.resumable(true, true, 1500));
        check("time limit passed: not resumable (the car may have switched with no word)",
                !p.resumable(false, true, 1000 + lim));
        check("just inside the limit: resumable", p.resumable(false, true, 1000 + lim - 1));

        p = new MediaTap.PausedHere();
        p.paused(1000);
        p.heard(true, 1200);               // the iPhone's last word from before the pause reached it
        check("a 'playing' before the pause is heard keeps it", p.resumable(false, true, 1300));
        p.heard(false, 1400);              // the pause reached the iPhone
        p.heard(true, 1500);               // played from elsewhere (wheel, iPhone) inside the grace
        check("played elsewhere after the pause was heard: cleared", !p.resumable(false, true, 1600));

        p = new MediaTap.PausedHere();
        p.paused(1000);
        p.heard(true, 1000 + g + 1);       // no pause ever reported, still playing after the grace
        check("still playing after the grace: cleared", !p.resumable(false, true, 1000 + g + 2));

        p = new MediaTap.PausedHere();
        p.paused(5000);
        p.played();
        check("played from the card: cleared", !p.resumable(false, true, 5001));
        p.paused(6000);
        p.heard(null, 6001);
        check("music gone: cleared", !p.resumable(false, true, 6002));
        p.paused(7000);
        check("paused again: resumable", p.resumable(false, true, 7001));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
