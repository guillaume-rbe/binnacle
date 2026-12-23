package app.binnacle;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * The dash: left panel | centre window | right panel, in the mockup's 340 / 1240 / 340 proportions.
 * Steering wheel: scroll up/down moves the dock selection, right tilt (ENTER) opens it.
 */
public class DashActivity extends Activity implements DashApp.Listener, RightPanelView.DockListener {

    private static final int REQ_CAMERA = 2;
    private static final long FOCUS_TIMEOUT_MS = 8000;
    /** CarPlay drew in the dash and then stopped: how long it may take to come back before the dash shows again. */
    private static final long CARPLAY_LOST_MS = 30_000;

    private DashApp app;
    private LeftPanelView left;
    private CentreView centre;
    private AlertBanner banner;
    private CameraPane camera;
    /** CarPlay in the dash's own window (xcertplay's service), when xcertplay allows it. */
    private CarPlayLink carplayLink;
    private CarPlayPane carplay;
    /** CarPlay auto-connect at start and wake (off by default), behind the dash until it connects. */
    private CarPlayAuto carplayAuto;
    private static final int CARPLAY_OFF = 0, CARPLAY_CENTRE = 1, CARPLAY_FULL = 2;
    private int carplayMode = CARPLAY_OFF;
    private FrameLayout root;
    /** CarPlay behind the panels shows the map alone (CarPlayPane.setMapOnly) rather than all of CarPlay. */
    private boolean mapOnly;
    static final String MAP_KEY = "carplay_map";
    private FrameLayout centreFrame;
    /** The sizes last declared to xcertplay (behind the panels w, h, without them w, h, and the free area). */
    private int[] declaredSizes;
    /** Without the panels CarPlay is this much shorter: another size, so the iPhone knows no panel is there. */
    private static final int FULL_TRIM = 2;
    private boolean destroying;
    /** Theme the views were built in (Style.light at onCreate). */
    private boolean lightBuilt;
    private boolean lastFrontCam, askedCamera, permissionDialogOpen, resumed, manualCameraPending;
    private RightPanelView right;
    private int focus = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clearFocus = new Runnable() {
        @Override public void run() { setFocus(-1); }   // the dock times out: the wheel goes back to CarPlay
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        lightBuilt = Style.light;
        driveCamera = Launch.takeDriveCamera() && state == null;
        if (state != null && state.containsKey(KEY_THEME_CAMERA)) {
            themeCamera = state.getBoolean(KEY_THEME_CAMERA);
            themeCameraAuto = state.getBoolean(KEY_THEME_CAMERA_AUTO, true);
        }
        if (state != null) restoreCarplayMode = state.getInt(KEY_CARPLAY_MODE, CARPLAY_OFF);
        app = DashApp.get(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        left = new LeftPanelView(this, app);
        left.setOnShotTap(new Runnable() {
            @Override public void run() { if (app.prefs().getBoolean(Screenshot.KEY, false)) Screenshot.take(DashActivity.this, left); }
        });
        centre = new CentreView(this, app);
        right = new RightPanelView(this, app);
        right.setDockListener(this);
        SwipeCard.link(left.card, right.card);          // a page shows in one column at a time
        left.card.setPlayer(cardCarPlay);
        right.card.setPlayer(cardCarPlay);
        left.card.setOnPage(turnCheck);
        right.card.setOnPage(turnCheck);
        camera = new CameraPane(this, new CameraPane.Listener() {
            @Override public void onCameraProblem(String problem, boolean otherApp) {
                Toast.makeText(DashActivity.this, problem, Toast.LENGTH_LONG).show();
                DashApp.get(DashActivity.this).dashCameraProblem(otherApp, cameraAuto);
            }
            @Override public void onCameraState(boolean on) {
                if (right != null) right.setCameraOn(on);
                // the camera over CarPlay: the right card goes back to its own page (sensors)
                if (right != null) right.card.setCarPlayCentre(!on && carplayMode == CARPLAY_CENTRE);
                if (centre != null) centre.setCameraUp(on);
                panels();
                refreshTurn();      // no next-turn card over the camera
                // the Camera button keeps its highlight while the camera is up (no timeout), so OK
                // closes it again; once it closes, the highlight times out as usual
                if (focus == RightPanelView.DOCK_CAMERA) setFocus(focus);
            }
        });
        camera.setVisibility(View.GONE);
        carplayLink = new CarPlayLink(this, carplayListener);
        carplay = new CarPlayPane(this, carplayLink);
        carplayAuto = new CarPlayAuto(this, app.prefs(), carplayLink, new CarPlayAuto.Host() {
            @Override public void showConnectedCarPlay() {
                // only over the dash itself: another app in front (Settings, the stock camera) stays
                if (resumed && carplayMode == CARPLAY_OFF) showCarPlay(CARPLAY_CENTRE);
            }
        });
        carplay.setVisibility(View.GONE);
        carplay.setOnStatusTap(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int s = carplayLink.state();
                if (s == CarPlayLink.STATE_NEEDS_SETUP || s == CarPlayLink.STATE_PAUSED) carplayLink.openSettings();
                else carplayLink.start();
            }
        });
        carplay.setRounded(false);
        carplay.setMapListener(new CarPlayPane.MapListener() {
            @Override public void onMapTap() { setMapOnly(false); }
            @Override public void onNoMap() {
                setMapOnly(false);
                Toast.makeText(DashActivity.this, "Pas de carte seule envoyée par l'iPhone", Toast.LENGTH_LONG).show();
            }
        });
        // fork guillaume-rbe, 23 Dec: CarPlay (or the car's scene) fills the screen and the two glass
        // panels lie over its sides; the camera sits between them
        centreFrame = new FrameLayout(this) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                int w = r - l, h = b - t;
                float k = h / Style.DESIGN_H;
                centre.layout(0, 0, w, h);
                int ch = h - (carplayMode == CARPLAY_FULL ? FULL_TRIM : 0);
                carplay.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY));
                carplay.layout(0, 0, w, ch);
                int in = Math.round(448 * k), edge = Math.round(24 * k);
                camera.measure(View.MeasureSpec.makeMeasureSpec(w - 2 * in, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h - 2 * edge, View.MeasureSpec.EXACTLY));
                camera.layout(in, edge, w - in, h - edge);
                centre.attentionOverlay.layout(in - Math.round(14 * k), 0, w - in + Math.round(14 * k), h);
                banner.layout(0, 0, w, h);
                left.layout(edge, 0, edge + Math.round(LeftPanelView.W * k), h);
                right.layout(w - Math.round(RightPanelView.W * k), 0, w, h);
                noteCarPlaySizes();   // declared before CarPlay is first shown
            }
        };
        centreFrame.addView(centre);
        centreFrame.addView(carplay);      // below the camera: the camera covers CarPlay, its sound goes on
        centreFrame.addView(camera);
        // the red "pay attention" strip, above the camera (it only draws; touches go through)
        centreFrame.addView(centre.attentionOverlay);
        banner = new AlertBanner(this, app);
        // phone notifications and the next turn, over the dash and over the strip, which still shows either
        // side of the card and in the blue gutter (owner, 4 Dec); the banner never draws over the camera
        centreFrame.addView(banner);
        banner.setOnAlertTap(new Runnable() {           // a tapped notification brings up CarPlay to deal with it (owner, 4 Dec)
            @Override public void run() {
                if (carplayMode == CARPLAY_OFF && carplayLink.state() == CarPlayLink.STATE_STREAMING) showCarPlay(CARPLAY_CENTRE);
            }
        });
        centreFrame.addView(left);
        centreFrame.addView(right);
        root = new FrameLayout(this);
        root.setBackgroundColor(Style.BG);
        root.addView(centreFrame, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        restoreArrival(state);      // before the link: its first "no route" then leaves it up
        // no storage permission: the car renders are bundled (or in this app's own files dir)
        carplayLink.bind();     // false when xcertplay is missing or signed differently: its own screen then
        app.setCarPlayEnder(endCarPlay);   // Settings' End CarPlay card ends the session through this
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenOff, screen);
    }

    /**
     * The car "sleeping" only turns the dash's screen off; apps keep running. When it woke, CarPlay
     * was still in the centre and started at once, before the car's Bluetooth was back (owner,
     * 5 Nov). So when the screen goes off while parked, CarPlay ends and the dash goes back to its own view; on
     * wake CarPlay waits for a tap on CarPlay (the owner's choice), unless CarPlay auto-connect is
     * on (CarPlayAuto: fork guillaume-rbe, at once behind the dash; CarPlay itself waits for Bluetooth).
     */
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                if (app.wokeFromSleepDuringCall()) endForCarSleep();   // the car slept during a call
                carplayAuto.onScreenOn();
                return;
            }
            carElsewhere.reset();   // a wake gives Android its own 30 s to bring the car back
            // the car sleeps only when parked: a screen time-out behind another app while driving
            // (Android's 10 min, the dash keeps its own screen on) must not end CarPlay, nor an
            // auto-connect attempt (it keeps its 90 s limit and its show-on-connect)
            if (app.car.moving() || app.car.speedKmh() >= 1) return;
            // During a call this is the firmware's Telecom, not the car sleeping: it turns the
            // screen off 5 s after a call goes active, and CarPlay turns it straight back on
            // (CallScreenWake in carplay/). Ending CarPlay here dropped a call made in Park
            // (owner's car, 9 Dec). Decided now, not after a delay: the unit can suspend within a
            // second of the car's screen-off. If the car really slept, the next screen-on finds the
            // screen was off too long and ends CarPlay then (DashApp.wokeFromSleepDuringCall).
            if (StartupVolume.inCall(DashActivity.this)) {
                android.util.Log.i("binnacle", "screen off in Park during a call: CarPlay kept");
                return;
            }
            endForCarSleep();
        }
    };

    /** The car sleeps: CarPlay ends and the dash goes back to its own view (CarPlay waits for a tap, or auto-connect). */
    private void endForCarSleep() {
        carplayAuto.onScreenOff();   // CarPlay is ended just below
        if (carplayMode != CARPLAY_OFF) showCarPlay(CARPLAY_OFF);
        if (carplayLink.connected() && CarPlayLink.running(carplayLink.state())) carplayLink.disconnect();
    }

    @Override protected void onDestroy() {
        destroying = true;      // the unbind below is not xcertplay going away
        handler.removeCallbacks(carplayLost);
        handler.removeCallbacks(carElsewhereLook);
        handler.removeCallbacks(redrawCards);
        handler.removeCallbacks(arrivalEnd);
        carplayAuto.release();
        try { unregisterReceiver(screenOff); } catch (RuntimeException ignored) { }
        // closed for good (not recreated): nothing will hear CarPlay end, so scanning goes back on now
        if (!isChangingConfigurations()) WifiScans.forCarPlay(app.prefs(), false);
        app.clearCarPlayEnder(endCarPlay);
        carplay.release();      // xcertplay lets go of the surface while we are still bound
        carplayLink.unbind();   // the CarPlay session itself keeps running in xcertplay
        super.onDestroy();
    }

    // ---- CarPlay in the dash ----

    /**
     * End CarPlay, before Wi-Fi is cycled: xcertplay stops and stays stopped until CarPlay is
     * started again (the CarPlay button, its own screen, auto-connect at the next wake), and the
     * window closes so returning to the dash doesn't ask for a new session. Wi-Fi off and on
     * alone left xcertplay retrying the lost connection (owner, 13 Nov: it reconnected right after
     * End CarPlay).
     */
    private final Runnable endCarPlay = new Runnable() {
        @Override public void run() {
            carplayAuto.onScreenOff();   // ends a background auto-connect attempt, as at car sleep
            restoreCarplayMode = CARPLAY_OFF;   // a dash recreated meanwhile must not reopen it
            if (carplayMode != CARPLAY_OFF) showCarPlay(CARPLAY_OFF);
            if (carplayLink.connected()) { carplayLink.disconnect(); endWhenLinkedUntil = 0; }
            // link not up yet (dash just recreated): sent as soon as it is, unless that is long after
            else endWhenLinkedUntil = SystemClock.uptimeMillis() + END_WHEN_LINKED_MS;
        }
    };

    /** What CarPlay is playing, for the Now playing page of both swipe cards (null: nothing). */
    private void setNowPlaying(NowPlaying now) {
        pausedHere.heard(now == null ? null : now.playing, SystemClock.uptimeMillis());
        right.card.setNowPlaying(now);
        left.card.setNowPlaying(now);
        refreshTurn();      // music coming or going can move Navigation between the cards
    }

    /**
     * The iPhone's latest Now playing and whether CarPlay is connected. The iPhone sends Now playing
     * over Bluetooth as soon as that link opens, before it joins CarPlay's Wi-Fi, and keeps it up on
     * an attempt that never connects (owner, 4 Dec: the card showed music while CarPlay was still
     * connecting). So the card shows it only once CarPlay is connected, as the dock button's green.
     */
    private NowPlaying latestNowPlaying;
    private boolean carplayConnected;

    /**
     * While CarPlay is connected, a look every few seconds for the car's Bluetooth audio; a note
     * when the car has been on another device for a while (CarElsewhere; owner, 9 Dec: a call's
     * sound came out of the dash because the car had taken the iPhone directly). Reads only. Over
     * the outside temperature, or as a toast while CarPlay fills the screen and hides that panel.
     */
    static final String CAR_BT_SEEN = "car_bt_seen";
    private static final String CAR_ELSEWHERE = "Car isn't on CarPlay's Bluetooth";
    private final CarElsewhere carElsewhere = new CarElsewhere();
    private long lastCarLook = -1;
    private final Runnable carElsewhereLook = new Runnable() {
        @Override public void run() {
            if (!carplayConnected || destroying || !resumed) return;   // onResume starts it again
            long now = SystemClock.uptimeMillis();
            // a gap (the dash was behind another app): what happened meanwhile is unknown, so wait afresh
            if (lastCarLook >= 0 && now - lastCarLook > 2 * CarElsewhere.STEP_MS) carElsewhere.reset();
            lastCarLook = now;
            boolean carAudio = StartupVolume.carBluetoothAudio(DashActivity.this);
            if (carAudio != carAudioSeen) { carAudioSeen = carAudio; redrawCards.run(); }   // the play button
            android.content.SharedPreferences prefs = app.prefs();
            if (carAudio && !prefs.getBoolean(CAR_BT_SEEN, false)) prefs.edit().putBoolean(CAR_BT_SEEN, true).apply();
            android.os.PowerManager power = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            // the dash in front too: a note drawn under another app would count as seen
            boolean awake = (power == null || power.isInteractive()) && resumed;
            if (carElsewhere.step(now, true, awake, carAudio, prefs.getBoolean(CAR_BT_SEEN, false))) {
                android.util.Log.i("binnacle", "car's Bluetooth audio missing for "
                        + CarElsewhere.AFTER_MS / 1000 + " s with CarPlay connected: note shown");
                // a Wi-Fi join or question keeps the pill: then a toast, so the note is never lost
                if (right.getVisibility() != View.VISIBLE || !right.carNote(CAR_ELSEWHERE))
                    Toast.makeText(DashActivity.this, CAR_ELSEWHERE, Toast.LENGTH_LONG).show();
            }
            handler.postDelayed(this, CarElsewhere.STEP_MS);
        }
    };

    private void showNowPlaying() {
        setNowPlaying(carplayConnected ? latestNowPlaying : null);
    }

    private void forgetNowPlaying() {
        latestNowPlaying = null;
        showNowPlaying();
    }

    /** The route CarPlay last sent, or null: its next turn shows over the centre while CarPlay is hidden. */
    private Route latestRoute;

    /** The route for the battery line, both cards' Navigation page and the next-turn card (null: none). */
    private void setRoute(Route route) {
        handler.removeCallbacks(arrivalEnd);
        latestRoute = route;
        left.setRoute(route != null && route.arrived ? null : route);   // the battery line goes back at once
        right.card.setRoute(route);
        left.card.setRoute(route);
        refreshTurn();
    }

    /** When "Arrived" goes (uptime ms), for a theme recreation in between. */
    private long arrivalEndsAt;

    /** "Arrived" has been up its ARRIVED_HOLD_MS: the cards go back to what they showed before the route. */
    private final Runnable arrivalEnd = new Runnable() {
        @Override public void run() {
            if (latestRoute != null && latestRoute.arrived) setRoute(null);
        }
    };

    /**
     * CarPlay's link or picture went: its route is stale, but "Arrived" keeps its 10 s (CarPlay
     * doesn't send an arrival again after the link comes back).
     */
    private void dropRoute() {
        if (latestRoute == null || !latestRoute.arrived) setRoute(null);
    }

    /**
     * A route message from CarPlay. An arrival keeps the route's cards up as "Arrived" for
     * ARRIVED_HOLD_MS (owner, 12 Dec), and the "no route" that follows doesn't cut it short.
     */
    private void carPlayRoute(Route route, boolean arrived) {
        Route next = Route.next(latestRoute, route, arrived, System.currentTimeMillis());
        if (next == latestRoute) return;
        setRoute(next);
        if (next != null && next.arrived) {
            arrivalEndsAt = SystemClock.uptimeMillis() + Route.ARRIVED_HOLD_MS;
            handler.postDelayed(arrivalEnd, Route.ARRIVED_HOLD_MS);
        }
    }

    /** Whether this dash paused the music (a tap on Now playing), so a tap may play it again. */
    private final MediaTap.PausedHere pausedHere = new MediaTap.PausedHere();

    /**
     * Taps on either swipe card (MediaTap; owner, 13 Dec). Now playing: CarPlay's pause or play
     * media key through CarPlayLink's existing key call (ICarPlayEmbed sendKey, as the steering
     * wheel's media buttons use while CarPlay is on screen; no new call to xcertplay), also from
     * the left card while CarPlay is behind the dial. Play only after this dash's own pause with
     * the car's Bluetooth audio there: a pause from elsewhere may be the car switching to its own
     * music, which never hears CarPlay's again. Navigation: CarPlay in the centre, as a tapped
     * phone notification brings it up.
     */
    private final SwipeCard.Player cardCarPlay = new SwipeCard.Player() {
        @Override public boolean canPlay() {
            return carplayLink.state() == CarPlayLink.STATE_STREAMING;
        }

        @Override public boolean resumable(boolean playing, boolean drawing) {
            long now = SystemClock.uptimeMillis();
            // drawing: the car's Bluetooth audio as last looked at (no audio query per frame);
            // a tap looks again
            if (drawing) return pausedHere.resumable(playing, carAudioSeen, now);
            return pausedHere.resumable(playing, true, now) && StartupVolume.carBluetoothAudio(DashActivity.this);
        }

        @Override public void play() {
            if (mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)) pausedHere.played();
        }

        @Override public void pause() {
            if (!mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)) return;
            pausedHere.paused(SystemClock.uptimeMillis());
            carAudioSeen = StartupVolume.carBluetoothAudio(DashActivity.this);
            handler.removeCallbacks(redrawCards);
            handler.postDelayed(redrawCards, MediaTap.PausedHere.LIMIT_MS + 100);   // the play button goes
        }

        @Override public void next() { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); }

        @Override public void previous() { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); }

        @Override public boolean canOpen() {
            return resumed && carplayMode == CARPLAY_OFF && carplayLink.state() == CarPlayLink.STATE_STREAMING;
        }

        @Override public void open() {
            if (canOpen()) showCarPlay(CARPLAY_CENTRE);
        }
    };

    /** The car's Bluetooth audio at the last look (the pause tap, CarElsewhere's poll), for drawing. */
    private boolean carAudioSeen;

    private final Runnable redrawCards = new Runnable() {
        @Override public void run() {
            right.card.carPlayChanged();
            left.card.carPlayChanged();
        }
    };

    /** One press and release of a media key to CarPlay; true when CarPlay took it. */
    private boolean mediaKey(int code) {
        long t = SystemClock.uptimeMillis();
        if (!carplayLink.key(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))) return false;
        carplayLink.key(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
        return true;
    }

    /**
     * The next-turn card (owner, 3 Dec): only while CarPlay isn't on screen (it shows the turn
     * itself) and the camera isn't up, and with Display → Next turn on. Also checked after every
     * car update, which is how the switch turned on or off in Settings is noticed.
     */
    private void refreshTurn() {
        if (banner == null) return;
        boolean dashView = carplayMode == CARPLAY_OFF && !camera.isRunning();
        banner.setDashView(dashView);      // phone notifications too: only over the dash's own view
        app.holdPhoneAlerts(camera.isRunning());   // one that comes in under the camera shows after it
        boolean show = latestRoute != null && dashView && app.prefs().getBoolean(Route.NEXT_TURN_KEY, true)
                && !left.card.showsNavigation() && !right.card.showsNavigation();   // the card shows it already
        banner.setTurn(show ? latestRoute.turn : null);
    }

    /** A swipe card's page may have changed: the next-turn card shows only while neither has Navigation. */
    private final Runnable turnCheck = new Runnable() {
        @Override public void run() { refreshTurn(); }
    };

    /** End CarPlay tapped while the link was down: disconnect when it comes up before this (uptime ms). */
    private long endWhenLinkedUntil;
    private static final long END_WHEN_LINKED_MS = 30_000;

    private final CarPlayLink.Listener carplayListener = new CarPlayLink.Listener() {
        @Override public void onLinkChanged(boolean connected) {
            if (!connected) {
                carplayConnected = false;
                handler.removeCallbacks(carElsewhereLook);
                carElsewhere.reset();   // a later session starts its own wait
                forgetNowPlaying();
                dropRoute();
                right.setCarPlayStatus(RightPanelView.CARPLAY_NONE);
            }
            else XcertplayLocation.restore(getApplicationContext());     // after a reboot or an xcertplay update, before CarPlay starts
            if (connected) {
                declaredSizes = null;
                noteCarPlaySizes();     // before the surface goes over, so the session starts knowing both
                boolean ended = endWhenLinkedUntil != 0 && SystemClock.uptimeMillis() < endWhenLinkedUntil;
                endWhenLinkedUntil = 0;
                if (ended) carplayLink.disconnect();
                if (carplayMode == CARPLAY_OFF && restoreCarplayMode != CARPLAY_OFF) showCarPlay(restoreCarplayMode);
                restoreCarplayMode = CARPLAY_OFF;
                // a pane already on screen tried to hand over its surface before the link was up
                // (after a restart its surface already exists, so nothing else would resend it)
                if (carplayMode != CARPLAY_OFF) carplay.requestAttach();   // also asks for CarPlay
                carplayAuto.onLinkUp();         // the first link since the dash started counts as a start
                if (ended) carplayAuto.onScreenOff();   // and no "dash start" auto-connect after End CarPlay
            } else if (carplayMode != CARPLAY_OFF) {
                showCarPlay(CARPLAY_OFF);       // xcertplay went away; the dock opens its own screen now
            }
            // xcertplay went away (not just this screen closing, whose unbind also lands here):
            // no CarPlay without it, so scanning back on
            if (!connected && !destroying) WifiScans.forCarPlay(app.prefs(), false);
        }
        @Override public void onVideoLayout(int[] video) {
            carplay.setVideoLayout(video);
        }
        @Override public void onNowPlaying(NowPlaying now) {
            latestNowPlaying = now;
            showNowPlaying();
        }
        @Override public void onRoute(Route route, boolean arrived) {
            carPlayRoute(route, arrived);
        }
        @Override public void onPicture() {
            carplay.pictureShown();
        }
        @Override public void onCarPlayState(int state, String stage) {
            carplay.showState(state, stage);
            // the dock's CarPlay button pulses while CarPlay connects (also behind the dash, for
            // auto-connect) and turns green once the iPhone is connected (owner, 1 Dec). Settings
            // open (PAUSED) has ended the session until they close, so the button is plain then.
            boolean ready = state == CarPlayLink.STATE_STREAMING
                    || (state == CarPlayLink.STATE_CONNECTING && CarPlayStage.ready(stage));
            if (ready != carplayConnected) {
                carplayConnected = ready;
                showNowPlaying();
                handler.removeCallbacks(carElsewhereLook);
                carElsewhere.reset();   // each session starts its own wait
                if (ready && resumed) carElsewhereLook.run();   // stops itself once CarPlay is no longer connected
            }
            right.card.carPlayChanged();    // the paused page's play button needs a streaming session
            left.card.carPlayChanged();
            right.setCarPlayStatus(ready ? RightPanelView.CARPLAY_CONNECTED
                    : state == CarPlayLink.STATE_CONNECTING ? RightPanelView.CARPLAY_CONNECTING : RightPanelView.CARPLAY_NONE);
            watchCarPlayLost(state);
            carplayAuto.onCarPlayState(state);
            WifiScans.forCarPlay(app.prefs(), CarPlayLink.running(state));
        }
        @Override public void onHostUi() {
            // CarPlay's Binnacle tile: from full screen back to the dash with CarPlay in the centre;
            // from the centre, back to the dash's own centre view (CarPlay keeps running)
            showCarPlay(carplayMode == CARPLAY_FULL ? CARPLAY_CENTRE : CARPLAY_OFF);
        }
    };

    /**
     * The centre window's size (measured) and the whole screen: both are declared to xcertplay, so
     * switching between them needs no reconnect. Sent again whenever either changes.
     */
    private void noteCarPlaySizes() {
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0 || !carplayLink.connected()) return;
        boolean map = app.prefs().getBoolean(MAP_KEY, false);
        float k = h / Style.DESIGN_H;
        // CarPlay keeps its icon bar and cards in here; the left edge is where the glass takes the bar in
        int l = Math.round((24 + LeftPanelView.BAR_AREA) * k) & ~1, r = w - (Math.round(436 * k) & ~1);
        int[] sizes = {w, h, w, h - FULL_TRIM, l, r, map ? 1 : 0};
        if (java.util.Arrays.equals(sizes, declaredSizes)) return;
        declaredSizes = sizes;
        carplayLink.setSafeArea(w, h, l, 0, r, h, map);       // first: the sizes then reconnect once at most
        carplayLink.declareSizes(new int[]{w, h, w, h - FULL_TRIM});
    }

    /**
     * A CarPlay window that was drawing and then lost its session (the phone dropped it, or
     * xcertplay rebuilt a session that had stopped sending a picture) goes back to the dash if
     * CarPlay isn't drawing again within CARPLAY_LOST_MS, so a half-dropped session never leaves a
     * "Connecting" or black window up (car, 6 Nov: 15 minutes of black window, Now playing still
     * up). The dock's CarPlay button opens it again; xcertplay keeps reconnecting meanwhile.
     */
    private boolean carplayDrew;
    private final Runnable carplayLost = new Runnable() {
        @Override public void run() {
            if (carplayMode == CARPLAY_OFF) return;
            android.util.Log.i("binnacle", "CarPlay hasn't drawn for " + CARPLAY_LOST_MS / 1000 + " s; back to the dash");
            forgetNowPlaying();
            dropRoute();            // before the dash comes back, so no stale turn shows on it
            showCarPlay(CARPLAY_OFF);
        }
    };

    private void watchCarPlayLost(int state) {
        if (state == CarPlayLink.STATE_STREAMING) {
            carplayDrew = true;
            UnitSetup.carPlayStreamed(this);
            handler.removeCallbacks(carplayLost);
        } else if (carplayDrew && carplayMode != CARPLAY_OFF && state != CarPlayLink.STATE_PAUSED) {
            // once per loss: later states (connecting, failed) don't restart the wait
            carplayDrew = false;
            handler.postDelayed(carplayLost, CARPLAY_LOST_MS);
        } else if (state == CarPlayLink.STATE_PAUSED) {
            handler.removeCallbacks(carplayLost);   // xcertplay's settings are open: the user is there
        }
    }

    /** What the panels show of CarPlay: the glass round its icon bar, the dock's lit button, the clock. */
    private void panels() {
        if (left == null || right == null) return;
        boolean all = carplayMode == CARPLAY_CENTRE && !mapOnly && !camera.isRunning();
        left.setCarPlayBar(all);
        right.setCarPlayShown(all);
    }

    private void setMapOnly(boolean on) {
        if (on == mapOnly) return;
        mapOnly = on;
        carplay.setMapOnly(on);
        panels();
    }

    /** The dock's CarPlay button: all of CarPlay, then the map alone (when that is on, Display), then the car. */
    private void nextCarPlayView() {
        if (carplayMode != CARPLAY_CENTRE) showCarPlay(CARPLAY_CENTRE);
        else if (!mapOnly && carplayLink.hasPanels() && app.prefs().getBoolean(MAP_KEY, false)
                && carplayLink.state() == CarPlayLink.STATE_STREAMING) setMapOnly(true);
        else showCarPlay(CARPLAY_OFF);
    }

    private void showCarPlay(int mode) {
        if (mode == CARPLAY_FULL && camera.isRunning()) mode = CARPLAY_CENTRE;   // no full screen under the camera
        if (mode == carplayMode) return;
        // centre <-> full: hide the iPhone's blur and snap while it redraws at the new size
        if (mode != CARPLAY_OFF && carplayMode != CARPLAY_OFF) carplay.coverForResize();
        carplayMode = mode;
        wheelOnDock = false;                      // a newly shown CarPlay gets the wheel
        boolean full = mode == CARPLAY_FULL;
        left.setVisibility(full ? View.GONE : View.VISIBLE);
        right.setVisibility(full ? View.GONE : View.VISIBLE);
        carplay.setVisibility(mode == CARPLAY_OFF ? View.GONE : View.VISIBLE);
        centre.setCovered(mode != CARPLAY_OFF);   // the scene under CarPlay stops drawing (audit D9)
        right.card.setCarPlayCentre(mode == CARPLAY_CENTRE && !camera.isRunning());   // Now playing moves right
        if (mode != CARPLAY_CENTRE) setMapOnly(false);
        panels();
        centreFrame.requestLayout();
        refreshTurn();
        if (mode != CARPLAY_OFF) {
            carplayAuto.userTookOver();   // CarPlay is on screen now: a background attempt is not ours to end
            carplay.requestAttach();   // the new size, or a surface that already existed
            // reopened on a session that is already drawing: xcertplay sends no new state for it
            if (carplayLink.state() == CarPlayLink.STATE_STREAMING) carplayDrew = true;
        } else {
            setFocus(-1);
            handler.removeCallbacks(carplayLost);
            carplayDrew = false;
        }
    }

    /**
     * With CarPlay in the centre, the wheel is either CarPlay's (scroll, OK and media keys go to
     * the phone) or the dock's (scroll and OK pick a dash button). Left tilt (BACK) moves it
     * between them; full screen has no dock, so there BACK drops back to the centre window. OK on
     * the dock's CarPlay button (as a tap) hides CarPlay, which keeps running.
     */
    private boolean wheelOnDock;

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        // BACK is decided on its press: a press that closed the camera must not also step CarPlay
        // back on its release (the camera is gone by then)
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
                backForCarPlay = carplayMode != CARPLAY_OFF && !camera.isRunning();
            if (backForCarPlay) {
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    backForCarPlay = false;
                    if (event.isCanceled()) return true;
                    if (carplayMode == CARPLAY_FULL) showCarPlay(CARPLAY_CENTRE);
                    else if (wheelOnDock || focus >= 0) setFocus(-1);                   // wheel back to CarPlay
                    else { setFocus(RightPanelView.DOCK_PHONE); wheelOnDock = true; }   // wheel to the dock
                }
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        // Who gets a key is decided on its press and kept for its release, so a dock OK that hands
        // the wheel back can't send CarPlay a release without a press. While the dock has the wheel,
        // scroll and OK stay with the dash; media keys still go to CarPlay.
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            boolean toCarPlay = carplayMode != CARPLAY_OFF && !camera.isRunning() && !(wheelOnDock && isNavKey(code));
            keysToCarPlay.put(code, toCarPlay);
        }
        boolean toCarPlay = keysToCarPlay.get(code, false);
        if (event.getAction() == KeyEvent.ACTION_UP) keysToCarPlay.put(code, false);   // this press is over
        if (toCarPlay && carplayLink.key(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    /** Per key code: whether its current press went to CarPlay. */
    private final android.util.SparseBooleanArray keysToCarPlay = new android.util.SparseBooleanArray();

    private static boolean isNavKey(int code) {
        return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    /** The current BACK press belongs to CarPlay (decided on its key-down). */
    private boolean backForCarPlay;

    /**
     * First start: the setup wizard (SetupActivity), until it has been finished or skipped once.
     * Checked on every resume: picking Binnacle in Android's Home list brings the dash (a singleTask
     * Home activity) to the front over the wizard, which then carries on from where it was.
     */
    private void firstStartQuestions() {
        // not while driving: the wizard closes itself when the car drives off and comes back in Park (audit D2)
        if (!SetupActivity.done(app.prefs()) && DriveWatch.parked(app.car)) SetupActivity.start(this);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        permissionDialogOpen = false;
        if (code == REQ_CAMERA) {
            boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            boolean manual = manualCameraPending;
            manualCameraPending = false;
            if (granted && (manual || app.car.frontCamRequest)) { startDashCamera(); cameraAuto = !manual; }
            if (!granted && dashCamera()) {
                // no camera in the dash: Drive opens the stock camera screen instead (audit #2b)
                Toast.makeText(this, "Camera not allowed: the stock camera opens on Drive", Toast.LENGTH_LONG).show();
                app.stockCameraFallback();
            }
            return;
        }
    }

    /**
     * The drive logger (separate app app.binnacle.logger, capture/) is force-stopped with every
     * car sleep; the dash comes back as Home, so it restarts the logger's service each time it
     * starts. Does nothing if the logger isn't installed. Receive-only like the dash.
     */
    private void startLogger() {
        if (!app.prefs().getBoolean("logger_autostart", false)) return;   // opt-in only (Advanced -> Drive logger)
        try {
            android.content.Intent i = new android.content.Intent().setComponent(
                    new android.content.ComponentName("app.binnacle.logger", "app.binnacle.logger.CaptureService"));
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (RuntimeException e) {
            android.util.Log.i("binnacle", "drive logger not started: " + e.getMessage());
        }
    }

    @Override protected void onStart() {
        super.onStart();
        startLogger();
        app.checkLogger();                  // the logger badge is always current when the dash shows
        app.startCompass();                 // no-op once running; picks up a location grant made since
        // the theme changed while we were stopped (e.g. set in Apps & settings): rebuild in it
        if (lightBuilt != Style.light) { recreate(); return; }
        android.content.IntentFilter f = new android.content.IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED");
        f.addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION);
        f.addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION);
        registerReceiver(netReceiver, f);              // sticky AP state arrives at once
        updateNet();
        app.addListener(this);
        onCarChanged(-1);
    }

    /** Brought forward by DashApp because the car shifted into Drive behind another screen (audit D1). */
    private boolean driveCamera;

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Launch.takeDriveCamera()) driveCamera = true;   // never read from the intent's extras
    }

    @Override protected void onResume() {
        super.onResume();
        noteCarPlaySizes();     // back from Settings: the map-only switch may have changed
        firstStartQuestions();
        resumed = true;
        app.setDashResumed(true);
        handler.removeCallbacks(carElsewhereLook);
        // the car on the dash's Bluetooth now: noted even before a CarPlay session sees it
        if (!app.prefs().getBoolean(CAR_BT_SEEN, false) && StartupVolume.carBluetoothAudio(this))
            app.prefs().edit().putBoolean(CAR_BT_SEEN, true).apply();
        if (carplayConnected) carElsewhereLook.run();   // the looks stop while the dash is behind another app
        boolean drive = driveCamera && !app.isDemo();
        driveCamera = false;
        carplayLink.retry();    // a bind refused at boot (power manager not ready yet) connects now
        // a pause setting changed in Settings applies on return (once xcertplay has said where it is)
        if (carplayLink.connected()) WifiScans.forCarPlay(app.prefs(), CarPlayLink.running(carplayLink.state()));
        lastFrontCam = app.car.frontCamRequest;     // seed the edge detector with the current state
        if (!dashCamera()) return;
        // demo data never opens the real camera (audit D3)
        boolean flag = (lastFrontCam || drive) && !app.isDemo();
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            // ask once per screen session; a denial must not re-prompt on every resume
            if (!askedCamera && !permissionDialogOpen) {
                askedCamera = true;
                permissionDialogOpen = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            }
        } else if (themeCamera != null ? themeCamera : flag) {
            startDashCamera();
            cameraAuto = themeCamera == null || themeCameraAuto;   // a restored dock-opened camera stays manual
        }
        themeCamera = null;
    }

    /** Camera open/closed as it was before a theme recreation, so the palette change keeps the user's view. */
    private Boolean themeCamera;
    private boolean cameraWasRunning, themeCameraAuto;
    private static final String KEY_THEME_CAMERA_AUTO = "theme_camera_auto";
    private static final String KEY_THEME_CAMERA = "theme_camera";
    private static final String KEY_CARPLAY_MODE = "carplay_mode";
    /** CarPlay shown before a theme recreation; shown again once the link is back. */
    private int restoreCarplayMode = CARPLAY_OFF;

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(KEY_THEME_CAMERA, cameraWasRunning);
        out.putBoolean(KEY_THEME_CAMERA_AUTO, cameraAuto);
        out.putInt(KEY_CARPLAY_MODE, carplayMode);
        if (latestRoute != null && latestRoute.arrived) {
            out.putString(KEY_ARRIVED_TO, latestRoute.destination);
            out.putLong(KEY_ARRIVED_AT, latestRoute.arriveMs);
            out.putLong(KEY_ARRIVED_UNTIL, arrivalEndsAt);
        }
    }

    private static final String KEY_ARRIVED_TO = "arrived_to", KEY_ARRIVED_AT = "arrived_at",
            KEY_ARRIVED_UNTIL = "arrived_until";

    /**
     * "Arrived" up when the theme changed: the new dash shows it for the rest of its time (CarPlay
     * doesn't send an arrival again).
     */
    private void restoreArrival(Bundle state) {
        if (state == null || !state.containsKey(KEY_ARRIVED_UNTIL)) return;
        long left = state.getLong(KEY_ARRIVED_UNTIL) - SystemClock.uptimeMillis();
        if (left <= 0 || left > Route.ARRIVED_HOLD_MS) return;
        setRoute(Route.arrival(state.getString(KEY_ARRIVED_TO), state.getLong(KEY_ARRIVED_AT)));
        arrivalEndsAt = state.getLong(KEY_ARRIVED_UNTIL);
        handler.postDelayed(arrivalEnd, left);
    }

    /** The in-dash camera closes itself above this speed (the owner, 29 Oct), or with the Camera button. */
    private static final int CAMERA_OFF_KMH = DashApp.CAMERA_OFF_KMH;
    /** Opened by the car's flag (closes itself); false when opened from the dock (stays until closed). */
    private boolean cameraAuto;
    private int lastGear = CarState.GEAR_UNKNOWN;

    /**
     * Open the in-dash camera when the car raises its forward-camera flag (shift to Drive). The
     * car drops the flag again after a few seconds; the camera stays up until the car passes
     * CAMERA_OFF_KMH, goes back to Park, or the Camera button closes it (in-car feedback: the
     * stock timeout was too short).
     */
    private void followFrontCam() {
        boolean req = app.car.frontCamRequest;
        if (req != lastFrontCam) {
            lastFrontCam = req;
            // only the flag's own opening is automatic: a camera already opened from the dock stays manual
            if (req && dashCamera() && resumed && !app.isDemo() && !camera.isRunning()) { startDashCamera(); cameraAuto = true; }
        }
        // Park closes it on the change into Park, not on the gear value: code 16 can arrive before the
        // code 11 that leaves Park, and a stale P must not close the camera the flag just opened
        int gear = app.car.gear;
        boolean intoPark = gear == CarState.GEAR_P && lastGear != CarState.GEAR_P && lastGear != CarState.GEAR_UNKNOWN;
        // a feed blip (gear unknown) keeps the last known gear, so D, blip, P still closes the camera
        if (gear != CarState.GEAR_UNKNOWN) lastGear = gear;
        if (cameraAuto && camera.isRunning() && (app.car.speedKmh() > CAMERA_OFF_KMH || intoPark)) camera.stop();
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(carElsewhereLook);   // the wait carries on at resume: a camera or a dialog doesn't restart it
        app.setDashResumed(false);             // paused: feed updates must not reopen the camera; onResume reconciles
        cameraWasRunning = camera.isRunning();   // onSaveInstanceState runs after this (API 28+)
        camera.stop();               // never hold the camera while another app (or stock frontcam) is in front
        super.onPause();
    }

    /** Experimental in-dash camera (Dash settings), off by default. */
    private boolean dashCamera() {
        return app.prefs().getBoolean("dash_camera", false);
    }

    private void startDashCamera() {
        // the camera goes in the centre window: over full-screen CarPlay it was stretched to the
        // screen's width with CarPlay showing below it (car, 5 Nov), so CarPlay steps back first
        if (carplayMode == CARPLAY_FULL) showCarPlay(CARPLAY_CENTRE);
        camera.start(30);   // the camera's own rate (TVI 1080p30); FramePacer evens it out on the 56 Hz panel
    }

    /**
     * Home Wi-Fi or CarPlay's hotspot, for the right panel's network icon. The single Wi-Fi radio is
     * either joined to a network (station) or serving CarPlay's access point (WIFI_AP_STATE 13).
     */
    private final android.content.BroadcastReceiver netReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) {
            if ("android.net.wifi.WIFI_AP_STATE_CHANGED".equals(i.getAction())) apOn = i.getIntExtra("wifi_state", 0) == 13;
            updateNet();
        }
    };
    private boolean apOn;

    /** The network icon's last state (RightPanelView.NET_*). */
    private int netMode = RightPanelView.NET_NONE;

    private void updateNet() {
        int mode = RightPanelView.NET_NONE;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (apOn) mode = RightPanelView.NET_HOTSPOT;
            else if (ni != null && ni.isConnected() && ni.getType() == android.net.ConnectivityManager.TYPE_WIFI) mode = RightPanelView.NET_WIFI;
        } catch (RuntimeException ignored) {
        }
        netMode = mode;
        right.setNet(mode);
    }

    /**
     * Network icon tapped: offer the other mode (start CarPlay, or end it and rejoin home Wi-Fi).
     * With xcertplay the dash stays on home Wi-Fi, so there is nothing to offer unless ZLink's
     * hotspot is somehow up (the owner, 1 Nov: no ZLink steps from this icon).
     */
    /** Holding the CarPlay button: CarPlay full screen (held again there: back to the window). */
    @Override public void onDockHold(int index) {
        if (index != RightPanelView.DOCK_PHONE || !carplayLink.connected()) { onDock(index); return; }   // as a tap
        wheelOnDock = false;
        setFocus(-1);
        showCarPlay(carplayMode == CARPLAY_FULL ? CARPLAY_CENTRE : CARPLAY_FULL);
    }

    /** The Wi-Fi icon's messages show beside it on the dash (owner, 8 Nov: a tap gave no sign it did anything). */
    private final WifiScans.Note netNote = new WifiScans.Note() {
        @Override public void show(String text, boolean busy) { right.netNote(text, busy); }
    };

    @Override public void onNetIcon() {
        // a tap while it looks for home Wi-Fi dismisses it (owner, 10 Nov: no way back from a stray
        // tap): a rejoin not yet run is skipped; Wi-Fi already restarted just carries on quietly
        if (right.netBusy()) {
            WifiScans.cancelRejoin();
            right.netClear();
            return;
        }
        final boolean hotspot = apOn;
        if (!hotspot && Launch.hasXcertplay(this)) {
            // xcertplay keeps the dash on home Wi-Fi; off it (scanning paused, out of range), the
            // icon rejoins the saved network (WifiScans)
            if (netMode == RightPanelView.NET_WIFI) { right.netNote("On home Wi-Fi", false); return; }
            boolean running = carplayLink.connected() && CarPlayLink.running(carplayLink.state());
            if (running && WifiScans.pausedForCarPlay(app.prefs())) {
                // scanning is paused for CarPlay: join home Wi-Fi alongside it, after a warning
                // (owner, 4 Dec: he almost never wants CarPlay ended here, and the two work together;
                // End CarPlay stays in Settings -> Display)
                BinnacleDialog.show(this, "Connect to home Wi-Fi?", "CarPlay audio may be affected while the dash is on another Wi-Fi network.",
                        new String[]{"Cancel", "Connect"}, true, new BinnacleDialog.Choice() {
                            @Override public void chosen(int index) {
                                if (index != 1) return;
                                WifiScans.rejoin(DashActivity.this, app.prefs(), true, true, netNote);
                            }
                        });
                return;
            }
            // one tap asks, a second within a few seconds joins (owner, 10 Nov)
            if (!right.netAsking()) { right.netAsk("Join home Wi-Fi?"); return; }
            WifiScans.rejoin(this, app.prefs(), running, netNote);
            return;
        }
        BinnacleDialog.show(this, hotspot ? "On CarPlay's hotspot" : "On home Wi-Fi",
                hotspot ? "End CarPlay and switch back to home Wi-Fi?" : "Start CarPlay? The dash leaves home Wi-Fi while CarPlay is on.",
                new String[]{"Cancel", hotspot ? "Switch to Wi-Fi" : "Start CarPlay"}, true, new BinnacleDialog.Choice() {
                    @Override public void chosen(int index) {
                        if (index != 1) return;
                        if (!hotspot) { Launch.phone(DashActivity.this); return; }
                        endCarPlay.run();      // or xcertplay reconnects once Wi-Fi is back
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String msg;
                                boolean ok = false;
                                try { LocalShell.Command cmd = LocalShell.Command.END_CARPLAY; LocalShell.run(cmd); msg = "Looking for home Wi-Fi…"; ok = true; }
                                catch (Exception e) { msg = "Couldn't switch: " + e.getMessage(); }
                                final String shown = msg;
                                final boolean busy = ok;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() { right.netNote(shown, busy); }
                                });
                            }
                        }, "local-shell").start();
                    }
                });
    }

    @Override protected void onStop() {
        try { unregisterReceiver(netReceiver); } catch (RuntimeException ignored) { }
        app.removeListener(this);
        handler.removeCallbacks(clearFocus);
        super.onStop();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) centre.trimMemory();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override public void onCarChanged(int code) {
        if (code == DashApp.THEME_CHANGED) { recreate(); return; }   // every view rebuilds its paints in the new colours
        if (code == DashApp.STRIP_CHANGED) {   // up to 10 a second: only the view that has the speed
            left.invalidate();
            return;
        }
        refreshTurn();
        switch (code) {
            case 10:
                followFrontCam();                  // speed: close the camera once past CAMERA_OFF_KMH
                left.invalidate();
                centre.invalidate();
                right.invalidate();                // speed decides the sensors / tyres card
                break;
            case 11:
                followFrontCam();                  // gear: close the camera in Park
                banner.invalidate();               // the message text shows only in Park
                left.invalidate();
                centre.invalidate();
                right.invalidate();
                break;
            case 12:                            // tyres: either card can show them
                left.invalidate();
                right.invalidate();
                break;
            case 15:                            // doors: the centre car animates them and shows the badge
            case 16:
                followFrontCam();
                centre.invalidate();
                break;
            case 3: case 4:                    // parking sensors: centre arcs and either card's sensor page
                left.invalidate();
                centre.invalidate();
                right.invalidate();
                break;
            case 2:
            case DashApp.HEADING_CHANGED:      // GPS compass, top right of the centre window
                centre.invalidate();
                break;
            case DashApp.PHONE_ALERT_CHANGED:  // phone notification banner over the centre
                banner.invalidate();
                break;
            case DashApp.LOGGER_CHANGED:       // logger badge (centre) and eye (beside the Wi-Fi icon)
                centre.invalidate();
                right.invalidate();
                break;
            default:
                followFrontCam();                  // e.g. a feed reset clears the flag
                left.invalidate();
                centre.invalidate();
                right.invalidate();
        }
    }

    @Override public void onDock(int index) {
        wheelOnDock = false;
        setFocus(-1);
        switch (index) {
            case RightPanelView.DOCK_PHONE:
                // a tap shows CarPlay in the centre window and hides it again (it keeps running:
                // music, calls); from full screen, back to the window. Holding it goes full screen
                // (the owner, 30 Nov: hiding was the hidden one). xcertplay's own screen (or ZLink)
                // when the dash can't draw it.
                if (carplayLink.connected()) nextCarPlayView();
                else Launch.phone(this);
                break;
            case RightPanelView.DOCK_CAMERA:
                if (dashCamera()) {
                    if (camera.isRunning()) camera.stop();
                    else if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        permissionDialogOpen = true;   // an explicit tap may ask again
                        manualCameraPending = true;    // and opens the camera once granted
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
                    } else { startDashCamera(); cameraAuto = false; }
                }
                else Launch.camera(this);
                break;
            case RightPanelView.DOCK_APPS: Launch.apps(this); break;
        }
    }

    private void setFocus(int i) {
        focus = i;
        if (i < 0) wheelOnDock = false;      // no highlight: the wheel is CarPlay's again (when it is shown)
        right.setFocusIndex(i);
        handler.removeCallbacks(clearFocus);
        if (i >= 0 && !(i == RightPanelView.DOCK_CAMERA && camera.isRunning()))
            handler.postDelayed(clearFocus, FOCUS_TIMEOUT_MS);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                setFocus(focus < 0 ? 0 : (focus + 1) % RightPanelView.DOCK_COUNT);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_LEFT:
                setFocus(focus <= 0 ? RightPanelView.DOCK_COUNT - 1 : focus - 1);
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (focus == RightPanelView.DOCK_CAMERA) {
                    // the camera opens or closes and the highlight stays, so OK again undoes it
                    boolean dock = wheelOnDock;
                    onDock(focus);
                    setFocus(RightPanelView.DOCK_CAMERA);
                    wheelOnDock = dock;
                } else if (focus >= 0) onDock(focus); else setFocus(0);   // OK on CarPlay in the centre: full screen
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (focus >= 0) { setFocus(-1); return true; }
                if (camera.isRunning()) { camera.stop(); return true; }
                // As the Home app there is nothing behind us; swallow BACK instead of finishing.
                if (Launch.isDefaultHome(this)) return true;
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public void onBackPressed() {
        if (Launch.isDefaultHome(this)) return;
        super.onBackPressed();
    }
}
