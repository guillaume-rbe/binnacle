package app.binnacle;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Left panel (fork guillaume-rbe, 23 Dec), always in the same place whatever is behind it: the speed
 * with the limit sign and the indicators, the owner's LED strip as a line of light (StripLine), the
 * gears, the telltales that are on, and the battery. Over the limit the glass turns softly red from
 * the top (SpeedGlow); the digits stay white. While all of CarPlay is on screen the glass reaches
 * round CarPlay's icon bar, which the iPhone draws at the left of the free area it was given
 * (DashActivity.noteCarPlaySizes); touches there go through to CarPlay. The view starts at x = 24
 * of the 1920x720 design; sizes are design px.
 */
public class LeftPanelView extends View {
    /**
     * This view's width (the glass with CarPlay's bar), the glass alone, and the inner margins. The bar
     * was measured on a photo of the owner's screen (23 Dec): it starts 22 px into the area CarPlay is
     * given and is 128 px wide, top to bottom. BAR_AREA is where that area starts, so the bar lies
     * between the hairline and the glass's edge with the same gap on both sides.
     */
    static final float W = 548, GLASS = 400, BAR_AREA = 388, A = 36, B = 364;
    /** Digit height over text size (Roboto Condensed Bold), to centre digits on a height. */
    private static final float CAP = 0.711f;
    private static final float SIGN_X = B - 48;
    /** The gears and lit telltales on top, level with the right panel's time, the battery under them (owner, 23 Dec); the speed's baseline; the words' row. */
    private static final float GEARS_Y = 86, SPEED_Y = 450, WORDS_Y = 638;

    private final DashApp app;
    private final CarState car;
    private final GlassPanel glass = new GlassPanel(0, GLASS);
    private final SpeedGlow glow = new SpeedGlow();
    private long glowMs, stripMs;
    private final BatteryPanel battery;
    /** Never on screen since 23 Dec (one card, on the right); kept so the two stay linked as before. */
    final SwipeCard card;

    private final Paint digits = Style.text(Style.DISPLAY, 184, Style.FG, Paint.Align.LEFT);
    private final Paint soft = Style.text(Style.BODY, 27, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint label = Style.text(Style.BODY_BOLD, 22, Style.ACCENT, Paint.Align.LEFT);
    private final Paint gearP = Style.text(Style.DISPLAY, 38, Style.DIM, Paint.Align.CENTER);
    private final Paint limitNum = Style.text(Style.DISPLAY, Style.T_LIMIT, 0xff111111, Paint.Align.CENTER);
    private final Paint white = Style.fill(0xffffffff), red = Style.stroke(Style.BAD, 8);
    private final Paint iconFill = Style.fill(Style.DIM), iconStroke = Style.stroke(Style.DIM, 3);
    private final Paint hair = Style.fill(Style.light ? 0x1f000000 : 0x1fffffff);
    private final Paint gearLight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    public LeftPanelView(Context c, DashApp app) {
        super(c);
        this.app = app;
        this.car = app.car;
        battery = new BatteryPanel(this, app);
        card = new SwipeCard(this, app, true, "left_card_pinned");
        card.setShown(false);
        digits.setLetterSpacing(-0.02f);
        int a = Style.ACCENT & 0x00ffffff;
        gearLight.setShader(new RadialGradient(0, 0, 34, a | 0x52000000, a, Shader.TileMode.CLAMP));
    }

    /** All of CarPlay is on screen: the glass takes its icon bar in. */
    private boolean carPlayBar;

    void setCarPlayBar(boolean on) {
        if (on == carPlayBar) return;
        carPlayBar = on;
        glass.setRight(on ? W : GLASS, on ? GLASS : Float.MAX_VALUE);
        invalidate();
    }

    void setRoute(Route next) { battery.setRoute(next); }

    /**
     * Tapped in the top-left corner (the hidden screenshot button, when it is switched on). No
     * element of its own (the owner, 15 Nov): a good-sized area over the corner of the column.
     */
    private Runnable onShotTap;
    void setOnShotTap(Runnable r) { onShotTap = r; }

    private static final float SHOT_SIZE = 120;
    private boolean shotTouch;

    @Override public boolean onTouchEvent(MotionEvent e) {
        float s = getHeight() / Style.DESIGN_H, x = e.getX() / s, y = e.getY() / s;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (x > GLASS) return false;               // CarPlay's icon bar, or what is beside the glass
            shotTouch = x <= SHOT_SIZE && y <= SHOT_SIZE;
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            if (shotTouch && onShotTap != null && x <= SHOT_SIZE + 20 && y <= SHOT_SIZE + 20) onShotTap.run();
            shotTouch = false;
        }
        return true;                                   // the glass takes it: the map under it doesn't answer
    }

    @Override protected void onDraw(Canvas c) {
        float s = getHeight() / Style.DESIGN_H;
        c.save();
        c.scale(s, s);
        int speed = car.speed < 0 ? -1 : Units.speed(app, car.speed);
        int limit = car.speedLimit > 0 ? Units.speedLimit(app, car.speedLimit) : 0;

        long now = SystemClock.uptimeMillis();
        glow.step(speed, limit, now - glowMs > 1000 ? 5000 : now - glowMs);   // after a gap: straight to where it should be
        glowMs = now;
        if (!glow.settled(speed, limit)) postInvalidateOnAnimation();
        float alert = glass.alert(car);
        if (alert > 0) postInvalidateOnAnimation();
        glass.draw(c, glow.red(), alert, -24);
        if (carPlayBar) c.drawRect(GLASS, 60, GLASS + 1.5f, 660, hair);

        String t = speed < 0 ? "--" : String.valueOf(speed);
        digits.setTextSize(184);                       // as big as it goes: the text-size setting has nothing to add
        digits.setColor(speed < 0 ? Style.DIM : Style.FG);
        Style.fit(digits, t, SIGN_X - 48 - 16 - A);
        c.drawText(t, A - 5, SPEED_Y, digits);
        soft.setTextSize(27);
        c.drawText(Units.imperial(app) ? "mph" : "km/h", A, SPEED_Y + 48, soft);
        if (limit > 0) drawLimit(c, SIGN_X, SPEED_Y - 78, limit);
        drawTurn(c, SIGN_X - 34, SPEED_Y + 30, true, car.turnLeft);
        drawTurn(c, SIGN_X + 34, SPEED_Y + 30, false, car.turnRight);

        if (drawStrip(c, (A + B) / 2, (B - A) / 2, SPEED_Y + 100)) postInvalidateOnAnimation();
        drawGears(c, GEARS_Y);
        c.drawRect(A, 138, B, 139.5f, hair);      // level with the right panel's
        drawTelltales(c);
        c.drawRect(A, 284, B, 285.5f, hair);
        battery.draw(c);
        c.restore();
    }

    private void drawGears(Canvas c, float cy) {
        char[] g = {'R', 'P', 'N', 'D'};   // R on the left (the owner, 30 Oct)
        for (int i = 0; i < g.length; i++) {
            boolean in = g[i] == car.gearChar();
            float x = A + 13 + i * 52;
            if (in) {
                c.save();
                c.translate(x, cy);
                c.drawCircle(0, 0, 34, gearLight);
                c.restore();
            }
            gearP.setColor(in ? Style.ACCENT : Style.light ? 0xff7d899a : 0xff94a0b0);
            c.drawText(String.valueOf(g[i]), x, cy + gearP.getTextSize() * CAP / 2, gearP);
        }
    }

    private static final int LOW = 0, HIGH = 1, WARNING = 2, BELT = 3, HOLD = 4, FRONT_FOG = 5, REAR_FOG = 6;
    private final int[] lit = new int[7];
    /** Under this a tyre is really low (the car's own warning comes about here); the Model 3 runs at 2.9. */
    private static final double LOW_TYRE_BAR = 2.2;

    /**
     * Only the telltales that are on: Autopilot, charging or a low tyre in words on the second row,
     * the rest as icons from the right edge, three beside the gears and the others below.
     */
    private void drawTelltales(Canvas c) {
        int n = 0;
        if (car.driverWarning != 0) lit[n++] = WARNING;
        if (car.seatbelt) lit[n++] = BELT;
        if (car.lowBeam) lit[n++] = LOW;
        if (car.highBeam) lit[n++] = HIGH;
        if (car.autoHold) lit[n++] = HOLD;
        if (car.frontFog) lit[n++] = FRONT_FOG;
        if (car.rearFog) lit[n++] = REAR_FOG;
        for (int i = 0; i < n; i++) telltale(c, lit[i], B - 14 - (i % 3) * 42, i < 3 ? GEARS_Y : i < 6 ? WORDS_Y : WORDS_Y - 42);

        boolean lowTyre = false;
        for (int i = 0; i < 4; i++) {
            double bar = car.tyreBar(i);
            lowTyre |= bar > 0.3 && bar < LOW_TYRE_BAR;   // NaN: not known, never low
        }
        String words;
        int col = Style.ACCENT;
        if (lowTyre) { words = "Pneu bas"; col = Style.WARN; }
        else if (car.charging) words = "En charge";
        else if (car.autopilot) words = "Autopilot";
        else return;
        if (lowTyre) Icons.warning(c, A + 14, WORDS_Y, col, path, iconFill, iconStroke);
        else if (car.charging) Icons.bolt(c, A + 14, WORDS_Y, col, path, iconFill);
        else Icons.autopilot(c, A + 14, WORDS_Y, col, iconStroke);
        label.setColor(col);
        label.setTextSize(22);
        c.drawText(words, A + 42, WORDS_Y + 8, label);
    }

    private void telltale(Canvas c, int which, float x, float y) {
        switch (which) {
            case LOW: Icons.headlight(c, x, y, Style.GOOD, false, path, iconFill, iconStroke); break;
            case HIGH: Icons.headlight(c, x, y, Style.ACCENT, true, path, iconFill, iconStroke); break;
            case WARNING: Icons.warning(c, x, y, Style.BAD, path, iconFill, iconStroke); break;
            case BELT: Icons.seatbelt(c, x, y, Style.BAD, path, iconFill, iconStroke); break;
            case HOLD: Icons.hold(c, x, y, Style.GOOD, iconFill, iconStroke); break;
            case FRONT_FOG: Icons.fog(c, x, y, Style.GOOD, true, path, iconStroke); break;
            default: Icons.fog(c, x, y, Style.WARN, false, path, iconStroke);
        }
    }

    /** An indicator: green while lit, as a car's own telltale (owner, 23 Dec), with a soft glow. */
    private void drawTurn(Canvas c, float cx, float cy, boolean left, boolean on) {
        int colour = on ? Style.GOOD : Style.light ? 0xffb3bcc7 : 0xff505b6a;
        if (on) {
            iconFill.setColor((colour & 0x00ffffff) | 0x12000000);
            for (int i = 1; i <= 4; i++) c.drawCircle(cx, cy, 14 + i * 4, iconFill);
        }
        iconFill.setColor(colour);
        iconStroke.setColor(colour);
        iconStroke.setStrokeWidth(6);
        float d = left ? -1 : 1;
        path.reset();
        path.moveTo(cx + d * 12, cy);
        path.lineTo(cx - d * 9, cy - 15);
        path.lineTo(cx - d * 9, cy + 15);
        path.close();
        c.drawPath(path, iconFill);
        c.drawPath(path, iconStroke);
        iconStroke.setStrokeWidth(3);
    }

    private void drawLimit(Canvas c, float cx, float cy, int limit) {
        c.drawCircle(cx, cy, 48, white);
        c.drawCircle(cx, cy, 44, red);
        String t = String.valueOf(limit);
        limitNum.setTextSize(Style.T_LIMIT);
        Style.fit(limitNum, t, 70);
        c.drawText(t, cx, cy + limitNum.getTextSize() * CAP / 2, limitNum);
    }

    // ---- the LED strip's line ----

    private final Paint track = Style.fill(Style.light ? 0x33000000 : 0x40000000), stripLight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] stripDrawn = new int[StripLine.N];
    private Shader stripShader;

    /**
     * [half] each side of cx: a dim track, the strip's 15 colours blending into each other, and their
     * glow. Just the track while the strip is off or unknown. True while its colours are still moving.
     */
    private boolean drawStrip(Canvas c, float cx, float half, float y) {
        r.set(cx - half, y - 3, cx + half, y + 3);
        c.drawRoundRect(r, 3, 3, track);
        StripLine s = app.strip();
        long now = SystemClock.elapsedRealtime();
        boolean moving = s.step(now, Math.min(100, Math.max(0, now - stripMs)));
        stripMs = now;
        if (!s.lit()) return moving;
        if (stripShader == null || !java.util.Arrays.equals(stripDrawn, s.colours())) {
            System.arraycopy(s.colours(), 0, stripDrawn, 0, StripLine.N);
            stripShader = new LinearGradient(cx - half, 0, cx + half, 0, stripDrawn, null, Shader.TileMode.CLAMP);
            stripLight.setShader(stripShader);
        }
        for (int i = 4; i >= 0; i--) {                 // the glow, widest first, then the line itself
            stripLight.setAlpha(i == 0 ? 255 : 26);
            r.set(cx - half - i * 2, y - 3 - i * 3, cx + half + i * 2, y + 3 + i * 3);
            c.drawRoundRect(r, 3 + i * 3, 3 + i * 3, stripLight);
        }
        return moving;
    }
}
