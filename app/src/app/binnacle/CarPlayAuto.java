package app.binnacle;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * CarPlay auto-connect (Apps → Display; fork guillaume-rbe: on by default, shown in the centre):
 * when the dash starts and when the screen comes back on after the car slept, CarPlay is started
 * the same way the dock's CarPlay button starts it, but behind the dash, at once: no wait for the
 * brake or a door (the car is parked out of reach of the owner's flat, so a parked wake can't take
 * the iPhone from inside), and no wait for the car's Bluetooth audio either: xcertplay itself holds
 * the music until the car's Bluetooth audio is there (CarAudioGate), so the iPhone can join while
 * the car's Bluetooth is still coming back. Nothing shows while it tries. If xcertplay gives up, a
 * new attempt starts RETRY_MS later; one that hangs is ended after WINDOW_MS and started again; for
 * as long as the screen is on: CarPlay comes back with no tap whenever the iPhone is in the car. A
 * CarPlay session that drops is started again as soon as the dash hears it. Only End CarPlay (Settings) or the car
 * sleeping stops it, until the next wake.
 *
 * Only ICarPlayEmbed calls the dash already makes (start, disconnect) through CarPlayLink; nothing
 * here reaches the car, the MCU or a setting.
 */
final class CarPlayAuto {
    static final String KEY = "carplay_auto";
    static final String OFF = "off", BACKGROUND = "background", SHOW = "show";
    static final String DEFAULT = SHOW;

    /** Give up this long after asking for CarPlay: xcertplay's own three retries fit well inside it. */
    static final long WINDOW_MS = 90_000;
    /** First look after start or wake: just long enough for the link to xcertplay to settle. */
    static final long FIRST_LOOK_MS = 500;
    /** After an attempt that didn't connect, or a session that dropped, try again this soon. */
    static final long RETRY_MS = 3_000;
    /** Failed attempts in a row stretch the wait (3, 6, 12 s) up to this, so a car without the iPhone isn't busy all the time. */
    static final long RETRY_MAX_MS = 15_000;
    /** While CarPlay runs or connects, check on it this often (a dropped session is also heard at once). */
    static final long WATCH_MS = 10_000;

    interface Host {
        /** The iPhone connected on an attempt set to show CarPlay: bring it up in the centre window. */
        void showConnectedCarPlay();
    }

    private static final String TAG = "binnacle";
    /** Once per dash process: a theme recreation reconnects the link but is not a new start. */
    private static boolean triedSinceStart;

    private final Context context;
    private final SharedPreferences prefs;
    private final CarPlayLink link;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Static (per process), so a theme recreation of the dash keeps an attempt in flight: the new
    // screen's CarPlayAuto picks up its wait or its deadline instead of losing them.
    /** A start or wake is waiting for the link or the car's Bluetooth. */
    private static boolean pending;
    /** Attempts that failed since the last start, wake or connection (sets the wait before the next). */
    private static int failures;
    /** start() was sent by us and the outcome isn't known yet; given up at attemptUntil (uptime). */
    private static boolean attempt;
    private static long attemptUntil;

    CarPlayAuto(Context c, SharedPreferences prefs, CarPlayLink link, Host host) {
        this.context = c;
        this.prefs = prefs;
        this.link = link;
        this.host = host;
        // carried over from the screen this one replaces (theme change): keep waiting / keep the deadline
        if (attempt) handler.postDelayed(giveUp, Math.max(0, attemptUntil - SystemClock.uptimeMillis()));
        if (pending) arm(FIRST_LOOK_MS);
    }

    static String mode(SharedPreferences prefs) {
        String m = prefs.getString(KEY, DEFAULT);
        return SHOW.equals(m) || BACKGROUND.equals(m) ? m : OFF;
    }

    /** The link to xcertplay is up: the first time since the dash process started counts as a start. */
    void onLinkUp() {
        if (triedSinceStart) {
            if (pending) arm(FIRST_LOOK_MS);   // a wake that came before the link
            return;
        }
        triedSinceStart = true;
        request("dash start");
    }

    /** The screen came back on (the car woke). */
    void onScreenOn() {
        request("wake");
    }

    /** The screen went off (the car sleeps): nothing more to try until it wakes. */
    void onScreenOff() {
        pending = false;
        handler.removeCallbacks(look);
        endAttempt(false);
    }

    /**
     * The user opened CarPlay (or it was shown): this attempt is theirs now, not ours to end. The
     * watch goes on: if CarPlay drops later while the screen is on, it is started again.
     */
    void userTookOver() {
        attempt = false;
        handler.removeCallbacks(giveUp);
        if (pending) arm(WATCH_MS);
    }

    /** This screen is going (closed or recreated): its timers stop; an attempt's state stays for the next one. */
    void release() {
        handler.removeCallbacksAndMessages(null);
    }

    /** Live car data (DashApp: a run of speed messages, BrakeWake; not the demo feed). */
    static void seeCar(boolean atCar) {
        // fork guillaume-rbe: auto-connect no longer waits for the brake; kept for DashApp's call
    }

    /** The car went to sleep (screen off while parked): nothing more until the next wake. */
    static void carSleeps() {
        pending = false;   // a wake nobody came to ends here (the dash screen, if any, also stops its look)
    }

    private void request(String why) {
        if (OFF.equals(mode(prefs))) return;
        Log.i(TAG, "CarPlay auto-connect: " + why);
        pending = true;
        failures = 0;
        arm(FIRST_LOOK_MS);
    }

    private void arm(long delay) {
        handler.removeCallbacks(look);
        handler.postDelayed(look, delay);
    }

    private final Runnable look = new Runnable() {
        @Override public void run() {
            if (!pending) return;
            if (OFF.equals(mode(prefs))) { pending = false; return; }
            if (!link.connected()) return;                // onLinkUp looks again
            int s = link.state();
            if (attempt) { arm(WATCH_MS); return; }        // ours is still trying: its giveUp ends it
            if (CarPlayLink.running(s)) { arm(WATCH_MS); return; }   // on (or its settings are open): watch it, start it again if it drops
            if (s == CarPlayLink.STATE_NEEDS_SETUP) {      // permissions missing: that needs the user, quietly skip
                pending = false;
                Log.i(TAG, "CarPlay auto-connect: CarPlay needs setting up; not trying");
                return;
            }
            attempt = true;
            handler.removeCallbacks(giveUp);
            attemptUntil = SystemClock.uptimeMillis() + WINDOW_MS;
            handler.postDelayed(giveUp, WINDOW_MS);
            Log.i(TAG, "CarPlay auto-connect: asking for CarPlay in the background");
            link.start();
            arm(WATCH_MS);
        }
    };

    private final Runnable giveUp = new Runnable() {
        @Override public void run() {
            if (!attempt) return;
            Log.i(TAG, "CarPlay auto-connect: no iPhone within " + WINDOW_MS / 1000 + " s; trying again");
            endAttempt(true);
            retryLater();
        }
    };

    /** xcertplay's state, as the dash hears it. */
    void onCarPlayState(int state) {
        if (!attempt) {
            // not ours (a tap, or a session that was up): if it ended or failed, start again soon
            if (pending && (state == CarPlayLink.STATE_FAILED || state == CarPlayLink.STATE_IDLE)) arm(retryDelay());
            return;
        }
        if (state == CarPlayLink.STATE_STREAMING) {
            attempt = false;
            handler.removeCallbacks(giveUp);
            Log.i(TAG, "CarPlay auto-connect: connected");
            failures = 0;
            if (pending) arm(WATCH_MS);   // keep watching: a dropped session is started again
            if (SHOW.equals(mode(prefs))) host.showConnectedCarPlay();
        } else if (state == CarPlayLink.STATE_FAILED || state == CarPlayLink.STATE_NEEDS_SETUP) {
            Log.i(TAG, "CarPlay auto-connect: xcertplay gave up; trying again");
            endAttempt(true);
            if (state == CarPlayLink.STATE_FAILED) retryLater();
        } else if (state == CarPlayLink.STATE_PAUSED) {
            userTookOver();                                // xcertplay's own settings opened: the user is there
        }
    }

    /** Still waiting for the iPhone while the screen is on: look again later (not after End CarPlay or sleep). */
    private void retryLater() {
        if (!pending || OFF.equals(mode(prefs))) return;
        failures++;
        arm(retryDelay());
    }

    private static long retryDelay() {
        return Math.min(RETRY_MAX_MS, RETRY_MS << Math.min(Math.max(failures - 1, 0), 3));
    }

    private void endAttempt(boolean disconnect) {
        if (!attempt) return;
        attempt = false;
        handler.removeCallbacks(giveUp);
        // ends the retries and xcertplay's hotspot; a tap on CarPlay starts afresh
        if (disconnect && link.connected() && link.state() != CarPlayLink.STATE_STREAMING) link.disconnect();
    }
}
