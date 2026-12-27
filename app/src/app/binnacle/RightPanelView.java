package app.binnacle;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Right panel: outside temp, battery % with estimated range, tyre pressures, odometer
 * and the app dock (CarPlay via xcertplay or ZLink, camera, apps). Drawn in 340x720 design pixels (mockup's .side.r).
 * The dock is navigable with the steering wheel via {@link #setFocusIndex}.
 */
public class RightPanelView extends View {

    interface DockListener {
        void onDock(int index);
        /** The small network icon was tapped. */
        void onNetIcon();
        /** A dock button held (~0.6 s): CarPlay's makes CarPlay full screen. */
        void onDockHold(int index);
    }

    /**
     * The middle button: Ruban LED (fork guillaume-rbe, 27 Dec), or the camera as before when this is
     * true. Everything behind the camera button is kept; the one that is away has an index no tap gives.
     */
    private static final boolean CAMERA_IN_DOCK = false;
    static final int DOCK_PHONE = 0, DOCK_CAMERA = CAMERA_IN_DOCK ? 1 : -2, DOCK_STRIP = CAMERA_IN_DOCK ? -3 : 1, DOCK_APPS = 2, DOCK_COUNT = 3;
    private static final String[] DOCK_LABELS = {"CarPlay", CAMERA_IN_DOCK ? "Caméra" : "Ruban LED", "Applis"};
    /** The panel's inner margins and the dock's place, in this view's design px (the view starts at 1496 of 1920). */
    static final float A = 36, B = 364, W = 424;
    private static final float DOCK_TOP = 566, DOCK_BOTTOM = 660, HEAD_Y = 86;
    /** From the swipe card's own frame (SwipeCard.X0.., CARD_TOP..) to its place in the panel. */
    private static final float CARD_DX = A - SwipeCard.X0, CARD_DY = 146 - SwipeCard.CARD_TOP;

    private final DashApp app;
    private final CarState car;
    private DockListener dockListener;
    private int focus = -1, pressed = -1;

    private final Paint line = Style.fill(Style.LINE);
    private final Paint tile = Style.fill(Style.PANEL);
    private final Paint noteFill = Style.fill(Style.PANEL);
    private final Paint lbl = Style.label(Style.T_LABEL);
    private final Paint big = Style.text(Style.DISPLAY, Style.T_BATTERY, Style.FG, Paint.Align.LEFT);
    private final Paint mid = Style.text(Style.DISPLAY, Style.T_TEMP, Style.FG, Paint.Align.LEFT);
    private final Paint small = Style.text(Style.BODY, Style.T_SMALL, Style.MUTED, Paint.Align.LEFT);
    private final Paint pctP = Style.text(Style.DISPLAY, Style.T_PCT, Style.FG, Paint.Align.LEFT);
    private final Paint fill = Style.fill(Style.GOOD);
    private final Paint dockBg = Style.fill(Style.PANEL2);
    private final Paint focusEdge = Style.stroke(Style.ACCENT, 3);
    private final Paint dockText = Style.text(Style.BODY_BOLD, Style.T_DOCK, Style.FG, Paint.Align.CENTER);
    private final Path path = new Path();
    private final RectF r = new RectF(), icon = new RectF();
    private final Paint ink = Style.fill(0xff04121c);
    /** The CarPlay icon: an open ring (round ends) and a play triangle with softened corners. */
    private final Paint inkRing = Style.stroke(0xff04121c, 3f);

    public RightPanelView(Context c, DashApp app) {
        super(c);
        this.app = app;
        this.car = app.car;
        card = new SwipeCard(this, app, PIN_KEY);
    }

    /** The widget in the middle: trip, music, sensors, car, charge or LED strip. */
    final SwipeCard card;
    /** Its pinned page (v4: the pages of 1.1.3; an older pin meant another page). */
    private static final String PIN_KEY = "card_pinned_v4";

    void setDockListener(DockListener l) { dockListener = l; }

    void setFocusIndex(int i) {
        focus = i;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float s = getHeight() / Style.DESIGN_H;
        c.save();
        c.scale(s, s);
        float alert = glass.alert(car);
        if (alert > 0) postInvalidateOnAnimation();
        glass.draw(c, 0, alert, W);

        // the time and the outside temperature; CarPlay's own bar has the time while it is up
        Style.size(head, 34);
        head.setColor(Style.FG);
        String temp = Units.temperature(app, car.outsideTemp);
        if (carplayShown) {
            Style.size(soft, 24);
            c.drawText("Extérieur", A, 95, soft);
        } else {
            now.setTime(System.currentTimeMillis());
            c.drawText(clock.format(now), A, 98, head);
            postInvalidateDelayed(60_000 - System.currentTimeMillis() % 60_000);
        }
        c.drawText(temp, B - head.measureText(temp), 98, head);
        netIconX = (A + B) / 2 + 14;
        drawNetIcon(c, netIconX, HEAD_Y);
        drawLoggerEye(c, netIconX - 42, HEAD_Y);
        drawNetNote(c);
        c.drawRect(A, 138, B, 139.5f, hair);

        c.save();
        c.translate(CARD_DX, CARD_DY);
        card.draw(c);
        c.restore();

        c.drawRect(A, 484, B, 485.5f, hair);
        drawDrive(c);
        drawDock(c);
        c.restore();
    }

    private final GlassPanel glass = new GlassPanel(0, 400);
    private final Paint hair = Style.fill(Style.light ? 0x1f000000 : 0x1fffffff);
    private final Paint head = Style.text(Style.BODY_BOLD, 34, Style.FG, Paint.Align.LEFT);
    private final Paint soft = Style.text(Style.BODY, 22, GlassPanel.soft(), Paint.Align.LEFT);
    private final java.util.Date now = new java.util.Date();
    private final java.text.SimpleDateFormat clock = new java.text.SimpleDateFormat("HH:mm", Locale.FRANCE);

    /**
     * One line over the dock, to go with the widget above it: the battery this trip has used, or the
     * odometer for the parked car, the pace of a charge, the LED strip's night. (The consumption until
     * 1.1.2: the owner's car gives no usable power, so it showed nothing.)
     */
    private void drawDrive(Canvas c) {
        String label = "Batterie utilisée", value, unit = " %";
        switch (card.shown()) {
            case SwipeCard.PAGE_CAR:
                label = "Kilométrage";
                value = car.odometer < 0 ? "--" : NumberFormat.getIntegerInstance(Locale.FRANCE).format(Units.odometer(app, car.odometer));
                unit = " " + Units.distLabel(app);
                break;
            case SwipeCard.PAGE_CHARGE:
                float pace = app.charge().perHour(System.currentTimeMillis());
                label = "Rythme";
                value = Float.isNaN(pace) ? "--" : "≈ " + Math.round(pace);
                unit = " % par h";
                break;
            case SwipeCard.PAGE_STRIP:
                StripControls s = app.stripControls();
                label = s.nightText();
                value = s.nightMode() ? String.valueOf(s.nightPct()) : "non";
                if (!s.nightMode()) unit = "";
                break;
            default:
                int used = app.trip().used();
                value = used < 0 ? "--" : String.valueOf(used);
        }
        Style.size(soft, 22);
        c.drawText(label, A, 536, soft);
        Style.size(mid, 32);
        float u = soft.measureText(unit);
        c.drawText(unit, B - u, 536, soft);
        c.drawText(value, B - u - mid.measureText(value), 536, mid);
    }

    /** Network: 0 none, 1 home Wi-Fi, 2 hotspot (CarPlay's access point). */
    static final int NET_NONE = 0, NET_WIFI = 1, NET_HOTSPOT = 2;
    private int net = NET_NONE;
    private float netIconX = -1;
    private final Paint netPaint = Style.stroke(Style.MUTED, 2.5f), netDot = Style.fill(Style.MUTED);

    void setNet(int mode) {
        if (mode == net) return;
        net = mode;
        if (mode == NET_WIFI && netBusy) netNote("Wi-Fi maison connecté", false);
        invalidate();
    }

    /**
     * What a tap on the Wi-Fi icon is doing, shown in a pill beside it (owner, 8 Nov: with only a
     * toast there was no sign the tap had done anything). A busy note (joining) lights the icon and
     * stays until home Wi-Fi joins or NOTE_BUSY_MS passes; any other note shows for NOTE_MS. A join
     * that times out says so (owner, 10 Nov: a tap away from home showed "Joining home Wi-Fi…" on
     * the motorway, with nothing after it to say there was no home Wi-Fi to join).
     */
    private static final long NOTE_MS = 4000, NOTE_BUSY_MS = 20_000;
    private String netNote;
    private boolean netBusy, netPressed, netAsking;
    private final Runnable clearNetNote = new Runnable() {
        @Override public void run() {
            if (netBusy) { netNote("Wi-Fi maison hors de portée", false); return; }
            netNote = null;
            netAsking = false;
            invalidate();
        }
    };

    /**
     * A question for a second tap, e.g. "Join home Wi-Fi?" (owner, 10 Nov: one stray tap started a
     * join with no way back). It goes after NOTE_MS, and the tap is forgotten with it.
     */
    void netAsk(String text) {
        netNote(text, false);
        netAsking = true;
    }

    /** The question is showing: this tap answers it. */
    boolean netAsking() { return netAsking && netNote != null; }

    /** Takes the note away now. */
    void netClear() {
        removeCallbacks(clearNetNote);
        netNote = null;
        netBusy = netAsking = false;
        invalidate();
    }

    /** A join is under way: this tap cancels it. */
    boolean netBusy() { return netBusy && netNote != null; }

    void netNote(String text, boolean busy) {
        // the join can finish before the shell command reports back: already on Wi-Fi, so say so
        // (a tap while on Wi-Fi never starts a join, so a busy note here is always a late one)
        if (busy && net == NET_WIFI) { text = "Wi-Fi maison connecté"; busy = false; }
        netNote = text;
        netBusy = busy;
        netAsking = false;
        removeCallbacks(clearNetNote);
        postDelayed(clearNetNote, busy ? NOTE_BUSY_MS : NOTE_MS);
        invalidate();
    }

    /**
     * A note about the car in the same pill (owner, 9 Dec: say when the car's Bluetooth is on
     * another phone; "Car isn't on CarPlay's Bluetooth"), for CAR_NOTE_MS. A Wi-Fi join or question showing keeps its place.
     */
    private static final long CAR_NOTE_MS = 10_000;

    /** False when a Wi-Fi note has the pill: the caller says it another way. */
    boolean carNote(String text) {
        if (netNote != null) return false;   // a Wi-Fi note is up: its own few seconds first
        netNote = text;
        netBusy = netAsking = false;
        removeCallbacks(clearNetNote);
        postDelayed(clearNetNote, CAR_NOTE_MS);
        invalidate();
        return true;
    }

    private void drawNetNote(Canvas c) {
        if (netNote == null) return;
        // over the outside temperature for a few seconds: the row has no other free space
        r.set(A - 8, 58, B + 8, 114);
        // no outline (owner, 10 Nov: the blue border was too much): the tile, a touch of the
        // accent while it asks or looks
        noteFill.setColor(netBusy || netAsking ? CentreView.lerpColor(Style.PANEL2, Style.ACCENT, 0.14f) : Style.PANEL2);
        c.drawRoundRect(r, 12, 12, noteFill);
        Style.size(lbl, Style.T_LABEL);
        lbl.setTextAlign(Paint.Align.LEFT);
        lbl.setColor(netBusy ? Style.ACCENT : Style.FG);
        Style.fit(lbl, netNote, r.width() - 28);
        c.drawText(netNote, A + 6, 92, lbl);
        lbl.setColor(Style.MUTED);
    }

    /** Wi-Fi fan, or a hotspot (dot with rings), or a dim fan when neither; tap for the switch prompt. */
    private final Paint eyeLine = Style.stroke(Style.WARN, 2.5f), eyeFill = Style.fill(Style.WARN);
    private final Path eyePath = new Path();

    /**
     * An eye beside the Wi-Fi icon whenever a drive logger is installed: amber while installed,
     * red while it records or if the old location-recording logger is present (the owner, 31 Oct:
     * it must never run unnoticed). Nothing is drawn when no logger is installed.
     */
    private void drawLoggerEye(Canvas c, float cx, float cy) {
        if (!app.loggerInstalled() && !app.oldLoggerInstalled()) return;
        int col = app.loggerRecording() || app.oldLoggerInstalled() ? Style.BAD : Style.WARN;
        eyeLine.setColor(col);
        eyeFill.setColor(col);
        eyePath.reset();
        eyePath.moveTo(cx - 15, cy);
        eyePath.quadTo(cx, cy - 15, cx + 15, cy);
        eyePath.quadTo(cx, cy + 15, cx - 15, cy);
        eyePath.close();
        c.drawPath(eyePath, eyeLine);
        c.drawCircle(cx, cy, 4.5f, eyeFill);
    }

    private void drawNetIcon(Canvas c, float cx, float cy) {
        if (netPressed) {   // the finger is on it
            netDot.setColor(Style.LINE);
            c.drawCircle(cx, cy, 24, netDot);
        }
        int col = netBusy ? Style.ACCENT : net == NET_NONE ? Style.DIM : Style.MUTED;
        netPaint.setColor(col);
        netDot.setColor(col);
        if (net == NET_HOTSPOT) {
            c.drawCircle(cx, cy, 3, netDot);
            r.set(cx - 8, cy - 8, cx + 8, cy + 8);
            c.drawArc(r, 200, 140, false, netPaint);
            c.drawArc(r, 20, 140, false, netPaint);
            r.set(cx - 14, cy - 14, cx + 14, cy + 14);
            c.drawArc(r, 205, 130, false, netPaint);
            c.drawArc(r, 25, 130, false, netPaint);
        } else {
            c.drawCircle(cx, cy + 6, 3, netDot);
            for (int i = 1; i <= 3; i++) {
                float rr = 6 + i * 5;
                r.set(cx - rr, cy + 6 - rr, cx + rr, cy + 6 + rr);
                c.drawArc(r, 225, 90, false, netPaint);
            }
        }
    }

    private boolean hitNetIcon(float x, float y) {
        float s = getHeight() / Style.DESIGN_H;
        if (netIconX <= 0) return false;
        float dx = x / s, dy = y / s;
        if (Math.abs(dx - netIconX) < 26 && Math.abs(dy - 86) < 26) return true;
        // the note beside it answers too, while it asks or looks: that's where the eye is
        return (netAsking() || netBusy()) && dx >= A && dx <= B && dy >= 58 && dy <= 114;
    }

    private void dockRect(int i, RectF out) {
        float gap = 12, w = (B - A - gap * (DOCK_COUNT - 1)) / DOCK_COUNT;
        float x = A + i * (w + gap);
        out.set(x, DOCK_TOP, x + w, DOCK_BOTTOM);
    }

    /** Camera open (or opening): its dock tile shows a lit "on" state, and tapping it closes the camera. */
    private boolean cameraOn;

    void setCameraOn(boolean on) {
        if (on == cameraOn) return;
        cameraOn = on;
        invalidate();
    }

    /**
     * The CarPlay button's state (owner, 5 Dec): the glyph is grey while not connected, breathes
     * towards green while connecting and is green once connected; the whole button lights green
     * only while CarPlay is on screen (setCarPlayShown).
     */
    static final int CARPLAY_NONE = 0, CARPLAY_CONNECTING = 1, CARPLAY_CONNECTED = 2;
    private int carplayStatus = CARPLAY_NONE;
    /** One pulse of the connecting CarPlay button (ms), and the redraw step while it pulses. */
    private static final long PULSE_MS = 1400, PULSE_FRAME_MS = 50;
    private long pulseStart;

    void setCarPlayStatus(int status) {
        if (status == carplayStatus) return;
        carplayStatus = status;
        pulseStart = SystemClock.uptimeMillis();
        invalidate();
    }

    /** CarPlay is on screen (in the centre: the panel is hidden while it fills the screen). */
    private boolean carplayShown;

    void setCarPlayShown(boolean on) {
        if (on == carplayShown) return;
        carplayShown = on;
        invalidate();
    }

    /** The colour between a and b at t (0 to 1), channel by channel. */
    private static int blend(int a, int b, float t) {
        int out = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int x = (a >>> shift) & 0xff, y = (b >>> shift) & 0xff;
            out |= Math.round(x + (y - x) * t) << shift;
        }
        return out;
    }

    /** The connecting CarPlay button's tint now, 0 to 1 (starts at 0, a slow breath). */
    private float pulse() {
        double t = (SystemClock.uptimeMillis() - pulseStart) % PULSE_MS / (double) PULSE_MS;
        return (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * t));
    }

    private static int withAlpha(int colour, float alpha) {
        return (colour & 0x00ffffff) | (Math.round(alpha * 255) << 24);
    }

    /**
     * Three buttons of the panel's own glass, line icons. CarPlay's looks like the others while it is on
     * screen (owner, 27 Dec); only its icon breathes blue while the iPhone connects. The camera's is blue while open.
     */
    private void drawDock(Canvas c) {
        for (int i = 0; i < DOCK_COUNT; i++) {
            dockRect(i, r);
            boolean lit = i == DOCK_CAMERA && cameraOn;
            boolean connecting = i == DOCK_PHONE && !carplayShown && carplayStatus == CARPLAY_CONNECTING;
            float tint = lit ? 1 : connecting ? pulse() * 0.7f : 0;
            dockBg.setColor(i == pressed ? (Style.light ? 0x2e000000 : 0x2effffff) : Style.light ? 0x12000000 : 0x12ffffff);
            c.drawRoundRect(r, 18, 18, dockBg);
            if (lit) {
                dockBg.setColor(withAlpha(Style.ACCENT, 0.20f));
                c.drawRoundRect(r, 18, 18, dockBg);
            }
            focusEdge.setColor(i == focus ? Style.ACCENT : lit ? withAlpha(Style.ACCENT, 0.45f) : Style.light ? 0x14000000 : 0x14ffffff);
            focusEdge.setStrokeWidth(i == focus ? 3 : 1.5f);
            c.drawRoundRect(r, 18, 18, focusEdge);
            int col = blend(Style.light ? 0xff2a3644 : 0xffdce4ed, Style.ACCENT, tint);
            float cx = r.centerX(), bottom = r.bottom, w = r.width();
            drawDockIcon(c, i, cx, r.top + 37, col);
            Style.size(dockText, Style.T_DOCK);
            dockText.setColor(tint > 0 ? col : GlassPanel.soft());
            String label = i == DOCK_CAMERA && lit ? "Fermer" : DOCK_LABELS[i];   // says what a tap does now
            Style.fit(dockText, label, w - 10);
            c.drawText(label, cx, bottom - 16, dockText);
            if (connecting) postInvalidateDelayed(PULSE_FRAME_MS);
        }
    }

    private void drawDockIcon(Canvas c, int i, float cx, float cy, int col) {
        ink.setColor(col);
        inkRing.setColor(col);
        path.reset();
        if (i == DOCK_PHONE) {
            icon.set(cx - 15, cy - 15, cx + 15, cy + 15);
            c.drawArc(icon, 30, 300, false, inkRing);
            path.moveTo(cx - 4, cy - 7);
            path.lineTo(cx + 9, cy);
            path.lineTo(cx - 4, cy + 7);
            path.close();
            c.drawPath(path, ink);
            c.drawPath(path, inkRing);
        } else if (i == DOCK_CAMERA) {
            icon.set(cx - 18, cy - 11, cx + 6, cy + 11);
            c.drawRoundRect(icon, 4.5f, 4.5f, inkRing);
            path.moveTo(cx + 9, cy - 1);
            path.lineTo(cx + 18, cy - 9);
            path.lineTo(cx + 18, cy + 9);
            path.lineTo(cx + 9, cy + 1);
            path.close();
            c.drawPath(path, inkRing);
        } else if (i == DOCK_STRIP) {
            // Ruban LED's own icon in one colour: an arc of light with its LEDs, over the dashboard's line
            path.moveTo(cx - 19, cy + 5);
            path.cubicTo(cx - 11, cy - 15, cx + 11, cy - 15, cx + 19, cy + 5);
            c.drawPath(path, inkRing);
            for (int k = -1; k <= 1; k++) c.drawCircle(cx + k * 9, cy + (k == 0 ? 0 : 3), 2.3f, ink);
            c.drawLine(cx - 13, cy + 13, cx + 13, cy + 13, inkRing);
        } else {
            for (int k = 0; k < 4; k++) {
                float x = cx - 14 + (k % 2) * 16, y = cy - 14 + (k / 2) * 16;
                icon.set(x, y, x + 12, y + 12);
                c.drawRoundRect(icon, 2.5f, 2.5f, inkRing);
            }
        }
    }

    private int hitDock(float x, float y) {
        float s = getHeight() / Style.DESIGN_H;
        for (int i = 0; i < DOCK_COUNT; i++) {
            dockRect(i, r);
            if (r.contains(x / s, y / s)) return i;
        }
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float s = getHeight() / Style.DESIGN_H;
        if (card.touch(e.getActionMasked(), e.getX() / s - CARD_DX, e.getY() / s - CARD_DY)) return true;
        if (netPressed) {
            boolean on = hitNetIcon(e.getX(), e.getY());
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL || !on) {
                netPressed = false;
                invalidate();
                if (a == MotionEvent.ACTION_UP && on && dockListener != null) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    dockListener.onNetIcon();
                }
            }
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && hitNetIcon(e.getX(), e.getY())) {
            netPressed = true;
            invalidate();
            return true;
        }
        int hit = hitDock(e.getX(), e.getY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = hit;
                held = false;
                removeCallbacks(dockHold);
                if (hit >= 0) postDelayed(dockHold, HOLD_MS);
                invalidate();
                // the glass itself takes the touch too: nothing under it (the map) should answer
                return hit >= 0 || e.getX() / s <= 400;
            case MotionEvent.ACTION_MOVE:
                if (hit != pressed) { pressed = -1; removeCallbacks(dockHold); invalidate(); }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(dockHold);
                if (held) { held = false; pressed = -1; invalidate(); return true; }   // the hold already acted
                if (hit >= 0 && hit == pressed && dockListener != null) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    dockListener.onDock(hit);
                }
                pressed = -1;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(dockHold);
                held = false;
                pressed = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private static final long HOLD_MS = 600;

    /** A dock button held: acts once while still held (owner, 5 Nov: hold CarPlay to hide it). */
    private boolean held;
    private final Runnable dockHold = new Runnable() {
        @Override public void run() {
            if (pressed < 0 || dockListener == null) return;
            held = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            playSoundEffect(android.view.SoundEffectConstants.CLICK);
            dockListener.onDockHold(pressed);
        }
    };
}
