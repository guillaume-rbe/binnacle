package app.binnacle;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Keep Bluetooth on while the car sleeps (owner OK 9 Dec 2026). When the car sleeps, the unit's
 * car service turns airplane mode on and the dash's Android Bluetooth off, and only turns it back
 * on once the car wakes. A Tesla that woke first then took the owner's iPhone, its second device,
 * and kept it (car, 9 Dec: CarPlay music and a call went the wrong way). With this switch on, when
 * Android Bluetooth goes off with the car's sleep, the dash turns it back on as the screen goes off
 * (again AFTER_MS later if it is off again), at most TRIES times per sleep, so it is there when the
 * car looks for it.
 *
 * Only Android's own turn-Bluetooth-on call, the same one the car service makes at wake: never
 * turns Bluetooth off, restarts it, pairs, unpairs or connects; leaves airplane mode, Wi-Fi and the
 * stock Bluetooth module alone; nothing reaches the car or the MCU. Only for an off that comes
 * with the car's sleep: within WITH_SLEEP_MS of airplane mode going on, with the screen already
 * off, or with the screen going off within SCREEN_AFTER_MS while Bluetooth is still off (on this
 * unit the screen goes off with the car's sleep). The try comes only once the screen is off. An off
 * by hand is left alone, unless the screen goes off within SCREEN_AFTER_MS of it (owner's choice,
 * 12 Dec). Only with Binnacle's CarPlay installed. Off by default; the Unit tab's
 * switch turns it off again; listed in docs/UNIT-CHANGES.md. The third Bluetooth exception after
 * BluetoothName and PhoneAlerts, pinned in both guards (test_guards.sh has cases).
 */
final class BluetoothKeepOn {
    private BluetoothKeepOn() {}

    static final String KEY = "bt_keep_on";
    static final boolean DEFAULT = false;
    /** Wait before another try when Bluetooth is off again after one (the first try is at once). */
    static final long AFTER_MS = 5_000;
    /** Tries per sleep (reset at screen-on): never a fight with something that keeps turning it off. */
    static final int TRIES = 3;

    private static final String TAG = "binnacle";

    /**
     * What it saw and did, kept in its own small preferences file (owner OK 11 Dec: on 11 Dec it
     * never turned Bluetooth back on during a 30-minute stop, and the dash's 64 KiB log had lost
     * why by the time the car was home). Only Bluetooth/screen/airplane states and its own steps:
     * no device names or addresses. Only while the switch is on. The last TRACE_LINES lines; read with
     * `su 0 cat /data/data/<package>/shared_prefs/keep_bluetooth_trace.xml`.
     * Each line has the wall clock (it jumps at wake on this unit) and both Android clocks:
     * uptime stops while the unit is suspended, elapsed does not, so a gap between them is a sleep.
     */
    static final String TRACE_PREFS = "keep_bluetooth_trace";
    private static final String TRACE_KEY = "trace";
    static final int TRACE_LINES = 80;

    /** Writes the trace off the main thread, in order, so a slow flash never delays a try. */
    private static final java.util.concurrent.ExecutorService TRACE =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    static void trace(Context context, String what) {
        final Context app = context.getApplicationContext();
        // only with the switch on: with it off, what is kept goes (so switching it off clears it)
        if (!android.preference.PreferenceManager.getDefaultSharedPreferences(app).getBoolean(KEY, DEFAULT)) {
            clearTrace(app);
            return;
        }
        // stamped now, written later
        final String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                + " e=" + SystemClock.elapsedRealtime() / 1000 + " u=" + SystemClock.uptimeMillis() / 1000 + " " + what;
        TRACE.execute(new Runnable() {
            @Override public void run() {
                SharedPreferences p = app.getSharedPreferences(TRACE_PREFS, Context.MODE_PRIVATE);
                String old = p.getString(TRACE_KEY, "");
                String[] lines = old.isEmpty() ? new String[0] : old.split("\n");
                StringBuilder b = new StringBuilder();
                for (int i = Math.max(0, lines.length - (TRACE_LINES - 1)); i < lines.length; i++) b.append(lines[i]).append('\n');
                b.append(line);
                p.edit().putString(TRACE_KEY, b.toString()).commit();   // on disk before the unit may suspend
            }
        });
    }

    /** Empties the trace (switch off, or Reset in Advanced). */
    static void clearTrace(Context context) {
        final Context app = context.getApplicationContext();
        TRACE.execute(new Runnable() {
            @Override public void run() {
                SharedPreferences p = app.getSharedPreferences(TRACE_PREFS, Context.MODE_PRIVATE);
                if (p.contains(TRACE_KEY)) p.edit().clear().commit();
            }
        });
    }

    /** Android's adapter state in words. */
    private static String words(int state) {
        switch (state) {
            case BluetoothAdapter.STATE_OFF: return "off";
            case BluetoothAdapter.STATE_ON: return "on";
            case 11: return "turning-on";    // BluetoothAdapter.STATE_TURNING_ON (pinned constants only)
            case 13: return "turning-off";   // BluetoothAdapter.STATE_TURNING_OFF
            default: return String.valueOf(state);
        }
    }

    /** One line of the state a try sees, for the trace. */
    private static String state(Context context, SharedPreferences prefs, PowerManager power, int[] tries) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        return "switch=" + prefs.getBoolean(KEY, DEFAULT)
                + " screen=" + (power == null ? "?" : power.isInteractive() ? "on" : "off")
                + " carplay=" + UnitSetup.installed(context, UnitSetup.XCERTPLAY)
                + " bt=" + (a == null ? "none" : words(a.getState()))
                + " tries=" + tries[0] + "/" + TRIES;
    }

    /** The one place Bluetooth is turned on: only with the switch on, the screen off and tries left. */
    private static void turnOn(Context context, SharedPreferences prefs, PowerManager power, int[] tries) {
        if (!prefs.getBoolean(KEY, DEFAULT)) return;
        if (power == null || power.isInteractive()) return;   // only while the car sleeps
        if (!UnitSetup.installed(context, UnitSetup.XCERTPLAY)) return;   // only for Binnacle's CarPlay's Bluetooth
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || a.isEnabled() || tries[0] >= TRIES) return;
        if (a.getState() != BluetoothAdapter.STATE_OFF) return;   // already turning on (or off): look again later
        tries[0]++;
        boolean asked = a.enable();
        tries[1] = asked ? 1 : 0;   // accepted: the stack is turning on, so no second try for this off
        Log.i(TAG, "keep Bluetooth on: turned back on while the car sleeps (" + tries[0] + " of " + TRIES + (asked ? ")" : ", refused)"));
        trace(context, "enable() " + (asked ? "accepted" : "refused") + " (" + tries[0] + " of " + TRIES + ")");
    }

    /**
     * How soon after airplane mode goes on a Bluetooth off counts as the car going to sleep (the
     * car service turns airplane mode on, then Bluetooth off, at each sleep, maybe before the
     * screen goes off). An off by hand, with airplane mode left alone, is never undone.
     */
    static final long WITH_SLEEP_MS = 10_000;
    /** And the screen going off at most this long after that off. */
    static final long SCREEN_AFTER_MS = 60_000;
    /** A start this soon after boot doesn't count Bluetooth being off: the stack is still coming up. */
    static final long BOOT_SETTLE_MS = 120_000;

    /** Called once from DashApp.onCreate. */
    static void start(final Context context, final SharedPreferences prefs) {
        final Handler main = new Handler(Looper.getMainLooper());
        final PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        // held from the arm until Bluetooth is on (or the hold times out): with the screen off the
        // unit may suspend, and a try or a half-done turn-on would then wait for the wake (when the
        // car service turns Bluetooth on anyway). On 12 Dec the unit slept within a second anyway.
        final PowerManager.WakeLock awake = power == null ? null
                : power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "binnacle:keep-bluetooth-on");
        if (awake != null) awake.setReferenceCounted(false);   // one hold, however often it is armed
        final int[] tries = {0, 0};   // tries this sleep; whether the last one was accepted
        final long[] airplaneOn = {-1};
        final boolean[] sleepOff = {false};   // Bluetooth went off with the car's sleep, since the last on
        final long[] offAt = {-1};
        final int[] looks = {0};   // looks again since the arm: a try spends none while Bluetooth is turning off
        final Runnable turnOn = new Runnable() {
            @Override public void run() {
                boolean held = awake != null && awake.isHeld();
                turnOn(context, prefs, power, tries);
                trace(context, "tried: " + state(context, prefs, power, tries) + " awake=" + held);
                // refused (or not tried yet, still turning off): look again while tries are left
                // (no second off would come), at most TRIES looks per arm (a stuck turning-off spends
                // no try, so the looks bound it)
                BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
                int s = a == null ? -1 : a.getState();
                if ((s == BluetoothAdapter.STATE_OFF || s == BluetoothAdapter.STATE_TURNING_OFF) && tries[1] == 0 && tries[0] < TRIES
                        && looks[0]++ < TRIES
                        && power != null && !power.isInteractive() && prefs.getBoolean(KEY, DEFAULT)
                        && UnitSetup.installed(context, UnitSetup.XCERTPLAY)) {
                    if (awake != null) awake.acquire(AFTER_MS + 5_000);
                    main.postDelayed(this, AFTER_MS);
                    trace(context, "still off: next try in " + AFTER_MS / 1000 + " s");
                    return;
                }
                // accepted: the hold stays until "bt on" below (or its timeout), so the turn-on can finish
                if (tries[1] == 0 && awake != null && awake.isHeld()) awake.release();
            }
        };
        final Runnable arm = new Runnable() {
            @Override public void run() {
                if (!prefs.getBoolean(KEY, DEFAULT) || tries[0] >= TRIES) { trace(context, "not armed: tries used up (" + tries[0] + "/" + TRIES + ")"); return; }
                if (power == null || power.isInteractive()) { trace(context, "not armed yet: screen on"); return; }   // the screen-off below arms it then
                main.removeCallbacks(turnOn);
                tries[1] = 0;
                looks[0] = 0;
                if (awake != null) awake.acquire(AFTER_MS + 5_000);   // released once on, or times out
                // the first try of a sleep at once (owner OK 12 Dec): the unit sleeps within about a
                // second of the screen going off, wake lock or not (12 Dec 17:22 trace: armed, then no
                // try until the wake); Bluetooth is already off by then (the car service turns it off
                // before the screen). An off after a try waits AFTER_MS, so the car service's sleep
                // step can finish rather than three tries going in a second.
                long wait = tries[0] == 0 ? 0 : AFTER_MS;
                main.postDelayed(turnOn, wait);
                trace(context, "armed: try " + (wait == 0 ? "now" : "in " + wait / 1000 + " s")
                        + ", awake=" + (awake != null && awake.isHeld()));
            }
        };
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        context.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                long now = SystemClock.elapsedRealtime();
                String action = i.getAction();
                if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    trace(context, "screen on: " + state(context, prefs, power, tries));
                    tries[0] = 0;
                    sleepOff[0] = false;
                    main.removeCallbacks(turnOn);
                    if (awake != null && awake.isHeld()) awake.release();
                    return;
                }
                if (Intent.ACTION_AIRPLANE_MODE_CHANGED.equals(action)) {
                    airplaneOn[0] = i.getBooleanExtra("state", false) ? now : -1;
                    trace(context, "airplane " + (airplaneOn[0] >= 0 ? "on" : "off"));
                    return;
                }
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    // an off seen with the screen on, still off as the screen goes within the minute:
                    // the car going to sleep (owner, 12 Dec). The car service turns airplane mode on
                    // with that off, but its broadcast can come late or not at all (12 Dec trace: no
                    // "airplane on" before or after), and only the car service turns this screen off
                    BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
                    if (!sleepOff[0] && offAt[0] >= 0 && now - offAt[0] <= SCREEN_AFTER_MS
                            && a != null && a.getState() == BluetoothAdapter.STATE_OFF) {
                        sleepOff[0] = true;
                    }
                    trace(context, "screen off: bt off with sleep=" + sleepOff[0]
                            + (offAt[0] < 0 ? "" : ", " + (now - offAt[0]) / 1000 + " s after bt off"));
                    // Bluetooth went off with the sleep just before the screen (a minute at most: an
                    // airplane mode turned on by hand long before is not the car sleeping)
                    if (sleepOff[0] && now - offAt[0] <= SCREEN_AFTER_MS) arm.run();
                    return;
                }
                int state = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                if (state == BluetoothAdapter.STATE_ON) {
                    sleepOff[0] = false;
                    offAt[0] = -1;
                    if (awake != null && awake.isHeld()) awake.release();   // the try's turn-on finished
                    trace(context, "bt on");
                    return;
                }
                if (state != BluetoothAdapter.STATE_OFF) return;
                offAt[0] = now;
                // the car going to sleep: airplane mode just went on, or the screen is already off
                // (nobody can turn Bluetooth off by hand then)
                boolean screenOff = power != null && !power.isInteractive();
                sleepOff[0] = screenOff || (airplaneOn[0] >= 0 && now - airplaneOn[0] <= WITH_SLEEP_MS);
                trace(context, "bt off: screen " + (screenOff ? "off" : "on")
                        + (airplaneOn[0] < 0 ? ", airplane off" : ", airplane on " + (now - airplaneOn[0]) / 1000 + " s ago")
                        + ", with sleep=" + sleepOff[0]);
                if (sleepOff[0]) arm.run();
            }
        }, filter, null, main);
        // switched off: the trace goes at once (not only at the next Bluetooth or screen change)
        switchWatch = new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
                if (KEY.equals(key) && !p.getBoolean(KEY, DEFAULT)) clearTrace(context);
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(switchWatch);
        // Binnacle is started afresh at each car sleep, sometimes just after Bluetooth went off
        // (12 Dec trace: "started: ... bt=off" with no "bt off" to follow): count that as an off
        // seen now, so the screen going off within the minute arms it as above, or arm it at once
        // if the screen is already off. Not in the first minutes after a boot, while the stack
        // is still coming up. (As with the screen-off rule, an off by hand stays alone unless
        // Binnacle restarts and the screen goes off within a minute: owner's choice, 12 Dec.)
        BluetoothAdapter atStart = BluetoothAdapter.getDefaultAdapter();
        long started = SystemClock.elapsedRealtime();
        boolean offAtStart = started > BOOT_SETTLE_MS && atStart != null
                && atStart.getState() == BluetoothAdapter.STATE_OFF;
        if (offAtStart) offAt[0] = started;
        trace(context, "started: " + state(context, prefs, power, tries)
                + (offAtStart ? ", counted as a bt off now" : ""));
        if (offAtStart && power != null && !power.isInteractive()) {
            sleepOff[0] = true;
            arm.run();
        }
    }

    /** Held here: preferences keep only a weak reference to their listeners. */
    private static SharedPreferences.OnSharedPreferenceChangeListener switchWatch;
}
