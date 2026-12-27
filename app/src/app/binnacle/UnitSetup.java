package app.binnacle;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.net.ConnectException;
import java.util.EnumMap;

/**
 * Unit setup (owner, 8 Nov): the changes the owner made by hand over adb, so that a new user who
 * only installs Binnacle gets the same unit. Each one is a pair of pinned LocalShell commands (on
 * and its undo), except BT_NAME, which goes through Android's own Bluetooth API (BluetoothName,
 * no shell, on and off are null), opt-in from setup's "Set up the unit" step or Settings → Unit, and listed
 * with its undo in docs/UNIT-CHANGES.md. Nothing here touches the car, the MCU or CAN.
 *
 * LocalShell needs the unit's ADB on 127.0.0.1:5555, which a fresh unit only has after the one
 * EngineerMode step (docs/ADB-GUIDE.md); {@link Status#reachable} says whether it answers.
 * Blocking calls: run them off the main thread.
 */
final class UnitSetup {
    private UnitSetup() {}

    static final String XCERTPLAY = "com.shilapi.xcertplay";
    private static final ComponentName STOCK_CAMERA = Launch.CAMERA;
    private static final ComponentName DIALER_INCALL =
            new ComponentName("com.android.dialer", "com.android.incallui.InCallServiceImpl");
    /** EngineerMode's main screen, the only launchable part of it (its Adb shell is behind it). */
    static final ComponentName ENGINEER_MODE =
            new ComponentName("com.sprd.engineermode", "com.sprd.engineermode.EngineerModeActivity");

    /**
     * Unit software (System version, ro.build.version.incremental) these changes were tested on.
     * Other A007 units run newer software (2024-01, issue #91) with a newer Bluetooth module, so
     * the changes that alter how the unit behaves are not part of setup's one button there; they
     * stay available as switches on the Unit page.
     */
    private static final String[] TESTED_SOFTWARE = {"202302282110"};

    /** The unit's software version, as the stock CarSetUp screen shows it (System version). */
    static String software() {
        return android.os.Build.VERSION.INCREMENTAL;
    }

    static boolean testedSoftware() {
        for (String t : TESTED_SOFTWARE) if (t.equals(software())) return true;
        return false;
    }

    enum Change {
        ADB_KEEP("Garder l'appareil déverrouillé après un redémarrage",
                LocalShell.Command.ADB_KEEP_ON, LocalShell.Command.ADB_KEEP_OFF, false, true),
        STOCK_TOASTS("Bloquer les messages de l'écran d'origine",
                LocalShell.Command.STOCK_TOASTS_OFF, LocalShell.Command.STOCK_TOASTS_ON, false, true),
        STOCK_CAMERA("Couper la caméra d'origine en plein écran",
                LocalShell.Command.STOCK_CAMERA_OFF, LocalShell.Command.STOCK_CAMERA_ON, false, false),
        GPS_DUMPS("Arrêter les fichiers d'erreur du GPS",
                LocalShell.Command.GPS_DUMPS_OFF, LocalShell.Command.GPS_DUMPS_ON, false, true),
        ANDROID_BT("Bluetooth Android pour CarPlay sans fil",
                LocalShell.Command.ANDROID_BT_ON, LocalShell.Command.ANDROID_BT_OFF, true, false),
        BT_VOLUME_FIX("Correction du volume Bluetooth de la voiture",
                LocalShell.Command.BT_VOLUME_FIX_ON, LocalShell.Command.BT_VOLUME_FIX_OFF, true, true),
        CARPLAY_CALLS("Appels CarPlay",
                LocalShell.Command.CARPLAY_CALLS_ON, LocalShell.Command.CARPLAY_CALLS_OFF, false, false),
        /**
         * Only Android Bluetooth: the stock module stops showing to phones (as "A007 ..." or the name
         * set in the stock car settings), so ZLink can't connect. Off again = Restore ZLink (owner, 3 Dec).
         */
        STOCK_BT("Couper le Bluetooth d'origine",
                LocalShell.Command.STOCK_BT_OFF, LocalShell.Command.STOCK_BT_ON, true, false),
        /**
         * Not a shell command: Android's own Bluetooth name, through BluetoothName (owner OK 2 Dec).
         * Binnacle's CarPlay follows it at its next session: "Batmobile" gives it the new names
         * (the car on the iPhone and its Wi-Fi), "A007" the old ones (owner, 3 Dec).
         */
        BT_NAME("Nommer l'écran Batmobile", null, null, false, true),
        /**
         * The unit's power manager lets CarPlay start in the background (the dash binds to it to
         * draw CarPlay and for auto-connect): its line in appPowerSaveConfig.xml (owner, 7 Dec; it
         * was a hand step, docs/COMPATIBILITY.md).
         */
        CARPLAY_BACKGROUND("Laisser CarPlay démarrer en arrière-plan",
                LocalShell.Command.CARPLAY_BACKGROUND_ON, LocalShell.Command.CARPLAY_BACKGROUND_OFF, true, false),
        /**
         * The same for the drive logger, so Apps → Advanced → Drive Logger app autostart works
         * (owner, 7 Dec). Turning that switch on or off sets this too ({@link #followLoggerAutostart}).
         */
        LOGGER_BACKGROUND("Laisser l'enregistreur démarrer tout seul",
                LocalShell.Command.LOGGER_BACKGROUND_ON, LocalShell.Command.LOGGER_BACKGROUND_OFF, true, false);

        final String title;
        final LocalShell.Command on, off;
        /** Takes effect only after the unit restarts. */
        final boolean needsRestart;
        /**
         * A plain Android setting, safe on any A007 software. The others change how the unit
         * behaves (Bluetooth, the camera, calls) and are recommended only on tested software.
         */
        final boolean anySoftware;
        /** Its commands use su 0, so it can only work on a unit with root (issue #90: some have none). */
        final boolean needsRoot;

        Change(String title, LocalShell.Command on, LocalShell.Command off, boolean needsRestart, boolean anySoftware) {
            this.title = title;
            this.on = on;
            this.off = off;
            this.needsRestart = needsRestart;
            this.anySoftware = anySoftware;
            this.needsRoot = on != null && (on.shell.contains("su 0") || off.shell.contains("su 0"));
        }

        /** Can't be changed on this unit: it needs root and the unit (which answered) has none. */
        boolean blocked(Status st) {
            return needsRoot && st.reachable && !st.root;
        }

        /** Not yet tried on this unit's software: offered as a switch, not in setup's one button. */
        boolean untested() {
            return !anySoftware && !testedSoftware();
        }

        /** Only offered where it makes sense: the CarPlay ones with Binnacle's CarPlay installed. */
        boolean applies(Context c) {
            switch (this) {
                case ANDROID_BT: case BT_VOLUME_FIX: case CARPLAY_CALLS: return installed(c, XCERTPLAY);
                // ZLink needs the stock module: offered only once Binnacle's CarPlay has shown CarPlay
                // on this unit (owner, 3 Dec), or while it is off, so it can be turned back on. It sets
                // the same property as ANDROID_BT (1 instead of 2), so it turns Android Bluetooth on as
                // well; setup's one button applies ANDROID_BT first, then this
                case STOCK_BT: return stockBtWasOff || (installed(c, XCERTPLAY) && carPlaySeen(c));   // undo even without xcertplay (Codex)
                // only once Android Bluetooth is on (ANDROID_BT, after a restart) and still has the
                // factory name (or ours): a name the owner chose by hand is left alone
                case BT_NAME: return installed(c, XCERTPLAY) && btNameOffered;
                case STOCK_CAMERA: return installed(c, Launch.CAMERA.getPackageName());
                case STOCK_TOASTS: return installed(c, Launch.STOCK_DASH.getPackageName());
                case CARPLAY_BACKGROUND: return installed(c, XCERTPLAY);
                // with the logger's autostart on only: that switch sets and clears it ({@link #followLoggerAutostart})
                case LOGGER_BACKGROUND: return installed(c, DashApp.LOGGER_PKG)
                        && DashApp.get(c).prefs().getBoolean(LOGGER_AUTOSTART_KEY, false);
                default: return true;
            }
        }

        /**
         * Part of setup's one button: not on a unit without root (it would only fail), and the
         * camera one only when the dash shows the camera itself.
         */
        boolean recommended(Context c, Status st) {
            if (!applies(c) || untested() || blocked(st)) return false;
            // only when Binnacle shows the camera instead: dash camera on, Binnacle is Home (Codex),
            // and the dash's camera has shown a picture on this unit at least once
            if (this == STOCK_CAMERA) return dashTakesOverCamera(c)
                    && DashApp.get(c).prefs().getBoolean(CameraPane.SEEN_KEY, false);
            return true;
        }
    }

    /** BluetoothName.applies() as of the last read(): it asks Android Bluetooth, which read() does off the main thread. */
    private static volatile boolean btNameOffered;

    /** STOCK_BT was on at the last read(), so its switch stays offered (to turn it back on). */
    private static volatile boolean stockBtWasOff;

    /** Set once Binnacle's CarPlay has streamed on this unit (DashActivity): it works here without ZLink. */
    static final String CARPLAY_SEEN_KEY = "carplay_seen";

    static boolean carPlaySeen(Context c) {
        return DashApp.get(c).prefs().getBoolean(CARPLAY_SEEN_KEY, false);
    }

    static void carPlayStreamed(Context c) {
        android.content.SharedPreferences p = DashApp.get(c).prefs();
        if (!p.getBoolean(CARPLAY_SEEN_KEY, false)) p.edit().putBoolean(CARPLAY_SEEN_KEY, true).apply();
    }

    /** What is in place now. */
    static final class Status {
        /** The unit's ADB answered on 127.0.0.1:5555 (false on a fresh unit). */
        boolean reachable;
        /** Why it couldn't be read, if reachable is false for another reason than a refused connection. */
        String problem;
        /** ADB answers but the rule keeping it off the Wi-Fi didn't go in (AdbFirewall.failed after this read's attempt). */
        boolean openToWifi;
        /** The unit's shell finds su, so the root changes can run (false on some units, issue #90). */
        boolean root;
        final EnumMap<Change, Boolean> on = new EnumMap<>(Change.class);

        boolean isOn(Change ch) { return Boolean.TRUE.equals(on.get(ch)); }
    }

    /** Reads every change's state: one shell command, plus Android's own package manager. */
    static Status read(Context c) {
        Status s = new Status();
        PackageManager pm = c.getPackageManager();
        s.on.put(Change.STOCK_CAMERA, disabled(pm, STOCK_CAMERA));
        btNameOffered = BluetoothName.applies();
        s.on.put(Change.BT_NAME, BluetoothName.isOn());
        s.on.put(Change.CARPLAY_CALLS, installed(c, XCERTPLAY)
                && pm.checkPermission("android.permission.CALL_PHONE", XCERTPLAY) == PackageManager.PERMISSION_GRANTED
                && disabled(pm, DIALER_INCALL));
        try {
            LocalShell.Command cmd = LocalShell.Command.UNIT_STATUS;
            String out = LocalShell.run(cmd);
            s.reachable = true;
            s.root = out.contains(" su=/");
            if (s.root) {
                // the unlock may be new (setup's EngineerMode step after the dash started, when the start-up
                // firewall found nothing to block): put the rule in place now, not at the next start
                // and wait for it, so the status below shows whether it worked (AdbFirewall.failed) (Codex)
                try {
                    AdbFirewall.apply(DashApp.get(c).prefs()).get(15, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // timed out or interrupted: the warning shows on the next read
                }
                s.openToWifi = AdbFirewall.failed;
            } else {
                // the firewall needs root: ADB answers on the Wi-Fi too, unless Network ADB says that is wanted
                s.openToWifi = !DashApp.get(c).prefs().getBoolean(AdbFirewall.KEY, AdbFirewall.DEFAULT);
            }
            s.on.put(Change.ADB_KEEP, out.contains("adb=5555"));
            s.on.put(Change.GPS_DUMPS, out.contains("dumps=0"));
            // 2: both radios; 1: Android Bluetooth only (STOCK_BT). Either way Android Bluetooth is on.
            boolean androidOnly = out.contains("bt=1 ");
            s.on.put(Change.ANDROID_BT, out.contains("bt=2 ") || androidOnly);
            s.on.put(Change.STOCK_BT, androidOnly);
            stockBtWasOff = androidOnly;
            s.on.put(Change.BT_VOLUME_FIX, out.contains("absvol=true"));
            s.on.put(Change.STOCK_TOASTS, out.contains("TOAST_WINDOW: ignore"));
            if (s.root) {
                // its own try: a failed read leaves only these two unknown (shown off), not the whole unit
                try {
                    cmd = LocalShell.Command.POWER_STATUS;
                    String listed = LocalShell.run(cmd);
                    s.on.put(Change.CARPLAY_BACKGROUND, listed.contains("name=\"" + XCERTPLAY + "\""));
                    s.on.put(Change.LOGGER_BACKGROUND, listed.contains("name=\"" + DashApp.LOGGER_PKG + "\""));
                } catch (Exception ignored) {
                    // left unknown
                }
            }
        } catch (ConnectException e) {
            s.reachable = false;
        } catch (Exception e) {
            s.reachable = false;
            s.problem = e.getMessage();
        }
        return s;
    }

    /**
     * Turns one change on or off (its undo). Throws with the shell's reply if it didn't work.
     * One at a time (Codex): the two background-start changes edit the same file through the same
     * temporary copy, so two switches tapped together must not run their edits at once.
     */
    static synchronized void set(Change ch, boolean wantOn) throws Exception {
        if (ch == Change.BT_NAME) { BluetoothName.set(wantOn); return; }
        // Android Bluetooth going off: put its factory name back first, while it can still be
        // changed (with the radio off the Bluetooth name row isn't shown, so it couldn't be undone)
        if (ch == Change.ANDROID_BT && !wantOn && BluetoothName.applies()) BluetoothName.set(false);
        LocalShell.Command cmd = wantOn ? ch.on : ch.off;
        LocalShell.run(cmd);
    }

    /** The drive logger's autostart switch (Apps → Advanced; DashActivity.startLogger). */
    static final String LOGGER_AUTOSTART_KEY = "logger_autostart";

    /**
     * The logger's autostart switch changed: let the logger start in the background too, or stop
     * that (owner, 7 Dec: the switch should be all it takes), as the switch is set now. True when the line changed, so the
     * unit needs a restart; false when it was already so. Throws if the unit can't be changed
     * (no unlocked ADB, no root, or the shell failed). Blocking.
     */
    static synchronized boolean followLoggerAutostart(Context c) throws Exception {
        // the switch as it is now: taps in quick succession run one after another, the last one wins
        boolean on = DashApp.get(c).prefs().getBoolean(LOGGER_AUTOSTART_KEY, false);
        if (!installed(c, DashApp.LOGGER_PKG)) return false;
        Status st = read(c);
        if (!st.reachable) throw new Exception(st.problem != null ? st.problem : "l'appareil n'est pas déverrouillé");
        if (!st.root) throw new Exception("nécessite l'accès root, absent sur cet appareil");
        if (st.isOn(Change.LOGGER_BACKGROUND) == on) return false;
        set(Change.LOGGER_BACKGROUND, on);
        return true;
    }

    /** Restarts the unit, a couple of seconds after it returns (only after the user confirmed). */
    static void restart() throws Exception {
        LocalShell.Command cmd = LocalShell.Command.RESTART;
        LocalShell.run(cmd);
    }

    /**
     * For Remove Binnacle: turns the stock Bluetooth module back on (Restore ZLink) if STOCK_BT
     * turned it off, and only then (on a unit without Android Bluetooth, the value 2 would turn
     * that on as well). No answer at all means ADB is off, so Binnacle never turned it off.
     * Throws if it is (or may still be) off afterwards.
     */
    static void restoreStockBt() throws Exception {
        String out;
        try {
            LocalShell.Command cmd = LocalShell.Command.UNIT_STATUS;
            out = LocalShell.run(cmd);
        } catch (ConnectException e) {
            return;
        }
        if (out.contains("bt=1 ")) set(Change.STOCK_BT, false);
    }

    /**
     * ADB is set to come back on after a restart (persist.adb.tcp.port 5555). For Remove Binnacle,
     * after turning that off failed: without root it can't be turned off, but it usually was never
     * on either. True also if this couldn't be read, to be safe.
     */
    static boolean adbKept() {
        try {
            LocalShell.Command cmd = LocalShell.Command.UNIT_STATUS;
            return LocalShell.run(cmd).contains("adb=5555");
        } catch (ConnectException e) {
            return false;                              // ADB off: nothing is kept on
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * The stock camera screen is switched off (STOCK_CAMERA is on). Only reads the component's state.
     * Nothing else opens a camera on Drive while it is off, so it must come back whenever the dash
     * stops showing the camera itself (audit #2).
     */
    static boolean stockCameraOff(Context c) {
        try {
            int s = c.getPackageManager().getComponentEnabledSetting(STOCK_CAMERA);
            return s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        } catch (RuntimeException e) {
            return false;                              // not on this unit
        }
    }

    /**
     * Switches the stock camera screen back on if it is off. Blocking: run it off the main thread.
     * True if it is on afterwards (or was never off), false if it stayed off.
     */
    static boolean restoreStockCamera(Context c) {
        if (!stockCameraOff(c)) return true;
        try {
            set(Change.STOCK_CAMERA, false);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The dash can open the camera on Drive in place of the stock camera screen: its camera is on and
     * allowed, Binnacle is the Home app, and it may bring itself forward over other apps. The stock
     * camera screen is only switched off while this holds (17 Nov audit #5).
     */
    static boolean dashTakesOverCamera(Context c) {
        DashApp app = DashApp.get(c);
        return app.prefs().getBoolean("dash_camera", false) && Launch.isDefaultHome(c)
                && Launch.canOpenOverApps(c) && app.cameraAllowed();
    }

    /** EngineerMode is on this unit (the one way to switch the unit's ADB on the first time). */
    static boolean hasEngineerMode(Context c) {
        Intent i = new Intent().setComponent(ENGINEER_MODE);
        ResolveInfo ri = c.getPackageManager().resolveActivity(i, 0);
        return ri != null;
    }

    private static boolean disabled(PackageManager pm, ComponentName cn) {
        try {
            return pm.getComponentEnabledSetting(cn) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Set once CarPlay holds the answer permission on a dash with CarPlay calls on: never added again. */
    private static final String ANSWER_ADDED = "carplay_answer_added";

    /**
     * CarPlay calls switched on before CarPlay could answer calls (owner OK 19 Dec: add it by
     * itself, once): CarPlay may then also answer calls, so a call answered on the iPhone is
     * answered in Telecom too and the firmware's in-call screen-off doesn't fire. Only on a dash
     * with every other part of CarPlay calls in place and a CarPlay that asks for it; never again
     * once it has been held (a revoke by hand stays). Slow: off the main thread.
     */
    static void addAnswerPermission(Context c) {
        android.content.SharedPreferences prefs = DashApp.get(c).prefs();
        if (prefs.getBoolean(ANSWER_ADDED, false) || !installed(c, XCERTPLAY)) return;
        PackageManager pm = c.getPackageManager();
        String answer = LocalShell.ANSWER_CALLS;
        if (pm.checkPermission(answer, XCERTPLAY) == PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean(ANSWER_ADDED, true).apply();
            return;
        }
        if (grantedIfAsked(pm, answer)                  // this CarPlay doesn't ask for it (yet)
                || pm.checkPermission("android.permission.CALL_PHONE", XCERTPLAY) != PackageManager.PERMISSION_GRANTED
                || !disabled(pm, DIALER_INCALL)) return;
        try {
            LocalShell.Command cmd = LocalShell.Command.CARPLAY_ANSWER;
            LocalShell.run(cmd);
            if (pm.checkPermission(answer, XCERTPLAY) == PackageManager.PERMISSION_GRANTED) {
                prefs.edit().putBoolean(ANSWER_ADDED, true).apply();
                android.util.Log.i("Binnacle", "CarPlay calls: CarPlay may now answer calls");
            }
        } catch (Exception e) {
            android.util.Log.w("Binnacle", "CarPlay calls: couldn't let CarPlay answer calls: " + e.getMessage());
        }
    }

    /** CarPlay holds the permission, or its version doesn't ask for it. */
    private static boolean grantedIfAsked(PackageManager pm, String permission) {
        if (permission == null) return true;
        if (pm.checkPermission(permission, XCERTPLAY) == PackageManager.PERMISSION_GRANTED) return true;
        try {
            String[] asked = pm.getPackageInfo(XCERTPLAY, PackageManager.GET_PERMISSIONS).requestedPermissions;
            return asked == null || !java.util.Arrays.asList(asked).contains(permission);
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
