package app.binnacle;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Calendar;
import java.util.Random;

/**
 * The season's decor (owner, 27 Dec; Display → Décor de saison, Season has the dates). Two parts:
 * - edges: something lying on the top edge of the two glass panels (snow, leaves, a branch), above
 *   every number and never moving;
 * - the scene ("full" only): a backdrop and a few slow things falling, between the panels: behind the
 *   parked car, or in the sky behind the road.
 * Like the LED strip's own animations it only moves while the car stands (owner, 27 Dec): driving, the
 * scene holds still. Over CarPlay a few faint things fall while the car stands, gone before half way
 * down, and fade away as it drives off or when Autopilot asks for the wheel: the route stays clear.
 * After PLAY_MS standing it holds still too, so a car left charging doesn't draw for hours.
 * Everything heavy is drawn once into bitmaps. Design px, like all the panels.
 */
final class SeasonDecor {
    static final String KEY = "season_decor", OFF = "off", EDGES = "edges", FULL = "full", DEFAULT = FULL;

    /** How long the scene moves once the car stands, and the time between its frames. */
    static final long PLAY_MS = 5 * 60_000, FRAME_MS = 33;
    /** The panels' outer edges, from either side of the screen. */
    private static final float PANEL_L = 24, PANEL_R = 424, EDGE_H = 130, EDGE_PAD = 24;

    private final DashApp app;
    /** Draws the edges, over the panels; touches go through. */
    final View edges;
    private boolean carPlayBar, overMap, full, playing;
    private long lastMs, stillMs, dayCheckedMs = Long.MIN_VALUE / 2;
    private int theme, year;

    private Bitmap leftEdge, rightEdge, backdrop;
    private int leftKey = -1, rightKey = -1, backdropKey = -1, spriteKey = -1;
    private Bitmap[] sprites = new Bitmap[0];
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint line = Style.stroke(0xffffffff, 1.6f), dot = Style.fill(0xffffffff);
    private final Paint title = Style.text(Style.DISPLAY, 92, Style.FG, Paint.Align.CENTER);
    private final Paint sub = Style.text(Style.BODY, 25, Style.FG, Paint.Align.CENTER);
    private final Matrix m = new Matrix();
    private final Path batPath = bat();

    SeasonDecor(Context c, DashApp app) {
        this.app = app;
        edges = new View(c) {
            @Override protected void onDraw(Canvas canvas) { drawEdges(canvas, getWidth(), getHeight()); }
        };
    }

    void setCarPlayBar(boolean on) {
        if (on == carPlayBar) return;
        carPlayBar = on;
        edges.invalidate();
    }

    /** CarPlay fills the middle, not the car's scene: the few things that fall are drawn over it. */
    void setOverMap(boolean on) {
        if (on == overMap) return;
        overMap = on;
        stillMs = 0;
        show = 0;
        edges.invalidate();
    }

    /** The car's data changed: over CarPlay the decor fades in as it stops and out as it drives off. */
    void carChanged() {
        if (overMap && full && (app.car.speed > 0 ? show > 0 : show < 1 || stillMs < PLAY_MS)) edges.invalidate();
    }

    /** Seconds the decor has been moving; already falling when it first appears. */
    private float sec = 20;
    /** Over CarPlay: 1 while the car stands, 0 while it drives. */
    private float show;
    private static final float FADE_S = 0.8f;

    private void tick() {
        long now = SystemClock.uptimeMillis(), dt = now - lastMs;
        lastMs = now;
        float step = Math.min(dt, 100) / 1000f;
        boolean driving = app.car.speed > 0;
        stillMs = driving ? 0 : stillMs + dt;
        playing = !driving && stillMs < PLAY_MS;
        if (playing) sec = (sec + step) % 36000;
        show = Math.max(0, Math.min(1, show + (driving ? -step : step) / FADE_S));
    }

    /** Back from Settings, or the screen came on: the switch or the day may have changed. */
    void refresh() {
        stillMs = 0;
        lastMs = SystemClock.uptimeMillis();
        dayCheckedMs = Long.MIN_VALUE / 2;
        edges.invalidate();
    }

    /** Today's decor, or Season.NONE while it is switched off. The date is read once a minute. */
    int theme() {
        long now = SystemClock.uptimeMillis();
        if (now - dayCheckedMs >= 60_000) {
            dayCheckedMs = now;
            Calendar d = Calendar.getInstance();
            int month = d.get(Calendar.MONTH) + 1;
            String how = app.prefs().getString(KEY, DEFAULT);
            boolean f = FULL.equals(how);
            if (f != full) edges.invalidate();
            full = f;
            int t = !OFF.equals(how) ? Season.of(d.get(Calendar.YEAR), month, d.get(Calendar.DAY_OF_MONTH)) : Season.NONE;
            year = Season.newYear(d.get(Calendar.YEAR), month);
            if (t != theme) edges.invalidate();
            theme = t;
            if (t == Season.NONE) { leftEdge = rightEdge = backdrop = null; sprites = new Bitmap[0]; leftKey = rightKey = backdropKey = spriteKey = -1; }
        }
        return theme;
    }

    // ---- the panels' edges ----

    private void drawEdges(Canvas c, int vw, int vh) {
        int t = theme();
        if (t == Season.NONE || vh <= 0) return;
        float s = vh / Style.DESIGN_H, w = vw / s;
        float right = carPlayBar ? PANEL_L + LeftPanelView.W : PANEL_R;
        int key = t * 2 + (Style.light ? 1 : 0);
        if (leftEdge == null || leftKey != key * 2 + (carPlayBar ? 1 : 0)) {
            leftKey = key * 2 + (carPlayBar ? 1 : 0);
            leftEdge = edge(t, right - PANEL_L, false, s);
        }
        if (rightEdge == null || rightKey != key) {
            rightKey = key;
            rightEdge = edge(t, PANEL_R - PANEL_L, true, s);
        }
        c.drawBitmap(leftEdge, Math.round((PANEL_L - EDGE_PAD) * s), 0, bmp);
        c.drawBitmap(rightEdge, Math.round((w - PANEL_R - EDGE_PAD) * s), 0, bmp);
        if (!full || !overMap || app.car.driverWarning != 0) return;
        tick();
        if (show <= 0) return;
        makeSprites(t);
        c.save();
        c.scale(s, s);
        c.clipRect(right, 0, w - PANEL_R, MAP_FADE);
        falling(c, t, right, w - PANEL_R - right, true);
        c.restore();
        if (playing || app.car.speed > 0) edges.postInvalidateDelayed(FRAME_MS);
    }

    /** One panel's edge: drawn as the left one (its outer corner on the left), mirrored for the right. */
    private static Bitmap edge(int t, float pw, boolean mirror, float s) {
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round((pw + 2 * EDGE_PAD) * s)), Math.round(EDGE_H * s), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(s, s);
        if (mirror) { c.translate(pw + 2 * EDGE_PAD, 0); c.scale(-1, 1); }
        c.translate(EDGE_PAD, 0);                   // x = 0 is the panel's outer edge, its top is y = 24
        Random r = new Random(t * 31L + (mirror ? 7 : 3));
        switch (t) {
            case Season.WINTER: snow(c, pw, 1, r); break;
            case Season.CHRISTMAS: lights(c, pw); snow(c, pw, 0.8f, r); break;
            case Season.NEW_YEAR: rim(c, pw, Style.light ? 0xffb8862a : 0xffffd27a); break;
            case Season.SUMMER: rim(c, pw, Style.light ? 0xffe09a2c : 0xffffc56b); break;
            case Season.BASTILLE: tricolour(c, pw); break;
            case Season.SPRING: branch(c); break;
            case Season.EASTER:
                branch(c);
                egg(c, 206, 12, 11, 0xff8fc7e8, 0.10f);
                egg(c, 230, 13, 10, 0xfff2b6c6, -0.12f);
                egg(c, 252, 13, 10.5f, 0xfff4d58a, 0.05f);
                break;
            case Season.MAY_DAY: lily(c); break;
            case Season.AUTUMN: leaves(c, pw, 20, 0.6f, r); break;
            case Season.HALLOWEEN: web(c); leaves(c, pw, 9, 0.45f, r); break;
            case Season.VALENTINE:
                for (int i = 0; i < 9; i++) {
                    float q = (float) Math.pow(r.nextFloat(), 1.6) * 0.42f;
                    heart(c, 16 + q * pw, 24 + u(r, -3, 4) + (q < 0.04f ? 9 : 0), u(r, 5, 10), u(r, -0.4f, 0.4f), 255);
                }
                break;
            case Season.APRIL_FOOL:
                fish(c, 46, 25, 17, -0.10f, 0xfff7f1e3);
                fish(c, 100, 24, 12, 0.12f, 0xffbfe3f2);
                fish(c, 140, 25, 9, -0.05f, 0xfff6c9b0);
                break;
            case Season.MUSIC: {
                int[] col = {0xff36b9ff, 0xffff6fa3, 0xffffc56b, 0xff7ddf9a};
                float[] x = {24, 58, 92, 132, 176};
                for (int i = 0; i < x.length; i++) note(c, x[i], 25 - (i % 2) * 2, 9.5f - i * 0.7f, (i % 2 == 0 ? -0.12f : 0.14f), col[i % 4], i % 3 == 1);
                break;
            }
            default: break;
        }
        return b;
    }

    private static void snow(Canvas c, float pw, float k, Random r) {
        float y = 24;
        double ph = pw * 0.7;
        Path p = new Path();
        p.moveTo(-3, y + 44 * k + 8);
        p.cubicTo(-4, y + 8, 8, y - 7 * k, 32, y - 9 * k);
        int n = 120;
        for (int i = 0; i <= n; i++) {
            float t = i / (float) n;
            p.lineTo(32 + t * (pw - 64), (float) (y - 9 * k - 2.6 * k * Math.sin(t * 7 + ph) - 1.4 * k * Math.sin(t * 17 + ph * 2)));
        }
        p.cubicTo(pw - 8, y - 7 * k, pw + 4, y + 8, pw + 3, y + 40 * k + 8);
        p.cubicTo(pw - 4, y + 32, pw - 10, under(y, k, 1, ph) + 3, pw - 34, under(y, k, 1, ph));
        for (int i = n; i >= 0; i--) {
            float t = i / (float) n;
            p.lineTo(34 + t * (pw - 68), under(y, k, t, ph));
        }
        p.cubicTo(10, under(y, k, 0, ph) + 3, 4, y + 32, -3, y + 44 * k + 8);
        p.close();
        Paint shade = Style.stroke(0x12050a12, 1);
        for (int i = 5; i > 0; i--) { shade.setStrokeWidth(i * 3); c.save(); c.translate(0, 3); c.drawPath(p, shade); c.restore(); }
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(0, y - 12, 0, y + 24, Style.light ? new int[]{0xffffffff, 0xffe3ebf4, 0xff9fb4cc} : new int[]{0xf8ffffff, 0xf2e9eff6, 0xebb4c4d8},
                new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
        c.save();
        c.clipPath(p);
        Paint g = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < pw * 1.8f; i++) {
            g.setColor(alpha(r.nextBoolean() ? 0xffffff : 0x90a5bf, u(r, 0.1f, 0.45f)));
            c.drawCircle(u(r, -4, pw + 4), u(r, y - 14, y + 50), u(r, 0.3f, 0.85f), g);
        }
        c.restore();
    }

    private static float under(float y, float k, float t, double ph) {
        return (float) (y + 10 * k + 4 * k * Math.sin(t * 9 + ph + 1) + 2 * k * Math.sin(t * 23 + ph));
    }

    private static void lights(Canvas c, float pw) {
        int[] col = {0xffc95c, 0xff5a4d, 0x55d68a, 0x5ab8ff};
        int n = Math.round((pw - 44) / 88);
        float w = (pw - 44) / n;
        Paint wire = Style.stroke(0xf227402f, 1.6f), f = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int k = 0; k < n; k++) {
            float a = 22 + k * w;
            Path q = new Path();
            q.moveTo(a, 33);
            q.quadTo(a + w / 2, 57, a + w, 33);
            c.drawPath(q, wire);
            for (int j = 0; j < 2; j++) {
                float t = j == 0 ? 0.25f : 0.75f, x = a + w * t, y = 33 * (1 - t) * (1 - t) + 114 * t * (1 - t) + 33 * t * t;
                int cc = col[(k * 2 + j) % 4];
                glow(c, x, y + 7, 20, cc, 0.55f);
                f.setColor(0xff27402f);
                c.drawRect(x - 1.8f, y - 1, x + 1.8f, y + 3, f);
                f.setColor(0xff000000 | cc);
                c.drawCircle(x, y + 7, 4.2f, f);
                f.setColor(0xe6ffffff);
                c.drawCircle(x - 1.2f, y + 5.6f, 1.3f, f);
            }
        }
    }

    /** A warm light along the top of the glass, strongest at the inner corner. */
    private static void rim(Canvas c, float pw, int col) {
        Paint p = Style.stroke(col, 2.4f);
        p.setShader(new LinearGradient(0, 0, pw, 0, col & 0x00ffffff | 0x18000000, col & 0x00ffffff | 0xf0000000, Shader.TileMode.CLAMP));
        c.save();
        c.clipRect(-4, 18, pw + 4, EDGE_H);
        // fades out down the sides
        int layer = c.saveLayer(-4, 0, pw + 4, EDGE_H, null);
        c.drawRoundRect(new RectF(1, 25, pw - 1, 695), 31, 31, p);
        Paint fade = new Paint();
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        fade.setShader(new LinearGradient(0, 50, 0, EDGE_H, 0xffffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        c.drawRect(-4, 0, pw + 4, EDGE_H, fade);
        c.restoreToCount(layer);
        c.restore();
    }

    private static void tricolour(Canvas c, float pw) {
        int[] f = {0x3f7bff, Style.light ? 0xffffff : 0xffffff, 0xff4752};
        float w = (pw - 64) / 3;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        for (int k = 0; k < 3; k++) for (int q = 2; q >= 0; q--) {
            p.setStrokeWidth(3 + q * 4);
            p.setColor(alpha(f[k], q == 0 ? 0.95f : 0.12f));
            c.drawLine(32 + k * w, 24.5f, 32 + (k + 1) * w, 24.5f, p);
        }
    }

    private static void leaves(Canvas c, float pw, int n, float reach, Random r) {
        for (int i = 0; i < n; i++) {
            float q = r.nextFloat();
            q = q * q * reach;
            leaf(c, 12 + q * Math.min(pw, 420), 24 + u(r, -5, 7) + (q < 0.06f ? 14 : 0), u(r, 9, 16), u(r, 0, 6.3f), u(r, 0.6f, 1), FALL[r.nextInt(5)], r.nextInt(5) < 3);
        }
    }

    private static void web(Canvas c) {
        c.save();
        Path clip = new Path();
        clip.addRoundRect(new RectF(0, 24, 400, 694), 32, 32, Path.Direction.CW);
        c.clipPath(clip);
        Paint p = Style.stroke(Style.light ? 0x705a5470 : 0x6be6def5, 1.1f);
        float cx = 6, cy = 30, wx = 46, wy = 42;
        double[] an = {0, 0.32, 0.66, 1, 1.3, 1.57};
        for (double q : an) c.drawLine(cx, cy, cx + (float) Math.cos(q) * wx, cy + (float) Math.sin(q) * wy, p);
        for (int ring = 1; ring <= 4; ring++) for (int k = 0; k < 5; k++) {
            float d = ring * 0.22f;
            float ax = cx + (float) Math.cos(an[k]) * wx * d, ay = cy + (float) Math.sin(an[k]) * wy * d;
            float bx = cx + (float) Math.cos(an[k + 1]) * wx * d, by = cy + (float) Math.sin(an[k + 1]) * wy * d;
            Path q = new Path();
            q.moveTo(ax, ay);
            q.quadTo((ax + bx) / 2 * 0.86f + cx * 0.14f, (ay + by) / 2 * 0.86f + cy * 0.14f, bx, by);
            c.drawPath(q, p);
        }
        c.restore();
    }

    private static void branch(Canvas c) {
        Path p = new Path();
        p.moveTo(-6, 88); p.cubicTo(4, 23, 60, 17, 150, 24);
        c.drawPath(p, Style.stroke(0xf25b4238, 4.2f));
        p.reset();
        p.moveTo(150, 24); p.cubicTo(200, 29, 230, 13, 286, 16);
        c.drawPath(p, Style.stroke(0xf25b4238, 2.4f));
        float[][] f = {{3, 53, 13, 0.3f}, {30, 23, 16, 1}, {62, 16, 11, 2}, {92, 23, 14, 0.6f}, {146, 21, 12, 1.7f}, {284, 16, 8, 0.2f}};
        for (float[] q : f) flower(c, q[0], q[1], q[2], q[3]);
        Paint bud = Style.fill(0xffe87ca2);
        for (float[] q : new float[][]{{120, 17}, {178, 28}}) c.drawCircle(q[0], q[1], 4, bud);
    }

    private static void flower(Canvas c, float x, float y, float s, float rot) {
        for (int k = 0; k < 5; k++) {
            double a = rot + k * Math.PI * 2 / 5;
            petal(c, x + (float) Math.sin(a) * s * 0.62f, y - (float) Math.cos(a) * s * 0.62f, s * 0.62f, (float) a, 0.92f);
        }
        glow(c, x, y, s * 0.5f, 0xd6456f, 0.6f);
        Paint p = Style.fill(0xf2ffe08a);
        for (int k = 0; k < 6; k++) c.drawCircle(x + (float) Math.cos(k * 1.05 + rot) * s * 0.27f, y + (float) Math.sin(k * 1.05 + rot) * s * 0.27f, 1.1f, p);
    }

    private static void petal(Canvas c, float x, float y, float s, float rot, float squash) {
        Path p = new Path();
        p.moveTo(0, 1); p.cubicTo(-0.95f, 0.3f, -0.75f, -0.9f, -0.16f, -0.95f); p.lineTo(0, -0.72f); p.lineTo(0.16f, -0.95f);
        p.cubicTo(0.75f, -0.9f, 0.95f, 0.3f, 0, 1); p.close();
        shape(c, p, x, y, s, rot, squash, 0xffffe3ec, 0xfff08db0);
    }

    /** Lily of the valley: two leaves and an arching stem with its bells, in the outer corner. */
    private static void lily(Canvas c) {
        for (int k = 0; k < 2; k++) {
            Path p = new Path();
            if (k == 0) { p.moveTo(-6, 92); p.cubicTo(-20, 40, 10, 8, 78, 6); p.cubicTo(44, 26, 14, 50, -6, 92); }
            else { p.moveTo(-8, 96); p.cubicTo(-26, 60, -20, 24, 6, 4); p.cubicTo(10, 34, 6, 66, -8, 96); }
            p.close();
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setShader(new LinearGradient(0, 4, 30, 90, k == 0 ? 0xff6fb36a : 0xff4f9355, 0xff2f6a3e, Shader.TileMode.CLAMP));
            c.drawPath(p, f);
        }
        Path stem = new Path();
        stem.moveTo(-4, 80); stem.cubicTo(10, 26, 60, 10, 210, 17);
        c.drawPath(stem, Style.stroke(0xff7dbb6e, 2.4f));
        float[][] b = {{52, 22, 8.5f}, {78, 19, 8}, {104, 17, 7.5f}, {130, 16, 7}, {155, 16, 6}, {178, 16, 5}, {200, 17, 4}};
        for (float[] q : b) bell(c, q[0], q[1], q[2]);
    }

    private static void bell(Canvas c, float x, float y, float s) {
        c.drawLine(x, y, x, y + s * 0.5f, Style.stroke(0xff7dbb6e, 1.2f));
        Path p = new Path();
        p.moveTo(-0.25f, 0); p.cubicTo(-1, 0.1f, -0.85f, 1, -1, 1.45f); p.quadTo(-0.7f, 1.35f, -0.5f, 1.6f); p.quadTo(-0.25f, 1.35f, 0, 1.6f);
        p.quadTo(0.25f, 1.35f, 0.5f, 1.6f); p.quadTo(0.7f, 1.35f, 1, 1.45f); p.cubicTo(0.85f, 1, 1, 0.1f, 0.25f, 0); p.close();
        c.save();
        c.translate(x, y + s * 0.4f);
        c.scale(s, s);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(-1, 0, 1, 1.6f, 0xffffffff, Style.light ? 0xffb9cbbf : 0xffd5e2da, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
        c.restore();
    }

    private static final int[] FALL = {0xffd9772b, 0xffc24a22, 0xffe0a33a, 0xff9d3b22, 0xffb8642c};

    private static void leaf(Canvas c, float x, float y, float s, float rot, float squash, int col, boolean maple) {
        Path p = new Path();
        if (maple) {
            float[][] q = {{0.17f, -0.62f}, {0.40f, -0.74f}, {0.36f, -0.42f}, {0.88f, -0.44f}, {0.72f, -0.2f}, {0.96f, -0.02f}, {0.5f, 0.2f}, {0.55f, 0.42f}, {0.06f, 0.36f}, {0.035f, 0.95f}};
            p.moveTo(0, -1);
            for (float[] v : q) p.lineTo(v[0], v[1]);
            for (int i = q.length - 1; i >= 0; i--) p.lineTo(-q[i][0], q[i][1]);
        } else {
            p.moveTo(0, -1); p.cubicTo(0.62f, -0.5f, 0.56f, 0.4f, 0, 0.8f); p.cubicTo(-0.56f, 0.4f, -0.62f, -0.5f, 0, -1);
        }
        p.close();
        shape(c, p, x, y, s, rot, squash, col, dark(col));
        c.save();
        c.translate(x, y); c.rotate((float) Math.toDegrees(rot)); c.scale(s * squash, s);
        Paint v = Style.stroke(0x59ffe0b0, 0.05f);
        c.drawLine(0, -0.8f, 0, 0.75f, v);
        if (maple) { c.drawLine(0, 0.25f, 0.7f, -0.3f, v); c.drawLine(0, 0.25f, -0.7f, -0.3f, v); }
        c.restore();
    }

    private static void heart(Canvas c, float x, float y, float s, float rot, int a) {
        Path p = new Path();
        p.moveTo(0, 0.9f); p.cubicTo(-1.5f, -0.1f, -0.85f, -1.1f, 0, -0.42f); p.cubicTo(0.85f, -1.1f, 1.5f, -0.1f, 0, 0.9f); p.close();
        shape(c, p, x, y, s, rot, 1, a << 24 | 0xff8fa8, a << 24 | 0xd92c55);
    }

    private static void egg(Canvas c, float x, float y, float s, int col, float rot) {
        Path p = new Path();
        p.moveTo(0, -1.25f); p.cubicTo(0.62f, -1.25f, 1, -0.2f, 1, 0.25f); p.cubicTo(1, 0.85f, 0.55f, 1.2f, 0, 1.2f);
        p.cubicTo(-0.55f, 1.2f, -1, 0.85f, -1, 0.25f); p.cubicTo(-1, -0.2f, -0.62f, -1.25f, 0, -1.25f); p.close();
        shape(c, p, x, y, s, rot, 1, col, dark(col));
        c.save();
        c.translate(x, y); c.rotate((float) Math.toDegrees(rot)); c.scale(s, s);
        c.clipPath(p);
        Paint w = Style.stroke(0xd9ffffff, 0.13f);
        Path z = new Path();
        z.moveTo(-1.1f, 0.15f);
        for (int i = 0; i < 6; i++) z.lineTo(-0.9f + i * 0.4f, i % 2 == 0 ? -0.12f : 0.15f);
        c.drawPath(z, w);
        c.drawLine(-1.1f, 0.5f, 1.1f, 0.5f, w);
        c.drawLine(-1.1f, -0.5f, 1.1f, -0.5f, w);
        c.restore();
    }

    /** A cut-out paper fish. */
    private static void fish(Canvas c, float x, float y, float s, float rot, int col) {
        Path p = new Path();
        p.moveTo(-1.5f, 0); p.cubicTo(-0.9f, -0.85f, 0.2f, -0.8f, 0.85f, -0.12f); p.lineTo(1.5f, -0.62f); p.lineTo(1.32f, 0); p.lineTo(1.5f, 0.62f);
        p.lineTo(0.85f, 0.12f); p.cubicTo(0.2f, 0.8f, -0.9f, 0.85f, -1.5f, 0); p.close();
        shape(c, p, x, y, s, rot, 1, col, blend(col, 0xff8796a8, 0.25f));
        c.save();
        c.translate(x, y); c.rotate((float) Math.toDegrees(rot)); c.scale(s, s);
        Paint k = Style.stroke(0x8a3a4656, 0.07f);
        c.drawPath(p, Style.stroke(0x593a4656, 0.05f));
        c.drawArc(new RectF(-1.25f, -0.55f, -0.65f, 0.55f), -70, 140, false, k);
        for (int i = 0; i < 3; i++) c.drawArc(new RectF(-0.55f + i * 0.4f, -0.3f, -0.15f + i * 0.4f, 0.3f), -80, 160, false, k);
        c.drawCircle(-1.05f, -0.16f, 0.08f, Style.fill(0xff2a3340));
        c.restore();
    }

    private static void note(Canvas c, float x, float y, float s, float rot, int col, boolean pair) {
        c.save();
        c.translate(x, y); c.rotate((float) Math.toDegrees(rot)); c.scale(s, s);
        Paint f = Style.fill(col), l = Style.stroke(col, 0.2f);
        c.save(); c.translate(0, 0.6f); c.rotate(-20); c.drawOval(new RectF(-0.62f, -0.42f, 0.62f, 0.42f), f); c.restore();
        c.drawLine(0.52f, 0.5f, 0.52f, -1.5f, l);
        if (pair) {
            c.save(); c.translate(1.7f, 0.4f); c.rotate(-20); c.drawOval(new RectF(-0.62f, -0.42f, 0.62f, 0.42f), f); c.restore();
            c.drawLine(2.22f, 0.3f, 2.22f, -1.7f, l);
            c.drawLine(0.52f, -1.45f, 2.22f, -1.65f, Style.stroke(col, 0.42f));
        } else {
            Path p = new Path();
            p.moveTo(0.5f, -1.55f); p.cubicTo(0.6f, -0.9f, 1.5f, -0.9f, 1.15f, 0); p.cubicTo(1.2f, -0.6f, 0.8f, -0.7f, 0.5f, -0.8f); p.close();
            c.drawPath(p, f);
        }
        c.restore();
    }

    // ---- the scene ----

    /** Over CarPlay's map: gone by this height. */
    private static final float MAP_FADE = 400;

    /**
     * The backdrop, then what falls or flies: parked, behind the car and over its floor; driving,
     * over the sky and behind the road. mid is the free space between the panels. True while it
     * moves (draw again in FRAME_MS).
     */
    boolean scene(Canvas c, RectF mid, boolean driving) {
        int t = theme();
        if (t == Season.NONE || !full) return false;
        tick();
        float left = mid.left - 14, w = mid.width() + 28, cx = mid.centerX();
        c.save();
        c.clipRect(left, 0, left + w, Style.DESIGN_H);
        int key = (t * 2 + (Style.light ? 1 : 0)) * 2 + (driving ? 1 : 0);
        if (backdrop == null || backdropKey != key || backdrop.getWidth() != Math.round(w)) {
            backdropKey = key;
            backdrop = backdrop(t, Math.round(w), !driving);
        }
        c.drawBitmap(backdrop, left, 0, bmp);
        makeSprites(t);
        switch (t) {
            case Season.APRIL_FOOL: swim(c, left, w, sec, 7, 1); break;
            case Season.HALLOWEEN: bats(c, cx, sec); break;
            case Season.NEW_YEAR:
                burst(c, cx - 320, 150, 112, sec, 0, 0xffd27a, 0xfff0c8);
                burst(c, cx + 330, 135, 98, sec, 2.1f, 0x7cc4ff, 0xd8efff);
                burst(c, cx + 172, 72, 54, sec, 3.4f, 0xff8fb4, 0xffd3e0);
                burst(c, cx - 170, 70, 48, sec, 1.2f, 0xb79bff, 0xe5dbff);
                title.setColor(Style.FG);
                c.drawText(String.valueOf(year), cx, 232, title);
                sub.setColor(GlassPanel.soft());
                c.drawText("Bonne année", cx, 272, sub);
                break;
            case Season.BASTILLE:
                burst(c, cx - 320, 150, 108, sec, 0, 0x4f8cff, 0xb4d0ff);
                burst(c, cx, 128, 106, sec, 0.7f, Style.light ? 0x9aa7b8 : 0xffffff, 0xdfe8f5);
                burst(c, cx + 324, 150, 108, sec, 1.4f, 0xff4d57, 0xffb6ba);
                break;
            default: falling(c, t, left, w, false);
        }
        c.restore();
        return playing;
    }

    private void makeSprites(int t) {
        int key = t * 2 + (Style.light ? 1 : 0);
        if (spriteKey != key) { spriteKey = key; sprites = sprites(t); }
    }

    private boolean few;

    /** The things that fall; map: the few faint ones over CarPlay, for every decor. */
    private void falling(Canvas c, int t, float left, float w, boolean map) {
        few = map;
        switch (t) {
            case Season.WINTER: fall(c, left, w, sec, 95, 26, 46, 1.2f, 3.6f, 14, false); break;
            case Season.CHRISTMAS: fall(c, left, w, sec, 70, 22, 40, 1.2f, 3.4f, 14, false); break;
            case Season.SPRING: case Season.EASTER: fall(c, left, w, sec, 24, 24, 44, 5, 9, 46, true); break;
            case Season.MAY_DAY: fall(c, left, w, sec, 14, 18, 30, 6, 9, 36, true); break;
            case Season.AUTUMN: fall(c, left, w, sec, 15, 28, 52, 9, 17, 60, true); break;
            case Season.VALENTINE: fall(c, left, w, sec, 20, -30, -16, 5, 12, 26, false); break;
            case Season.MUSIC: fall(c, left, w, sec, 16, -34, -20, 8, 14, 40, false); break;
            case Season.SUMMER: fall(c, left, w, sec, 34, -12, -5, 2.5f, 6, 30, false); break;
            case Season.APRIL_FOOL: swim(c, left, w, sec, 3, 0.55f); break;
            case Season.HALLOWEEN: fall(c, left, w, sec, 15, 28, 52, 8, 14, 60, true); break;
            case Season.NEW_YEAR: fall(c, left, w, sec, 34, 10, 22, 2.5f, 6, 20, false); break;
            case Season.BASTILLE: fall(c, left, w, sec, 24, 24, 44, 3, 6, 30, true); break;
            default: break;
        }
        few = false;
    }

    /**
     * n things drifting down (or up, with a negative speed), each on its own path worked out from the
     * time alone. px/s from slow to fast, size from small to large, sway sideways; turn: tumbling.
     */
    private void fall(Canvas c, float left, float w, float sec, int n, float slow, float fast, float small, float large, float sway, boolean turn) {
        if (sprites.length == 0) return;
        float span = Style.DESIGN_H + 60;
        if (few) n = Math.round(n * 0.7f);
        for (int i = 0; i < n; i++) {
            float a = hash(i, 1), b = hash(i, 2), d = hash(i, 3), e = hash(i, 4);
            float near = d * d;                                   // most are small and far
            float y = (b * span + sec * (slow + (fast - slow) * near)) % span;
            if (y < 0) y += span;
            float x = left + a * w + sway * (float) Math.sin(sec * (0.35f + 0.4f * e) + e * 6.3f);
            float size = small + (large - small) * near;
            Bitmap s = sprites[i % sprites.length];
            float k = size * 2.4f / s.getWidth();
            m.reset();
            m.postTranslate(-s.getWidth() / 2f, -s.getHeight() / 2f);
            m.postScale(turn ? k * (0.45f + 0.55f * Math.abs((float) Math.cos(sec * (0.5f + e) + a * 6))) : k, k);
            if (turn) m.postRotate((sec * (12 + 30 * e) * (i % 2 == 0 ? 1 : -1) + a * 360) % 360);
            else m.postRotate((float) Math.sin(sec * 0.6f + e * 6) * 14);
            m.postTranslate(x, y - 30);
            float al = 0.45f + 0.5f * near;
            if (few) {
                if (y - 30 >= MAP_FADE) continue;
                al *= 0.75f * show * Math.min(1, 1.25f * (1 - Math.max(0, y - 30) / MAP_FADE));
            }
            bmp.setAlpha(Math.round(255 * al));
            c.drawBitmap(s, m, bmp);
        }
        bmp.setAlpha(255);
    }

    private void swim(Canvas c, float left, float w, float sec, int n, float al) {
        for (int i = 0; i < n; i++) {
            float a = hash(i, 5), b = hash(i, 6), e = hash(i, 7), span = w + 160;
            float x = left + w + 80 - (a * span + sec * (16 + 18 * e)) % span;
            float y = (n < 5 || i % 2 == 0 ? 60 + b * 200 : 560 + b * 90) + 8 * (float) Math.sin(sec * 0.9f + e * 6);
            Bitmap s = sprites[i % sprites.length];
            float k = (26 + 26 * e) * 2.4f / s.getWidth();
            m.reset();
            m.postTranslate(-s.getWidth() / 2f, -s.getHeight() / 2f);
            m.postScale(k, k);
            m.postRotate((float) Math.sin(sec * 1.4f + e * 6) * 5);
            m.postTranslate(x, y);
            bmp.setAlpha(Math.round(225 * al * (few ? show : 1)));
            c.drawBitmap(s, m, bmp);
        }
        bmp.setAlpha(255);
    }

    private void bats(Canvas c, float cx, float sec) {
        float[][] q = {{43, 128, 40, -7}, {170, 96, 27, 10}, {-160, 152, 31, 6}, {-240, 85, 19, -11}, {265, 172, 17, -6}, {-57, 222, 17, 9}};
        dot.setColor(Style.light ? 0xff3b3550 : 0xff07060d);
        for (int i = 0; i < q.length; i++) {
            c.save();
            c.translate(cx + q[i][0] + 16 * (float) Math.sin(sec * 0.35f + i * 1.7f), q[i][1] + 7 * (float) Math.sin(sec * 0.8f + i));
            c.rotate(q[i][3]);
            c.scale(q[i][2], q[i][2] * (0.82f + 0.18f * (float) Math.sin(sec * 5 + i * 2)));
            c.drawPath(batPath, dot);
            c.restore();
        }
    }

    /** One firework, again every BURST_S: opens fast, then falls a little and fades. Driving: held open. */
    private static final float BURST_S = 5.2f;

    private void burst(Canvas c, float x, float y, float radius, float at, float phase, int col, int pale) {
        float t = app.car.speed > 0 ? 1.2f : (at + phase) % BURST_S;
        if (t > 3.4f) return;
        float open = 1 - (float) Math.pow(1 - Math.min(1, t / 1.1f), 3), a = t < 1.4f ? 1 : Math.max(0, 1 - (t - 1.4f) / 2f);
        int n = radius > 80 ? 34 : 22;
        for (int k = 0; k < n; k++) {
            double an = k * 2 * Math.PI / n + (hash(k, 8) - 0.5) * 0.1;
            float len = radius * (0.78f + 0.22f * hash(k, 9)) * open, cos = (float) Math.cos(an), sin = (float) Math.sin(an);
            float drop = radius * 0.16f * open * open + Math.max(0, t - 1.1f) * 9;
            int cc = k % 2 == 0 ? col : Style.light ? col : pale;
            float px = x + cos * len * 0.42f, py = y + sin * len * 0.42f + drop * 0.2f;
            for (int q = 1; q <= 4; q++) {                       // brighter towards the tip
                float f = 0.42f + 0.58f * q / 4, nx = x + cos * len * f, ny = y + sin * len * f + drop * f * f;
                line.setColor(alpha(cc, a * 0.2f * q));
                line.setStrokeWidth(0.7f + 0.3f * q);
                c.drawLine(px, py, nx, ny, line);
                px = nx;
                py = ny;
            }
            dot.setColor(alpha(Style.light ? col : 0xffffff, a));
            c.drawCircle(px, py, 1.9f, dot);
        }
    }

    /** What stays put behind the car: light, the moon and, parked, what lies on the floor. Drawn once. */
    private static Bitmap backdrop(int t, int w, boolean parked) {
        Bitmap b = Bitmap.createBitmap(Math.max(1, w), 720, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float cx = w / 2f;
        boolean l = Style.light;
        Random r = new Random(t * 17L + 5);
        switch (t) {
            case Season.WINTER: case Season.CHRISTMAS:
                glow(c, cx, 60, 620, t == Season.WINTER ? 0x9fc0e6 : 0xffcf87, l ? 0.25f : 0.12f);
                floor(c, cx, l ? 0xffffff : 0xeaf2fc, l ? 0.8f : 0.4f);
                break;
            case Season.SPRING: case Season.EASTER:
                glow(c, cx, 50, 640, 0xf0a5bf, l ? 0.22f : 0.13f);
                floor(c, cx, 0xf3b6cb, 0.17f);
                for (int i = 0; parked && i < 26; i++) petal(c, cx + spot(r), u(r, 578, 652), u(r, 3.5f, 6), u(r, 0, 6.3f), 0.6f);
                if (t == Season.EASTER && parked) {
                    glow(c, cx + 390, 628, 70, 0x000000, 0.22f);
                    egg(c, cx + 362, 596, 25, 0xff8fc7e8, -0.12f);
                    egg(c, cx + 436, 600, 22, 0xfff4d58a, 0.14f);
                    egg(c, cx + 400, 607, 25, 0xfff2b6c6, 0.03f);
                }
                break;
            case Season.MAY_DAY:
                glow(c, cx, 50, 640, 0x8fd19a, l ? 0.25f : 0.13f);
                floor(c, cx, 0x8fd19a, 0.15f);
                break;
            case Season.SUMMER: {
                float sx = cx + 440;
                glow(c, sx, 10, 820, 0xffb347, l ? 0.42f : 0.36f);
                glow(c, sx, 10, 330, 0xffe0a0, 0.42f);
                Paint ray = new Paint(Paint.ANTI_ALIAS_FLAG);
                ray.setShader(new RadialGradient(sx, -10, 900, 0x14ffdc9a, 0x00ffdc9a, Shader.TileMode.CLAMP));
                for (int k = 0; k < 7; k++) {
                    double a = 2.05 + k * 0.17, q = 0.045 + 0.02 * (k % 3);
                    Path p = new Path();
                    p.moveTo(sx, -10);
                    p.lineTo(sx + (float) Math.cos(a - q) * 980, (float) Math.sin(a - q) * 980);
                    p.lineTo(sx + (float) Math.cos(a + q) * 980, (float) Math.sin(a + q) * 980);
                    p.close();
                    c.drawPath(p, ray);
                }
                floor(c, cx, 0xffbe62, 0.24f);
                break;
            }
            case Season.AUTUMN:
                glow(c, cx, 60, 640, 0xc9772e, l ? 0.22f : 0.15f);
                floor(c, cx, 0xc9772e, 0.2f);
                for (int i = 0; parked && i < 16; i++) leaf(c, cx + spot(r), u(r, 580, 650), u(r, 8, 13), u(r, 0, 6.3f), 0.55f, FALL[r.nextInt(5)], r.nextInt(5) < 3);
                break;
            case Season.VALENTINE:
                glow(c, cx, 80, 640, 0xe04a72, 0.18f);
                floor(c, cx, 0xe04a72, 0.2f);
                break;
            case Season.NEW_YEAR: glow(c, cx, 120, 620, 0x4b5bd0, 0.14f); floor(c, cx, 0xffd27a, 0.13f); break;
            case Season.BASTILLE: glow(c, cx, 110, 620, 0x3a5fd0, 0.13f); break;
            case Season.APRIL_FOOL: glow(c, cx, 60, 640, 0x4fb3d9, 0.16f); floor(c, cx, 0x4fb3d9, 0.18f); break;
            case Season.MUSIC: {
                glow(c, cx, 80, 640, 0x8a5bd6, 0.2f);
                floor(c, cx, 0x36b9ff, 0.2f);
                Paint s = Style.stroke(l ? 0x33505b6a : 0x24ffffff, 1.4f);
                for (int k = 0; k < 5; k++) {
                    Path p = new Path();
                    p.moveTo(0, 170 + k * 15);
                    p.cubicTo(w * 0.3f, 90 + k * 15, w * 0.6f, 250 + k * 15, w, 130 + k * 15);
                    c.drawPath(p, s);
                }
                break;
            }
            case Season.HALLOWEEN: {
                glow(c, cx, 300, 700, 0x5a2b86, l ? 0.2f : 0.26f);
                if (!l) glow(c, cx, 165, 330, 0xff9a3d, 0.3f);
                Paint moon = new Paint(Paint.ANTI_ALIAS_FLAG);
                moon.setShader(new RadialGradient(cx - 30, 140, 130, 0xffffe2b0, 0xffee9a47, Shader.TileMode.CLAMP));
                c.drawCircle(cx, 165, 92, moon);
                for (float[] q : new float[][]{{-45, 130, 20}, {25, 170, 27}, {-10, 212, 13}, {40, 115, 11}, {-55, 185, 10}}) glow(c, cx + q[0], q[1], q[2] * 1.3f, 0xc9742c, 0.42f);
                floor(c, cx, 0xff8a2a, 0.17f);
                for (int i = 0; parked && i < 24; i++) {
                    c.save();
                    c.translate(u(r, 40, w - 40), u(r, 590, 700));
                    c.scale(1, 0.2f);
                    glow(c, 0, 0, u(r, 110, 210), 0xa98fd0, l ? 0.18f : 0.13f);
                    c.restore();
                }
                if (!parked) break;
                pumpkin(c, cx + 385, 590, 31);
                pumpkin(c, cx + 448, 606, 20);
                break;
            }
            default: break;
        }
        // light, staves and mist fade out before the panels instead of stopping dead at their edge
        Paint fade = new Paint();
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        fade.setShader(new LinearGradient(0, 0, w, 0, new int[]{0, 0xffffffff, 0xffffffff, 0}, new float[]{0, 0.13f, 0.87f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, 720, fade);
        return b;
    }

    /** On the floor round the car, clear of the odometer. */
    private static float spot(Random r) {
        float x = u(r, 90, 400);
        return r.nextBoolean() ? x : -x;
    }

    private static void floor(Canvas c, float cx, int rgb, float a) {
        c.save();
        c.translate(cx, 520);
        c.scale(1, 0.34f);
        glow(c, 0, 0, 430, rgb, a);
        c.restore();
    }

    private static void pumpkin(Canvas c, float x, float y, float s) {
        glow(c, x, y, s * 3.2f, 0xff8a1f, 0.28f);
        c.save();
        c.translate(x, y);
        c.scale(s, s * 0.82f);
        c.drawRoundRect(new RectF(-0.1f, -1.32f, 0.1f, -0.87f), 0.05f, 0.05f, Style.fill(0xff4c6b34));
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (float[] q : new float[][]{{-0.62f, 0.5f}, {0.62f, 0.5f}, {-0.34f, 0.56f}, {0.34f, 0.56f}, {0, 0.52f}}) {
            f.setShader(new RadialGradient(q[0], -0.35f, 1.35f, 0xfff79a35, 0xff9c3f0c, Shader.TileMode.CLAMP));
            c.drawOval(new RectF(q[0] - q[1], -0.95f, q[0] + q[1], 0.95f), f);
        }
        Path p = new Path();
        for (int k = -1; k <= 1; k += 2) { p.moveTo(k * 0.2f, -0.12f); p.lineTo(k * 0.58f, -0.12f); p.lineTo(k * 0.42f, -0.45f); p.close(); }
        p.moveTo(-0.6f, 0.15f); p.cubicTo(-0.35f, 0.42f, 0.35f, 0.42f, 0.6f, 0.15f); p.lineTo(0.42f, 0.5f); p.cubicTo(0.2f, 0.68f, -0.2f, 0.68f, -0.42f, 0.5f); p.close();
        c.drawPath(p, Style.fill(0xffffe27a));
        c.restore();
    }

    private static Path bat() {
        Path p = new Path();
        p.moveTo(0, -0.12f); p.lineTo(0.07f, -0.28f); p.lineTo(0.12f, -0.1f);
        p.cubicTo(0.3f, -0.12f, 0.45f, -0.3f, 0.5f, -0.46f); p.cubicTo(0.8f, -0.42f, 1, -0.1f, 1.05f, 0.18f);
        p.cubicTo(0.9f, 0.02f, 0.75f, 0.02f, 0.66f, 0.16f); p.cubicTo(0.54f, 0.02f, 0.4f, 0.06f, 0.34f, 0.2f); p.cubicTo(0.22f, 0.1f, 0.1f, 0.16f, 0, 0.38f);
        p.cubicTo(-0.1f, 0.16f, -0.22f, 0.1f, -0.34f, 0.2f); p.cubicTo(-0.4f, 0.06f, -0.54f, 0.02f, -0.66f, 0.16f); p.cubicTo(-0.75f, 0.02f, -0.9f, 0.02f, -1.05f, 0.18f);
        p.cubicTo(-1, -0.1f, -0.8f, -0.42f, -0.5f, -0.46f); p.cubicTo(-0.45f, -0.3f, -0.3f, -0.12f, -0.12f, -0.1f); p.lineTo(-0.07f, -0.28f); p.close();
        return p;
    }

    /** The small things that move, each drawn once, 48 px. */
    private static Bitmap[] sprites(int t) {
        int n = t == Season.AUTUMN || t == Season.HALLOWEEN ? 6 : t == Season.BASTILLE ? 3 : t == Season.MUSIC ? 4 : t == Season.APRIL_FOOL ? 3 : 1;
        Bitmap[] all = new Bitmap[n];
        for (int i = 0; i < n; i++) {
            Bitmap b = Bitmap.createBitmap(t == Season.APRIL_FOOL ? 128 : 48, t == Season.APRIL_FOOL ? 64 : 48, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            float o = 24;
            switch (t) {
                case Season.WINTER: case Season.CHRISTMAS: glow(c, o, o, 23, Style.light ? 0x7f9dbd : 0xf2f7ff, 1); c.drawCircle(o, o, 11, Style.fill(Style.light ? 0xff8fabc8 : 0xfff2f7ff)); break;
                case Season.SUMMER: glow(c, o, o, 23, Style.light ? 0xe39a2a : 0xffd58a, 0.8f); c.drawCircle(o, o, 6, Style.fill(Style.light ? 0xffe8a53c : 0xfffff0cc)); break;
                case Season.SPRING: case Season.EASTER: petal(c, o, o, 20, 0, 1); break;
                case Season.MAY_DAY: bell(c, o, 6, 18); break;
                case Season.AUTUMN: leaf(c, o, o, 22, 0, 1, FALL[i % 5], i < 4); break;
                case Season.HALLOWEEN: leaf(c, o, o, 22, 0, 1, FALL[i % 5], i < 4); break;
                case Season.NEW_YEAR: glow(c, o, o, 23, Style.light ? 0xc48a1e : 0xffd27a, 0.8f); c.drawCircle(o, o, 6, Style.fill(Style.light ? 0xffc48a1e : 0xffffecc0)); break;
                case Season.BASTILLE: c.drawRoundRect(new RectF(10, 15, 38, 33), 4, 4, Style.fill(new int[]{0xff4f8cff, Style.light ? 0xffc3ccd8 : 0xffffffff, 0xffff4d57}[i])); break;
                case Season.VALENTINE: heart(c, o, o, 19, 0, 255); break;
                case Season.MUSIC: note(c, 17, 30, 12, 0, new int[]{0xff36b9ff, 0xffff6fa3, 0xffffc56b, 0xff7ddf9a}[i], false); break;
                case Season.APRIL_FOOL: fish(c, 64, 32, 38, 0, new int[]{0xfff7f1e3, 0xffbfe3f2, 0xfff6c9b0}[i]); break;
                default: break;
            }
            all[i] = b;
        }
        return all;
    }

    // ---- drawing helpers ----

    private static void shape(Canvas c, Path p, float x, float y, float s, float rot, float squash, int from, int to) {
        c.save();
        c.translate(x, y);
        c.rotate((float) Math.toDegrees(rot));
        c.scale(s * squash, s);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(-0.6f, -1, 0.6f, 1, from, to, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
        c.restore();
    }

    private static void glow(Canvas c, float x, float y, float radius, int rgb, float a) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(x, y, radius, new int[]{alpha(rgb, a), alpha(rgb, a * 0.42f), alpha(rgb, 0)}, new float[]{0, 0.35f, 1}, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, radius, p);
    }

    private static int alpha(int rgb, float a) { return Math.round(255 * Math.max(0, Math.min(1, a))) << 24 | rgb & 0xffffff; }
    private static int dark(int col) { return blend(col, 0xff000000, 0.3f); }

    private static int blend(int a, int b, float k) {
        int o = 0xff000000;
        for (int sh = 0; sh <= 16; sh += 8) o |= Math.round((a >> sh & 255) * (1 - k) + (b >> sh & 255) * k) << sh;
        return o;
    }

    private static float u(Random r, float from, float to) { return from + r.nextFloat() * (to - from); }

    /** 0..1, always the same for the same pair: a thing keeps its own path without storing it. */
    private static float hash(int i, int salt) {
        int h = (i + 1) * 0x9E3779B1 ^ salt * 0x85EBCA77;
        h = (h ^ h >>> 15) * 0x2C1B3C6D;
        h = (h ^ h >>> 12) * 0x297A2D39;
        return ((h ^ h >>> 15) & 0xffffff) / (float) 0x1000000;
    }
}
