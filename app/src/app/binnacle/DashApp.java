package app.binnacle;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.PreferenceManager;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Owns the one CarState and the active feed for the whole process, so the forward-camera trigger
 * keeps working while CarPlay or the camera is in front of the dash.
 */
public class DashApp extends Application implements Feed.Sink, SharedPreferences.OnSharedPreferenceChangeListener {

    public interface Listener {
        void onCarChanged(int code);
    }

    /** Same debounce as the stock launcher: at most one camera open/close per second. */
    private static final long CAMERA_DEBOUNCE_MS = 1000;
    /**
     * Feed watchdog: while the car is moving the CAN app sends about 7 messages a second. This long
     * with nothing at all means the data stopped (canapp alive but silent: a stalled serial link, an
     * MCU reset), and the last speed and gear must not stay on screen as if live. Logger captures
     * 28-31 Oct (~45,600 speed messages in D/R while moving): gap between any two messages median
     * 0.14 s, p99.9 0.98 s, longest 2.6 s (speed alone pauses up to ~3 s cruising, ~6 s crawling,
     * so it re-arms on any code), so 8 s is ~3x the worst real gap. Armed whenever the speed is
     * above 0 outside Park: in D/R as measured, and also while the gear is still unknown after a
     * reset (until the next code 11). Stopped, the car may legitimately have nothing new to say:
     * then the GPS tells (gpsMotion).
     */
    static final long STALE_MS = 8000;
    static final String STALE_PROBLEM = "No car data, reconnecting";

    public final CarState car = new CarState();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Feed feed;
    private boolean demo;
    private String problem;
    private boolean lastFrontCam;
    private long lastCameraActionMs;
    private CarArt art;
    private int artColour = Integer.MIN_VALUE;
    private boolean artLoading;
    private boolean rainbowRoad;

    /**
     * The car sends lights/info (code 9) only when something changes, not when we subscribe, so
     * after the dash restarts (an update, a crash) the light and warning icons stayed blank until
     * the next change. The last code 9 is kept here and restored if it is recent enough to still be
     * true. Momentary values (indicators, the attention pulse) are never restored.
     */
    private static final String LIGHTS = "last_code9";
    private static final long LIGHTS_MAX_AGE_MS = 30 * 60_000L;
    private static final java.util.Set<String> NOT_RESTORED = new java.util.HashSet<>(
            java.util.Arrays.asList("leftlight", "rightlight", "driverwarning"));

    /** What saveLights last wrote, and when (wall clock). */
    private final java.util.Map<String, Object> lightsSaved = new java.util.HashMap<>();
    private long lightsSavedAt;
    /** Unchanged lights are written again only this often, to keep "_at" well inside LIGHTS_MAX_AGE_MS. */
    private static final long LIGHTS_REFRESH_MS = 5 * 60_000L;

    /**
     * Code 9 comes several times a second (every indicator blink): it is only written when a
     * restored value changes, or now and then to keep its time fresh (audit D9, flash wear).
     */
    private void saveLights(Bundle b) {
        java.util.Map<String, Object> next = new java.util.HashMap<>();
        for (String k : b.keySet()) {
            if (NOT_RESTORED.contains(k)) continue;
            Object v = b.get(k);
            if (v instanceof Boolean || v instanceof Integer) next.put(k, v);
        }
        long now = System.currentTimeMillis();
        long age = now - lightsSavedAt;
        if (next.equals(lightsSaved) && age >= 0 && age < LIGHTS_REFRESH_MS) return;
        SharedPreferences.Editor e = getSharedPreferences(LIGHTS, MODE_PRIVATE).edit().clear();
        for (java.util.Map.Entry<String, Object> en : next.entrySet()) {
            Object v = en.getValue();
            if (v instanceof Boolean) e.putBoolean(en.getKey(), (Boolean) v);
            else e.putInt(en.getKey(), (Integer) v);
        }
        e.putLong("_at", now).apply();
        lightsSaved.clear();
        lightsSaved.putAll(next);
        lightsSavedAt = now;
    }

    private void restoreLights() {
        SharedPreferences p = getSharedPreferences(LIGHTS, MODE_PRIVATE);
        long age = System.currentTimeMillis() - p.getLong("_at", 0);
        if (age < 0 || age > LIGHTS_MAX_AGE_MS) return;
        Bundle b = new Bundle();
        for (java.util.Map.Entry<String, ?> en : p.getAll().entrySet()) {
            if (en.getKey().startsWith("_")) continue;
            Object v = en.getValue();
            if (v instanceof Boolean) b.putBoolean(en.getKey(), (Boolean) v);
            else if (v instanceof Integer) b.putInt(en.getKey(), (Integer) v);
        }
        if (!b.isEmpty()) car.apply(9, b, false);
    }

    /** 7:00 to 18:59 local time: a guess for Auto before the car has said anything. */
    private static boolean daytime() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    public static DashApp get(android.content.Context c) { return (DashApp) c.getApplicationContext(); }

    @Override public void onCreate() {
        super.onCreate();
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        applyTextSize();
        // until the car's screen level is known, Auto starts in the theme it last used; a fresh install
        // has none, and the CAN app only sends the level when it changes, so it goes by the clock
        String mode = prefs.getString("theme", "auto");
        Style.applyTheme("light".equals(mode) || ("auto".equals(mode) && prefs.getBoolean("theme_last_light", daytime())));
        rainbowRoad = prefs.getBoolean("autopilot_rainbow", false);
        powerEstimatedSaved = prefs.getBoolean(POWER_ESTIMATED, false);   // applied in startFeed
        readDrawPrefs();
        startFeed();
        startCompass();
        StartupVolume.start(this, prefs);
        BluetoothKeepOn.start(this, prefs);   // does nothing until the Unit tab switch is on
        AdbFirewall.apply(prefs);   // the unit's ADB off the Wi-Fi unless Network ADB is on
        AdbFirewall.watchScreen(this, prefs);
        stockCameraFallback();      // revoking the camera permission restarts the app, so this catches it
        updatePhoneAlerts();
        registerReceiver(new android.content.BroadcastReceiver() {
            // the car waking: catch a Home or permission change before the first Drive
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                wokeFromSleepDuringCall();   // a car sleep that came during a call counts now
                stockCameraFallback();
                updatePhoneAlerts();
            }
        }, new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON));
        registerReceiver(new android.content.BroadcastReceiver() {
            // the car sleeping (screen off in Park): CarPlay auto-connect waits for someone at the car again.
            // Here, not in the dash screen, so it holds whether or not the dash exists then.
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                sleptInCall = false;
                callScreenOffAt = 0;
                if (!car.moving() && car.speedKmh() < 1) {
                    // during a call this is the firmware's Telecom, not the car (see DashActivity):
                    // decided at the next screen-on, by how long the screen stayed off
                    if (StartupVolume.inCall(DashApp.this)) callScreenOffAt = android.os.SystemClock.elapsedRealtime();
                    else { brakeWake.reset(); CarPlayAuto.carSleeps(); }
                }
                updatePhoneAlerts();   // phone notifications sleep with the screen
            }
        }, new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF));
        watchLogger();
        stripControls.setOwn(prefs.getInt(STRIP_OWN, -1));
        watchStrip();
        new Thread(new Runnable() {
            @Override public void run() { CarPacks.removeLegacy(DashApp.this); }
        }, "car-pack-cleanup").start();
    }

    // ---- the owner's LED strip (Ruban LED, app.rubanled; fork, 23 Dec): the line under the speed ----

    /** onCarChanged code: the LED strip shows something new. */
    public static final int STRIP_CHANGED = -7;
    /** Held by Ruban LED only (it defines it, signature level): nobody else can send the colours. */
    private static final String STRIP_PERMISSION = "app.rubanled.permission.SHARE_STRIP";
    private final StripLine strip = new StripLine();
    StripLine strip() { return strip; }

    /** onCarChanged code: Ruban LED's settings changed (the strip's page in the right panel). */
    public static final int STRIP_CONTROLS_CHANGED = -8;
    private static final String STRIP_OWN = "strip_own_colour";
    private final StripControls stripControls = new StripControls();
    StripControls stripControls() { return stripControls; }

    /**
     * An order from the strip's page {what, a, b} (StripControls), to Ruban LED and nobody else: only
     * the holder of its own permission gets it. The owner's strip, over Bluetooth from that app;
     * nothing of it reaches the car (owner OK 23 Dec; pinned in both guards).
     */
    void sendStrip(int[] order) {
        sendBroadcast(new android.content.Intent("app.binnacle.STRIP_ORDER").setPackage("app.rubanled").putExtra("order", order), STRIP_PERMISSION);
    }

    /** Ruban LED sends the dashboard strip's colours as it writes them to the strip, and its settings with them. */
    private void watchStrip() {
        registerReceiver(new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                int[] colours, controls;
                try {
                    colours = i.getIntArrayExtra("dashboard");
                    controls = i.getIntArrayExtra("controls");      // Ruban LED 1.2 and later
                } catch (RuntimeException e) {
                    return;                             // unreadable: as if it hadn't come
                }
                long now = android.os.SystemClock.elapsedRealtime();
                if (strip.hear(colours, now))
                    for (Listener l : listeners) l.onCarChanged(STRIP_CHANGED);
                int own = stripControls.own();
                if (stripControls.hear(controls, now)) {
                    if (stripControls.own() != own) prefs.edit().putInt(STRIP_OWN, stripControls.own()).apply();
                    for (Listener l : listeners) l.onCarChanged(STRIP_CONTROLS_CHANGED);
                }
            }
        }, new android.content.IntentFilter("app.rubanled.STRIP"), STRIP_PERMISSION, null);
    }

    // ---- phone notifications (PhoneAlerts, owner OK 3 Dec): a banner over the centre ----

    /** onCarChanged code: a phone notification appeared or went. */
    public static final int PHONE_ALERT_CHANGED = -6;
    /** How long the banner stays (unless the phone says it was read first). */
    static final long PHONE_ALERT_MS = 8000;
    private PhoneAlerts phoneAlerts;
    private PhoneAlert phoneAlert;
    private long phoneAlertUntil;
    /** The camera is up: a notification waits, its 8 s not started, until it closes (owner, 3 Dec). */
    private boolean phoneAlertHeld;

    private void updatePhoneAlerts() {
        // with Binnacle's CarPlay only (the iPhone knows the dash from its pairing; the switch shows only then)
        // fork guillaume-rbe: never on, whatever was saved (no phone notifications on this screen)
        boolean on = false;
        // asleep while the car sleeps when Keep Bluetooth on is on: the radio then stays up all night, and the
        // iPhone's LE link would wake the dash for each notification (before, the sleep turned it off)
        android.os.PowerManager power = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (power != null && !power.isInteractive() && prefs.getBoolean(BluetoothKeepOn.KEY, BluetoothKeepOn.DEFAULT)) on = false;
        if (on && phoneAlerts == null) {
            phoneAlerts = new PhoneAlerts(this, phoneAlertSink);
            phoneAlerts.start();
        } else if (!on && phoneAlerts != null) {
            phoneAlerts.stop();
            phoneAlerts = null;
            clearPhoneAlert();
        }
    }

    private final PhoneAlerts.Sink phoneAlertSink = new PhoneAlerts.Sink() {
        @Override public void onPhoneAlert(PhoneAlert a) {
            phoneAlert = a;
            startPhoneAlertClock();
            for (Listener l : listeners) l.onCarChanged(PHONE_ALERT_CHANGED);
        }
        @Override public void onPhoneAlertGone(int uid) {
            if (phoneAlert != null && phoneAlert.uid == uid) clearPhoneAlert();   // read on the phone
        }
    };

    /** The banner's 8 s from now, or no end yet while it is held for the camera. */
    private void startPhoneAlertClock() {
        main.removeCallbacks(phoneAlertEnd);
        if (phoneAlertHeld) { phoneAlertUntil = Long.MAX_VALUE; return; }
        phoneAlertUntil = android.os.SystemClock.uptimeMillis() + PHONE_ALERT_MS;
        main.postDelayed(phoneAlertEnd, PHONE_ALERT_MS);
    }

    /**
     * While the camera is up the banner stays off it, so a notification that comes in then (or
     * one on show when it opens) waits and gets its full 8 s once the camera closes, unless it
     * is read on the phone first.
     */
    void holdPhoneAlerts(boolean held) {
        if (held == phoneAlertHeld) return;
        phoneAlertHeld = held;
        if (phoneAlert == null) return;
        startPhoneAlertClock();
        for (Listener l : listeners) l.onCarChanged(PHONE_ALERT_CHANGED);
    }

    private final Runnable phoneAlertEnd = new Runnable() {
        @Override public void run() { clearPhoneAlert(); }
    };

    private void clearPhoneAlert() {
        main.removeCallbacks(phoneAlertEnd);
        if (phoneAlert == null) return;
        phoneAlert = null;   // nothing kept once the banner is gone
        for (Listener l : listeners) l.onCarChanged(PHONE_ALERT_CHANGED);
    }

    /** Demo data: a sample banner every 20 s, a message then a missed call (for screenshots and checks). */
    private int demoAlerts;
    private final Runnable demoAlert = new Runnable() {
        @Override public void run() {
            if (!demo) return;
            boolean missed = demoAlerts++ % 2 == 1;
            phoneAlertSink.onPhoneAlert(missed ? new PhoneAlert(-2, "Phone", "Sam Taylor", "", true)
                    : new PhoneAlert(-1, "Messages", "Sam Taylor", "On my way, there in 10 min. Want anything from the shop?", false));
            main.postDelayed(this, 20_000);
        }
    };

    /** The notification on show, or null. */
    PhoneAlert phoneAlert() {
        return phoneAlert != null && android.os.SystemClock.uptimeMillis() < phoneAlertUntil ? phoneAlert : null;
    }

    /** A tap on the banner. */
    void dismissPhoneAlert() { clearPhoneAlert(); }

    // ---- the optional drive logger must never run unnoticed: the dash always shows a badge ----

    /** onCarChanged code: a logger was installed/removed or started/stopped recording. */
    public static final int LOGGER_CHANGED = -5;
    static final String LOGGER_PKG = "app.binnacle.logger", OLD_LOGGER_PKG = "com.lotech.tesladash";
    private static final String LOGGER_PERMISSION = "app.binnacle.permission.CONTROL_LOGGER";
    private boolean loggerInstalled, oldLoggerInstalled, loggerRecording;

    /** A logger app is installed (this one or the old one that also recorded location). */
    public boolean loggerInstalled() { return loggerInstalled; }
    public boolean oldLoggerInstalled() { return oldLoggerInstalled; }
    /** The logger reported that it is recording. */
    public boolean loggerRecording() { return loggerRecording; }

    private void watchLogger() {
        android.content.IntentFilter pkgs = new android.content.IntentFilter();
        pkgs.addAction(android.content.Intent.ACTION_PACKAGE_ADDED);
        pkgs.addAction(android.content.Intent.ACTION_PACKAGE_REMOVED);
        pkgs.addAction(android.content.Intent.ACTION_PACKAGE_REPLACED);
        pkgs.addDataScheme("package");
        registerReceiver(new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                checkLogger();
                // the CAN app installed, updated or removed: pick the feed again (CanAppCheck)
                android.net.Uri u = i.getData();
                if (u != null && CanFeed.SVC_PKG.equals(u.getSchemeSpecificPart())) startFeed();
            }
        }, pkgs);
        // only the logger (same signing key) can send its state
        registerReceiver(new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                loggerRecording = i.getBooleanExtra("running", false);
                for (Listener l : listeners) l.onCarChanged(LOGGER_CHANGED);
            }
        }, new android.content.IntentFilter("app.binnacle.logger.STATE"), LOGGER_PERMISSION, null);
        checkLogger();
    }

    /** Which loggers are installed; asks the current one whether it is recording. */
    void checkLogger() {
        loggerInstalled = installed(LOGGER_PKG);
        oldLoggerInstalled = installed(OLD_LOGGER_PKG);
        if (!loggerInstalled) loggerRecording = false;
        else sendBroadcast(new android.content.Intent("app.binnacle.logger.QUERY").setPackage(LOGGER_PKG), LOGGER_PERMISSION);
        for (Listener l : listeners) l.onCarChanged(LOGGER_CHANGED);
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Set by the dash while it is up: ends Binnacle's CarPlay session and keeps it ended. */
    private Runnable carPlayEnder;

    void setCarPlayEnder(Runnable ender) { carPlayEnder = ender; }

    /** Clears it only if it is still this one (a recreated dash may have set its own already). */
    void clearCarPlayEnder(Runnable ender) { if (carPlayEnder == ender) carPlayEnder = null; }

    /**
     * End CarPlay from anywhere (Settings' End CarPlay card): tells xcertplay to stop and stay
     * stopped and closes the dash's CarPlay window, before the caller cycles Wi-Fi. Wi-Fi off and
     * on alone looked like a dropped connection, so xcertplay reconnected by itself, and the dash
     * restarted it when its CarPlay window came back (owner, 13 Nov). Main thread only. With
     * ZLink (no xcertplay link) there is nothing to tell: Wi-Fi off and on is all it gets.
     */
    void endCarPlaySession() {
        Runnable r = carPlayEnder;
        if (r != null) r.run();
    }

    /** onCarChanged code: a car-picture pack finished downloading (or failed); screens showing it refresh. */
    public static final int PACKS_CHANGED = -4;

    /** Tell every screen something changed outside the car feed (e.g. PACKS_CHANGED). */
    public void notifyChanged(int code) {
        for (Listener l : listeners) l.onCarChanged(code);
    }

    /** onCarChanged code for a new GPS heading. */
    public static final int HEADING_CHANGED = -3;
    private final Compass compass = new Compass(this, new Compass.Sink() {
        @Override public void onHeading() {
            for (Listener l : listeners) l.onCarChanged(HEADING_CHANGED);
        }
        @Override public void onFix(long atMs, float speedMs) {
            gpsMotion.fix(atMs, speedMs);
            // the feed went quiet while stopped (red light, Park, a wake) and the car now drives off:
            // GPS says driving for a few seconds, the screen is on (not a sleeping car on a ferry or a
            // trailer) and no car message came for STALE_MS (17 Nov audit #7)
            long now = android.os.SystemClock.elapsedRealtime();
            if (liveFeed() && !staleRecovering && now - lastMessageMs >= STALE_MS && gpsMotion.moving(now)
                    && screenOn()) {
                onStale("with the GPS saying driving");
            }
        }
    });
    private final GpsMotion gpsMotion = new GpsMotion();
    /** When the CAN feed last sent anything (or was started), elapsed ms. Main thread. */
    private long lastMessageMs = android.os.SystemClock.elapsedRealtime();

    /** The live CAN feed is in use (not the demo). */
    private boolean liveFeed() { return !demo && feed instanceof CanFeed; }

    private boolean screenOn() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    /** GPS heading for the compass; starts once location is granted (also retried from the dash). */
    public Compass compass() { return compass; }
    public void startCompass() { compass.start(); }

    private void startFeed() {
        if (feed != null) feed.stop();
        // No stock CAN app (emulator / other device) -> demo, so the UI is never just blank. With the
        // app installed it is always the live feed, which retries until the service answers.
        demo = prefs.getBoolean("demo", false) || !CanFeed.installed(this);
        if (demo) feed = new DemoFeed(this);
        main.removeCallbacks(demoAlert);
        if (demo) main.postDelayed(demoAlert, 5000);
        else if (CanAppCheck.allowed(this, prefs)) feed = new CanFeed(this, this);
        else feed = untestedCanApp;   // a CAN app build not known to number its methods as expected
        lastMessageMs = android.os.SystemClock.elapsedRealtime();   // give a new feed STALE_MS to speak
        // Never let values from the previous feed (e.g. simulated ones) pass as live readings.
        car.reset();
        startLogs();
        // demo values never train the power check; live starts from what the last live drive found
        car.demoPower = demo;
        car.powerDecoder.setEstimating(!demo && powerEstimatedSaved);
        if (!demo) restoreLights();
        lastFrontCam = false;
        main.removeCallbacks(cameraAction);
        cameraPending = false;
        main.removeCallbacks(stalled);
        main.removeCallbacks(staleRetry);
        staleRecovering = false;
        Updater.Status.gear(this, false);
        problem = null;
        for (Listener l : listeners) l.onCarChanged(-1);
        feed.start();
    }

    /** Stands in for the CAN feed on an untested CAN app build: never binds, only says why. */
    private final Feed untestedCanApp = new Feed() {
        @Override public void start() { onStatus(CanAppCheck.PROBLEM); }
        @Override public void stop() {}
    };

    /**
     * Fires STALE_MS after the last live message while the speed was above 0 outside Park (re-armed
     * by every message in onData); the GPS check (Compass sink) does the same for a feed that went
     * quiet while stopped. Clears the screen like a lost feed, then subscribes afresh: the old
     * registration is dropped (unregister) and a new one made (register), the same two calls as
     * always. The watchdog itself re-arms only once data with the car moving comes back; until any
     * data comes back, staleRetry subscribes again with a growing pause (audit D5: one retry, then
     * "no car data" for good).
     */
    private final Runnable stalled = new Runnable() {
        @Override public void run() {
            if (!liveFeed() || car.speed <= 0 || car.gear == CarState.GEAR_P) return;
            onStale("while moving");
        }
    };

    /** The feed went silent: clear the screen, say so and subscribe again (with growing pauses). */
    private void onStale(String why) {
        android.util.Log.w("binnacle", "no CAN data for " + STALE_MS + " ms " + why + ": subscribing again");
        staleRecovering = true;
        onStatus(STALE_PROBLEM);
        resubscribe();
        staleRetryMs = STALE_MS;
        main.removeCallbacks(staleRetry);
        main.postDelayed(staleRetry, staleRetryMs);
    }

    /** Longest pause between new subscriptions while the feed stays silent. */
    static final long STALE_RETRY_MAX_MS = 60_000;
    private long staleRetryMs;
    /**
     * True from the watchdog firing until live data (or a feed switch) arrives. Kept apart from
     * the on-screen message: a bind or registration error during a retry replaces that message
     * but must not end the retries.
     */
    private boolean staleRecovering;

    /** Still no data since the watchdog fired: subscribe again, waiting twice as long each time. */
    private final Runnable staleRetry = new Runnable() {
        @Override public void run() {
            if (!liveFeed() || !staleRecovering) return;
            android.util.Log.w("binnacle", "still no CAN data: subscribing again");
            resubscribe();
            staleRetryMs = Math.min(staleRetryMs * 2, STALE_RETRY_MAX_MS);
            main.postDelayed(staleRetry, staleRetryMs);
        }
    };

    /** Drops the registration and makes a new one (unregister, register: the same two calls as always). */
    private void resubscribe() {
        feed.stop();
        feed = new CanFeed(DashApp.this, DashApp.this);
        feed.start();
    }

    private void applyTextSize() {
        int pct;
        try {
            pct = Integer.parseInt(prefs.getString("text_size", "100"));
        } catch (RuntimeException e) {
            pct = 100;
        }
        Style.textScale = Math.max(100, Math.min(130, pct)) / 100f;
    }

    /** onCarChanged code telling the screens to rebuild in the new theme. */
    public static final int THEME_CHANGED = -2;
    /**
     * Auto theme: how long the screen level must stay past a threshold before the theme follows.
     * Going dark waits longer (a tunnel shouldn't flick it); going back to light is quicker, so a
     * wrong dark clears soon (owner, 30 Nov: dark for ~30 s after a carpark).
     */
    private static final long THEME_SETTLE_DARK_MS = 30_000, THEME_SETTLE_LIGHT_MS = 10_000;
    /**
     * Screen-brightness levels (0-100) for Auto: dark at or below, light at or above. Recorded on
     * the owner's car (29 Oct logs): 15 at night; 76-100 by day; 28-48 by day in a dim garage,
     * with the Tesla still in light mode. A dim carpark crossed the old dark level of 30 on 30 Nov
     * and turned the dash dark. Dark at 20 sits between night (15) and the dim-daylight floor
     * (28); light at 28 brings a dash that went dark (a tunnel) back to light in such a garage.
     */
    private static final int AUTO_DARK = 20, AUTO_LIGHT = 28;
    private final Runnable themeSwitch = new Runnable() { @Override public void run() { updateTheme(true); } };
    private boolean themeWantLight, themePending;

    /**
     * Theme setting (Display): light, dark, or auto = follow the car's screen brightness (code 18,
     * dark at or below AUTO_DARK, light at or above AUTO_LIGHT), after it holds for
     * THEME_SETTLE_DARK_MS / THEME_SETTLE_LIGHT_MS.
     * Call with now = true to apply at once (setting changed, timer fired).
     */
    void updateTheme(boolean now) {
        String mode = prefs.getString("theme", "auto");
        // Auto follows the brightness the car sets for the screen (code 18), which tracks the Tesla's
        // own display: headlights flipped at dusk and go off when parked at night (in-car, 29 Oct).
        // Hysteresis: dark at or below AUTO_DARK, light at or above AUTO_LIGHT, keep it in between;
        // a switch under way carries on through readings in between (the level ramps and jitters
        // near a threshold, and each such reading used to restart the wait). Until the level is
        // known, keep the current theme.
        boolean want;
        if ("auto".equals(mode)) {
            int lvl = car.screenLevel;
            if (lvl < 0) { themePending = false; main.removeCallbacks(themeSwitch); return; }
            if (lvl <= AUTO_DARK) want = false;
            else if (lvl >= AUTO_LIGHT) want = true;
            else if (themePending) want = themeWantLight;
            else return;
        } else {
            want = "light".equals(mode);
        }
        if ("auto".equals(mode) && !now && want != Style.light) {
            if (want != themeWantLight || !themePending) {
                themeWantLight = want;
                themePending = true;
                main.removeCallbacks(themeSwitch);
                main.postDelayed(themeSwitch, want ? THEME_SETTLE_LIGHT_MS : THEME_SETTLE_DARK_MS);
            }
            return;
        }
        themePending = false;
        main.removeCallbacks(themeSwitch);
        if (want == Style.light) return;
        if (!now) return;
        Style.applyTheme(want);
        prefs.edit().putBoolean("theme_last_light", want).apply();
        for (Listener l : listeners) l.onCarChanged(THEME_CHANGED);
    }

    /** Rainbow road on Autopilot (Dash settings), cached so the draw loop never reads preferences. */
    public boolean rainbowRoad() { return rainbowRoad; }

    public boolean isDemo() { return demo; }

    /** DashActivity is in front (resumed): it opens the in-dash camera itself. */
    private boolean dashResumed;
    void setDashResumed(boolean r) { dashResumed = r; }

    /** Pref: the car's power reading was last found unusable, so the bar shows an estimate. */
    static final String POWER_ESTIMATED = "power_estimated";
    private boolean powerEstimatedSaved;

    /** Speed data after a wake: the brake pedal woke the car (CarPlay auto-connect). Main thread only. */
    private final BrakeWake brakeWake = new BrakeWake();

    /**
     * A parked screen-off during a call is taken to be the firmware's Telecom (it turns the screen
     * off 5 s after a call goes active; CarPlay turns it straight back on). If the screen instead
     * stayed off longer than this, the car slept during the call: at that wake it counts as a
     * car sleep after all (the brake latch resets and the dash ends the old CarPlay session), unless
     * the call is still on.
     */
    static final long CALL_SCREEN_OFF_MS = 15_000;
    /** elapsedRealtime of a parked screen-off during a call, 0 = none (main thread only). */
    private long callScreenOffAt;
    /** This wake follows a car sleep during a call; until the next screen-off. */
    private boolean sleptInCall;
    /** elapsedRealtime of the last brake wake (main thread only). */
    private long brakeAt;

    /** At screen-on (DashApp and the dash screen both ask, either first): did the car sleep during a call? */
    boolean wokeFromSleepDuringCall() {
        if (callScreenOffAt != 0
                && android.os.SystemClock.elapsedRealtime() - callScreenOffAt > CALL_SCREEN_OFF_MS
                && !StartupVolume.inCall(this)) {
            // speed data may already have latched this wake's brake before the screen-on got here
            if (brakeAt < callScreenOffAt) {
                brakeWake.reset();
                CarPlayAuto.carSleeps();
            }
            sleptInCall = true;
        }
        callScreenOffAt = 0;
        return sleptInCall;
    }

    // ---- the trip and the charge (fork, 23 Dec): fed here, whichever app is in front ----

    private static final String TRIP = "trip_log", CHARGE = "charge_log";
    private static final long TRIP_SAVE_MS = 60_000;
    private TripLog trip;
    private ChargeLog charge;
    private boolean logsDemo, tripMoving;
    private long tripSavedAt;
    TripLog trip() { return trip; }
    ChargeLog charge() { return charge; }

    /** The saved ones for the live feed, empty ones for the demo: its kilometres never count for real. */
    private void startLogs() {
        if (trip != null && logsDemo == demo) return;
        logsDemo = demo;
        trip = new TripLog();
        charge = new ChargeLog();
        if (demo) return;
        trip.load(prefs.getString(TRIP, null));
        charge.load(prefs.getString(CHARGE, null));
    }

    private void feedLogs() {
        long at = SystemClock.elapsedRealtime(), wall = System.currentTimeMillis();
        int soc = soc();
        // lights restored from before a restart don't say whether the car is charging now
        boolean told = car.raw.containsKey(9), charging = told && car.charging;
        trip.feed(at, wall, car.speedKmh(), car.gear, soc, charging);
        boolean news = told && charge.feed(wall, charging, soc, car.odometer);
        if (demo) return;
        if (news) prefs.edit().putString(CHARGE, charge.save()).apply();
        // once a minute on the road, and on reaching Park: the dash stops when the car sleeps
        boolean moving = car.gear != CarState.GEAR_P && trip.any();
        if (moving != tripMoving || moving && at - tripSavedAt >= TRIP_SAVE_MS) {
            tripMoving = moving;
            tripSavedAt = at;
            if (trip.any()) prefs.edit().putString(TRIP, trip.save(wall)).apply();
        }
    }

    private static final String SOC_FIELD_MOVES = "soc_field_moves";
    /** Watches the car's own % field; once it has changed, it is trusted from then on (saved). */
    private final BatteryDecoder.LevelWatch levelWatch = new BatteryDecoder.LevelWatch();
    private boolean levelChecked;

    boolean batteryLevelMoves() {
        if (!levelChecked) {
            levelWatch.moved = prefs.getBoolean(SOC_FIELD_MOVES, false);
            levelChecked = true;
        }
        if (levelWatch.moved || demo) return levelWatch.moved;
        // the field seen to change, or jhmail a range that fits it for 10 s (issue #91, 17 Nov)
        long now = SystemClock.elapsedRealtime();
        if (levelWatch.seeRange(car.jhmail, car.soc, Units.carMiles(car), now) || levelWatch.see(car.soc, now)) {
            prefs.edit().putBoolean(SOC_FIELD_MOVES, true).apply();
        }
        return levelWatch.moved;
    }

    /** The battery %, -1 while the car hasn't said (BatteryDecoder). */
    int soc() { return BatteryDecoder.pick(BatteryDecoder.percent(car.jhmail), car.soc, batteryLevelMoves()); }

    public String feedProblem() { return problem; }
    public SharedPreferences prefs() { return prefs; }

    public void addListener(Listener l) { listeners.addIfAbsent(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    @Override public void onData(int code, Bundle data) {
        try {
            car.apply(code, data);
            if (code == 9 || code == 10 || code == 11) feedLogs();
            if (code == 10 && car.powerEstimated() != powerEstimatedSaved && !demo) {
                // remembered so a restart doesn't flash the bad reading before it is spotted again
                powerEstimatedSaved = car.powerEstimated();
                prefs.edit().putBoolean(POWER_ESTIMATED, powerEstimatedSaved).apply();
            }
            if (code == 16) onFrontCam(car.frontCamRequest);
            // real speed readings keep coming with the screen on: the brake woke the car (255, sent while
            // charging and for a moment at a wake, doesn't count)
            if (code == 10 && !demo && data.containsKey("carspeed") && !car.noSpeed
                    && screenOn() && brakeWake.feed(android.os.SystemClock.elapsedRealtime())) {
                brakeAt = android.os.SystemClock.elapsedRealtime();
                CarPlayAuto.seeCar(true);
            }
            if (stockFallbackOpen && !lastFrontCam && !demo
                    && (car.speedKmh() > CAMERA_OFF_KMH || car.gear == CarState.GEAR_P)) closeStockFallback();
            // fork guillaume-rbe, 23 Dec: an update he taps installs in any gear, not only in Park (the
            // panels are away for the few seconds the dash takes to restart)
            if (!demo) Updater.Status.gear(this, true);
            if (code == 9 && !demo) saveLights(data);
            if (staleRecovering) {                 // live data again after a stall
                staleRecovering = false;
                main.removeCallbacks(staleRetry);
                problem = null;
            }
        } catch (Throwable t) {
            android.util.Log.w("binnacle", "bad data for code " + code, t);
            return;
        } finally {
            // feed watchdog: any message, even one that fails to decode, shows the feed is alive.
            // Armed while the speed is above 0 outside Park (the timer checks again when it fires).
            if (!demo) {
                lastMessageMs = android.os.SystemClock.elapsedRealtime();
                main.removeCallbacks(stalled);
                if (car.speed > 0 && car.gear != CarState.GEAR_P) main.postDelayed(stalled, STALE_MS);
            }
        }
        if (code == 18) updateTheme(false);        // screen brightness: Auto theme follows the car's display
        for (Listener l : listeners) l.onCarChanged(code);
    }

    /**
     * The car renders for the current colour, or null while they load. Decoded once, off the UI
     * thread, and shared by all views; listeners get onCarChanged(-1) when they are ready.
     */
    public CarArt art() {
        final int colour = carColour();
        final int handIndex = (modelY() ? 2 : 0) + (leftHandDrive() ? 1 : 0);   // index into CarPacks.HANDS, as artSet()
        final int key = colour * 8 + handIndex;   // a colour, model or side change reloads
        // called several times per frame: the loaded set comes back without allocating (audit D9)
        if (art != null && artColour == key) return art;
        final String hand = CarPacks.HANDS[handIndex];
        fetchModelYPack(colour, hand);
        if (!artLoading) {
            artLoading = true;
            new Thread(new Runnable() {
                @Override public void run() {
                    CarArt a;
                    try {
                        a = CarArt.load(DashApp.this, colour, hand);
                    } catch (Throwable t) {
                        a = CarArt.NONE;
                    }
                    final CarArt loaded = a;
                    main.post(new Runnable() {
                        @Override public void run() {
                            art = loaded;
                            artColour = key;
                            artLoading = false;
                            for (Listener l : listeners) l.onCarChanged(-1);
                        }
                    });
                }
            }, "car-art").start();
        }
        return art;
    }

    /** Driving side (Car → Driving side): left-hand drive uses the lhd car renders. */
    public boolean leftHandDrive() { return lhd; }

    /**
     * Settings the views use on every frame, cached here (read in onCreate, refreshed on change) so
     * the draw loop never goes to SharedPreferences.
     */
    private volatile boolean lhd, modelY, rawOverlay;
    private volatile int colourPref = -1;              // -1 = Auto (what the car reports)
    private volatile String units = "auto";
    private volatile boolean tyreBar;
    private volatile int fullRangeKm = 410;

    private void readDrawPrefs() {
        lhd = "lhd".equals(prefs.getString("drive_side", "rhd"));
        modelY = "y".equals(prefs.getString("car_model", "3"));
        rawOverlay = prefs.getBoolean("raw_overlay", false);
        units = prefs.getString("units", "auto");
        tyreBar = "bar".equals(prefs.getString("tyre_unit", "bar"));
        int r;
        try {
            r = Integer.parseInt(prefs.getString("full_range_km", "410").trim());
        } catch (RuntimeException e) {
            r = 410;                                   // unreadable: the same as the default
        }
        fullRangeKm = r;
        String c = prefs.getString("car_colour", "auto");
        int v = -1;
        try {
            if (!"auto".equals(c)) v = Integer.parseInt(c);
        } catch (NumberFormatException ignored) {
            // unreadable: treat as Auto
        }
        colourPref = v;
    }

    /** Units setting (Car → Units): "auto", "metric" or "imperial". */
    public String units() { return units; }

    /** Tyre pressure in bar (Car → Tyre pressure), else psi. */
    public boolean tyreBar() { return tyreBar; }

    /** Car → Approximate range at 100%, in km (as stored). */
    public int fullRangeKm() { return fullRangeKm; }

    /** Show raw CAN values (Advanced). */
    public boolean rawOverlay() { return rawOverlay; }

    /**
     * The car's colour for the images (CarPacks.COLOURS index): Car → Car colour if picked by hand,
     * else what the car reports (carcolor, as the stock dash's vehicle colour setting gives it).
     */
    public int carColour() { return colourPref >= 0 ? colourPref : car.carColour; }

    /** Car model (first start, or Car → Car model): "3" (default) or "y". */
    public boolean modelY() { return modelY; }

    /** The render set for the model and driving side (CarPacks.HANDS): rhd, lhd, y-rhd or y-lhd. */
    public String artSet() { return (modelY() ? "y-" : "") + (leftHandDrive() ? "lhd" : "rhd"); }

    /** Model Y packs already tried this run ("hand/colour"), so a failed download isn't retried in a loop. */
    private final java.util.Set<String> packTried = new java.util.HashSet<>();

    /**
     * Only the dark grey right-hand drive Model Y is bundled, so choosing Model Y (the choice says
     * other colours download) fetches the pack for the car's colour and side from the project's
     * release once the car has reported its colour; until then, or if it fails, CarArt shows the
     * nearest it has. Tried once per run;
     * Apps & settings → Car → Car images retries by hand.
     */
    private void fetchModelYPack(int colour, final String hand) {
        if (!hand.startsWith("y-") || colour < 0 || colour >= CarPacks.COLOURS.length) return;
        final String c = CarPacks.COLOURS[colour];
        // called from art(), so on every frame: decide once per pack, then it's a set lookup (no
        // asset-folder scan). Recorded even when bundled or already downloaded, so Remove in Car
        // images doesn't trigger a fresh download.
        if (!packTried.add(hand + "/" + c)) return;
        if (CarPacks.bundled(this, hand, c) || CarPacks.downloaded(this, hand, c) || CarPacks.downloading(hand, c)) return;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok;
                try {
                    CarPacks.download(DashApp.this, hand, c, null);
                    ok = true;
                } catch (Exception e) {
                    ok = false;
                }
                final boolean got = ok;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (got) reloadArt();
                        notifyChanged(PACKS_CHANGED);
                    }
                });
            }
        }, "car-pack").start();
    }

    /** Forget the renders and load them again (e.g. the driving side changed). */
    public void reloadArt() {
        artColour = Integer.MIN_VALUE;
        art();
    }

    @Override public void onStatus(String p) {
        // A silent feed re-registers fine without sending anything, so "no car data" stays up until
        // live data actually arrives (onData), not just until the new registration succeeds.
        if (p == null && staleRecovering) {
            if (STALE_PROBLEM.equals(problem)) return;
            p = STALE_PROBLEM;                     // registered again after an error, still no data
        }
        problem = p;
        // Feed lost (service died, not found, refused, or silent): nothing on screen is current any
        // more, so clear it rather than keep showing the last speed / gear / indicators as live.
        if (p != null) {
            car.reset();
            Updater.Status.gear(this, false);   // no live gear: not known to be in Park
            // the code 9 values (lights, seatbelt, Autopilot, car colour, doors) only come when they
            // change, so after a CAN app restart they would read off until then: put back the last
            // known ones, as at start (audit D4). Indicators and warnings are never restored.
            if (!demo) restoreLights();
            main.removeCallbacks(stalled);
            // A camera open still waiting out the debounce is dropped: the flag behind it is no longer
            // known to be true. Otherwise lastFrontCam is kept, so when the feed returns with
            // frontcamstate false a camera that is already up still gets its close. Never close it
            // here: with the feed gone we can't know the car isn't in Reverse.
            if (cameraPending && cameraWanted) {
                main.removeCallbacks(cameraAction);
                cameraPending = false;
                lastFrontCam = false;          // it never opened, so a flag still up on return opens it then
            }
        }
        for (Listener l : listeners) l.onCarChanged(-1);
    }

    /** Values the dash saves for itself while running: not settings, so no re-read and redraw (audit D9). */
    private static final java.util.Set<String> RUNTIME_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "last_soc", "last_soc_time", POWER_ESTIMATED, "theme_last_light", TRIP, CHARGE, STRIP_OWN));

    @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (RUNTIME_KEYS.contains(key)) return;
        readDrawPrefs();
        if ("demo".equals(key) || (CanAppCheck.ALLOWED_KEY.equals(key) && !demo)) startFeed();
        if ("text_size".equals(key)) applyTextSize();
        if ("autopilot_rainbow".equals(key)) rainbowRoad = prefs.getBoolean(key, false);
        if ("theme".equals(key)) updateTheme(true);
        if (PhoneAlerts.KEY.equals(key)) updatePhoneAlerts();
        if ("drive_side".equals(key) || "car_model".equals(key) || "car_colour".equals(key)) reloadArt();
        for (Listener l : listeners) l.onCarChanged(-1);
    }

    /**
     * Re-does the stock launcher's forward-camera behaviour: open the camera when the car raises
     * frontcamstate (shift to Drive), ask the camera to close when it drops. Only when we are the
     * Home app, so it never doubles up with the stock launcher while we run as a normal app.
     */
    private void onFrontCam(boolean want) {
        if (want == lastFrontCam) return;
        lastFrontCam = want;
        if (demo) return;
        // the stock camera this Drive opened after the in-dash camera failed: the flag's drop closes it,
        // as on the stock-camera path (Codex)
        if (!want && stockFallbackOpen) { closeStockFallback(); return; }
        // another Home (the stock dash) opens the stock camera itself: it only has to be switched on
        if (!Launch.isDefaultHome(this)) { stockCameraFallback(); return; }
        // the in-dash camera (DashActivity) owns the flag when it is on. With another screen in front
        // (Settings, setup, CarPlay's or Android Auto's own screen) the dash can't see the flag, and
        // it drops again after a few seconds: bring the dash forward to open its camera (audit D1).
        if (prefs.getBoolean("dash_camera", false)) {
            if (dashCanShowCamera()) {
                if (want && !dashResumed) Launch.dashCamera(this);
                return;
            }
            // the dash can't show it (no camera permission, or can't come forward): the stock camera
            // screen opens instead, switched back on first if unit setup turned it off
            if (UnitSetup.stockCameraOff(this)) { stockCameraFallback(); return; }
        } else if (!prefs.getBoolean("auto_camera", false)) return;
        long since = SystemClock.elapsedRealtime() - lastCameraActionMs;
        long delay = since >= CAMERA_DEBOUNCE_MS ? 0 : CAMERA_DEBOUNCE_MS - since;
        cameraWanted = want;
        main.removeCallbacks(cameraAction);     // only the pending camera action, nothing else on main
        main.postDelayed(cameraAction, delay);
        cameraPending = true;
    }

    /**
     * The dash can show the camera itself on this Drive: it has the camera permission and is in
     * front, or may bring itself forward over another app.
     */
    private boolean dashCanShowCamera() {
        return cameraAllowed() && (dashResumed || Launch.canOpenOverApps(this));
    }

    /**
     * The in-dash camera failed (anything but another app taking the camera): in Drive, the stock
     * camera screen opens instead, switched back on first if unit setup turned it off. It stays on,
     * so the next Drive has a camera even if the dash's fails again; the in-dash camera is still
     * tried first then.
     */
    void dashCameraProblem(boolean otherApp, boolean auto) {
        // [auto]: the camera the Drive flag opened, which stays up after the flag drops until
        // CAMERA_OFF_KMH or Park (DashActivity.followFrontCam), so a failure then still needs one (Codex)
        if (otherApp || demo || !(lastFrontCam || auto)) return;
        stockFallbackOpen = true;
        // a close still waiting out the debounce (an earlier fallback's) must not close this one (Codex)
        if (cameraPending && !cameraWanted) { main.removeCallbacks(cameraAction); cameraPending = false; }
        if (UnitSetup.stockCameraOff(this)) restoreStockCamera(true);
        else Launch.camera(this);
    }

    /** Speed past which, or Park, the automatic camera closes (DashActivity, and the stock fallback). */
    static final int CAMERA_OFF_KMH = 15;

    /**
     * The stock camera screen is open in place of the failed in-dash one, so it gets the in-dash
     * camera's close: the Drive flag dropping, or once the flag is down, CAMERA_OFF_KMH or Park.
     */
    private boolean stockFallbackOpen;

    private void closeStockFallback() {
        stockFallbackOpen = false;
        long since = SystemClock.elapsedRealtime() - lastCameraActionMs;
        cameraWanted = false;
        main.removeCallbacks(cameraAction);
        main.postDelayed(cameraAction, since >= CAMERA_DEBOUNCE_MS ? 0 : CAMERA_DEBOUNCE_MS - since);
        cameraPending = true;
    }

    /** Android lets Binnacle use the camera (the in-dash camera needs it). */
    boolean cameraAllowed() {
        return android.os.Build.VERSION.SDK_INT < 23
                || checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Unit setup may have switched the stock camera screen off, and nothing else opens a camera on
     * Drive then. It may stay off only while the dash takes over (UnitSetup.dashTakesOverCamera:
     * camera in the dash on and allowed, Binnacle as Home, Display over other apps), and comes back
     * otherwise (audit #2b, 17 Nov audit #5). Checked at start, at each screen-on and Drive flag.
     */
    void stockCameraFallback() {
        if (demo || UnitSetup.dashTakesOverCamera(this) || !UnitSetup.stockCameraOff(this)) return;
        restoreStockCamera(false);
    }

    /**
     * Switches the stock camera screen back on (root, off the main thread); then opens it if the car
     * is in Drive, which a Drive flag that came while it was off couldn't (Codex). [anyway]: open it
     * even though the dash could show the camera (the dash's own camera just failed).
     */
    private void restoreStockCamera(final boolean anyway) {
        if (stockCameraRestoring) return;
        stockCameraRestoring = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = UnitSetup.restoreStockCamera(DashApp.this);
                main.post(new Runnable() {
                    @Override public void run() {
                        stockCameraRestoring = false;
                        if (!ok) {
                            android.util.Log.w("binnacle", "the dash can't show the camera and the stock camera is still off");
                            return;
                        }
                        if (demo) return;
                        if (anyway ? stockFallbackOpen : lastFrontCam && !UnitSetup.dashTakesOverCamera(DashApp.this)) Launch.camera(DashApp.this);
                    }
                });
            }
        }, "stock-camera").start();
    }

    /** Main thread only: a restore is running. */
    private boolean stockCameraRestoring;

    private boolean cameraWanted, cameraPending;
    private final Runnable cameraAction = new Runnable() {
        @Override public void run() {
            cameraPending = false;
            lastCameraActionMs = SystemClock.elapsedRealtime();
            if (cameraWanted) Launch.camera(DashApp.this); else Launch.closeCamera(DashApp.this);
        }
    };
}
