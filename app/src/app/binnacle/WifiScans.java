package app.binnacle;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android's Wi-Fi auto-connect scanning, through fixed LocalShell commands (owner OK 4 Nov).
 *
 * Pause during CarPlay (Apps → Settings → General, on by default): while CarPlay connects,
 * runs or has its settings open, auto-connect scans are off, because each one takes the single
 * radio off CarPlay's Wi-Fi Direct channel for about a second and the music and calls stutter
 * (proved on drives, 3-4 Nov). When CarPlay ends they are on again. Car sleep stops both apps;
 * on wake the dash links to xcertplay again, which reports "idle", and scans go back on.
 *
 * The Wi-Fi icon turns scanning on and Wi-Fi off and on (END_CARPLAY's command), so Android
 * rejoins the saved home network at once; Android 10 lets no app ask Wi-Fi to connect directly.
 * With CarPlay running only WIFI_REJOIN (scans on, Wi-Fi on, one scan), which keeps CarPlay up;
 * with the pause on, only after the user confirms (scans stay on for that CarPlay session).
 *
 * Android 10 only: the command calls a binder transaction by number, which other versions
 * number differently. Nothing here reaches the car or the MCU.
 */
final class WifiScans {
    static final String KEY = "pause_wifi_scans";
    /** On unless switched off (owner, 5 Nov: the stutter fix should just work). */
    static final boolean DEFAULT = true;
    private static final String TAG = "Binnacle";
    private static final ExecutorService SHELL = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** What the dash last set successfully: null = untouched since it started. Main thread only. */
    private static Boolean scansOn;
    /** What the dash wants now (a command for it may still be running). Main thread only. */
    private static Boolean wanted;
    /**
     * The user chose Connect while CarPlay ran with scans paused: scans stay on for the rest of
     * that CarPlay session (an onResume or state change must not pause them again before home
     * Wi-Fi joins), and the pause applies again from the next one. Main thread only.
     */
    private static boolean overridden;
    /** CarPlay connecting, running or in its settings, as forCarPlay last heard. Main thread only. */
    private static boolean carplayNow;

    private WifiScans() {}

    static boolean supported() {
        return Build.VERSION.SDK_INT == 29;
    }

    static boolean paused(SharedPreferences prefs) {
        return supported() && prefs.getBoolean(KEY, DEFAULT);
    }

    /** CarPlay is connecting, running or has its settings open (true), or not (false). */
    static void forCarPlay(SharedPreferences prefs, boolean carplayRunning) {
        if (!supported()) return;
        boolean pause = prefs.getBoolean(KEY, DEFAULT);
        carplayNow = carplayRunning;
        if (!carplayRunning) overridden = false;                    // that CarPlay session is over
        else if (overridden) pause = false;
        if (!pause && scansOn == null && wanted == null) return;   // never touched: leave Android's own state
        final boolean wantOn = !(pause && carplayRunning);
        if (wanted != null && wanted == wantOn) return;             // already on its way (or done)
        wanted = wantOn;
        final LocalShell.Command cmd = wantOn ? LocalShell.Command.WIFI_SCANS_ON : LocalShell.Command.WIFI_SCANS_OFF;
        SHELL.execute(new Runnable() {
            @Override public void run() {
                boolean ok;
                try {
                    LocalShell.run(cmd);
                    ok = true;
                    Log.i(TAG, "Wi-Fi auto-connect scans " + (wantOn ? "on" : "off"));
                } catch (Exception e) {
                    ok = false;
                    Log.w(TAG, "Wi-Fi scans not changed: " + e.getMessage());
                }
                final boolean done = ok;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (done) scansOn = wantOn;
                        // failed (e.g. ADB not up yet right after boot): forget it, so the next call retries
                        else if (wanted != null && wanted == wantOn) wanted = scansOn;
                    }
                });
            }
        });
    }

    /** The Wi-Fi icon: scanning and Wi-Fi on, so the saved home network is joined again. */
    /** True when scans are paused while CarPlay runs (the switch, on by default) and can be. */
    static boolean pausedForCarPlay(SharedPreferences prefs) {
        return supported() && prefs.getBoolean(KEY, DEFAULT);
    }

    /** Where the rejoin says what it is doing: the Wi-Fi icon's note on the dash (toasts were easy to miss). */
    interface Note {
        /** busy: still working, the note stays until home Wi-Fi joins (or a timeout). */
        void show(String text, boolean busy);
    }

    /**
     * The first join after Wi-Fi comes back on can fail: on 9 Dec the scan found home Wi-Fi and
     * Android tried it, but the WPA handshake timed out the moment the radio switched its country
     * to NZ, and Android didn't try again for about 50 s (opening Android's Wi-Fi page, whose scan
     * joined it at once, was the way out). So if the dash isn't on Wi-Fi this long after the
     * rejoin, it scans once more (WIFI_REJOIN: scans on, Wi-Fi on, one scan; owner OK 9 Dec).
     */
    private static final long RETRY_MS = 15_000;

    /** The latest rejoin; a cancel moves it on, so a queued one is skipped and a running one stays quiet. */
    private static volatile int rejoinAttempt;

    /**
     * A tap while it looks (owner, 10 Nov): skips the rejoin's Wi-Fi off and on if its commands
     * haven't run yet (scans still go on, as promised to forCarPlay). Once
     * they have, Wi-Fi is already back on and Android carries on by itself, so the dash only stops
     * reporting on it (the Wi-Fi icon still shows when home Wi-Fi joins).
     */
    static void cancelRejoin() {
        rejoinAttempt++;
    }

    /** One more scan for a rejoin that hasn't joined yet (see RETRY_MS). Main thread. */
    private static void retry(Context context, SharedPreferences prefs, int attempt, Note note) {
        // cancelled or replaced, already joined, or Wi-Fi switched off since: leave it
        if (attempt != rejoinAttempt || onWifi(context) || !wifiEnabled(context)) return;
        // CarPlay started since with scanning paused (and not overridden): no scan under it
        if (carplayNow && !overridden && prefs.getBoolean(KEY, DEFAULT)) return;
        note.show("Recherche du Wi-Fi maison…", true);    // the note's own wait starts again
        SHELL.execute(new Runnable() {
            @Override public void run() {
                try {
                    LocalShell.Command cmd = LocalShell.Command.WIFI_REJOIN;
                    LocalShell.run(cmd);
                    Log.i(TAG, "home Wi-Fi not joined yet: scanning again");
                } catch (Exception e) {
                    Log.w(TAG, "Wi-Fi rescan failed: " + e.getMessage());
                }
            }
        });
    }

    /** On a Wi-Fi network now, asked live (the dash's own record stops updating while it is in the background). */
    private static boolean onWifi(Context context) {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        android.net.NetworkInfo ni = cm != null ? cm.getActiveNetworkInfo() : null;
        return ni != null && ni.isConnected() && ni.getType() == android.net.ConnectivityManager.TYPE_WIFI;
    }

    private static boolean wifiEnabled(Context context) {
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        return wm != null && wm.isWifiEnabled();
    }

    static void rejoin(Context context, SharedPreferences prefs, final boolean carplayRunning, final Note note) {
        rejoin(context, prefs, carplayRunning, false, note);
    }

    /**
     * pauseOverride: the user confirmed joining home Wi-Fi while CarPlay runs with scanning paused
     * (owner, 4 Dec: the dialog offered to end CarPlay, but he wants both; scans stay on until
     * this CarPlay session ends; the next one pauses them again).
     */
    static void rejoin(Context context, SharedPreferences prefs, final boolean carplayRunning, boolean pauseOverride, final Note note) {
        if (!supported()) {
            note.show("Wi-Fi à choisir dans Android", false);
            return;
        }
        if (carplayRunning && !pauseOverride && prefs.getBoolean(KEY, DEFAULT)) {
            note.show("Recherche en pause pendant CarPlay", false);
            return;
        }
        if (carplayRunning && pauseOverride) overridden = true;
        note.show("Recherche du Wi-Fi maison…", true);   // straight away: the commands below take a few seconds
        wanted = true;
        final int attempt = ++rejoinAttempt;
        SHELL.execute(new Runnable() {
            @Override public void run() {
                // cancelled before it started: only scans back on, which "wanted" already promised
                // (a CarPlay start meanwhile queued its OFF after this, so that still wins); no
                // Wi-Fi off and on
                final boolean skipped = attempt != rejoinAttempt;
                String msg;
                boolean ok = false;
                try {
                    if (skipped) {
                        LocalShell.Command cmd = LocalShell.Command.WIFI_SCANS_ON;
                        LocalShell.run(cmd);
                    } else if (carplayRunning) {
                        // CarPlay keeps the radio (the pause is off): turning Wi-Fi off would end it
                        LocalShell.Command cmd = LocalShell.Command.WIFI_REJOIN;
                        LocalShell.run(cmd);
                    } else {
                        // Wi-Fi is already on, so "svc wifi enable" alone does nothing and Android's
                        // next auto-connect scan can be minutes away (car, 6 Nov: no rejoin until a
                        // manual scan). Scans on, then Wi-Fi off and on, which connects straight
                        // away; the same approved command as End CarPlay.
                        LocalShell.Command cmd = LocalShell.Command.WIFI_SCANS_ON;
                        LocalShell.run(cmd);
                        cmd = LocalShell.Command.END_CARPLAY;
                        LocalShell.run(cmd);
                    }
                    ok = true;
                    msg = "Recherche du Wi-Fi maison…";
                } catch (Exception e) {
                    msg = "Wi-Fi impossible à activer : " + e.getMessage();
                }
                final String shown = msg;
                final boolean done = ok;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (done) scansOn = true; else wanted = scansOn;
                        if (attempt != rejoinAttempt) return;   // cancelled meanwhile: say nothing more
                        note.show(shown, done);   // done: stays until the dash is on Wi-Fi
                        final Context app = context.getApplicationContext();
                        if (done && !skipped) MAIN.postDelayed(new Runnable() {
                            @Override public void run() { retry(app, prefs, attempt, note); }
                        }, RETRY_MS);
                    }
                });
            }
        });
    }
}
