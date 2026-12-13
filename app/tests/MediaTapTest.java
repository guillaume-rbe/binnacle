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

        long g = MediaTap.PausedHere.GRACE_MS;
        MediaTap.PausedHere p = new MediaTap.PausedHere();
        check("nothing paused yet", !p.resumable(false, true));
        p.paused(1000);
        check("paused here, car listening: resumable", p.resumable(false, true));
        check("car's Bluetooth audio gone: not resumable", !p.resumable(false, false));
        check("not while it still plays", !p.resumable(true, true));
        p.heard(true, 1000 + g);          // the iPhone's last word before the pause reached it
        p.heard(false, 1000 + g + 1);
        check("a late 'playing' inside the grace keeps it", p.resumable(false, true));
        p.heard(true, 1000 + g + 2);      // played from elsewhere after the grace
        p.heard(false, 1000 + g + 3);     // then paused by the car
        check("played elsewhere then paused: not resumable", !p.resumable(false, true));
        p.paused(5000);
        p.played();
        check("played from the card: cleared", !p.resumable(false, true));
        p.paused(6000);
        p.heard(null, 6001);
        check("music gone: cleared", !p.resumable(false, true));
        p.paused(7000);
        p.forget();
        check("forget clears", !p.resumable(false, true));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
