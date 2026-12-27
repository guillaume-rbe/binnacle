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
    private static final float PANEL_L = 24, PANEL_R = 424, EDGE_H = 330, RIM_H = 130, EDGE_PAD = 24;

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
            int t = !OFF.equals(how) ? Season.today(d.get(Calendar.YEAR), month, d.get(Calendar.DAY_OF_MONTH)) : Season.NONE;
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
        // the next turn is written top left of the map: nothing falls over it
        c.clipRect(right + (w - PANEL_R - right) * 0.56f, 0, w - PANEL_R, MAP_FADE);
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
            case Season.NEW_YEAR: {
                rim(c, pw, Style.light ? 0xffb8862a : 0xffffd27a);
                int[] col = {0xffffc23d, 0xffff5f8f, 0xff43b4ff, 0xff9d7bff, 0xff46d08a};
                streamer(c, 8, 20, 200, 16, 9, col[1]);
                streamer(c, 20, 30, 150, 34, 7, col[2]);
                streamer(c, -4, 60, -8, 236, 7, col[3]);
                for (int i = 0; i < 70; i++) {                                         // confetti
                    boolean side = i % 3 == 0;
                    float q = r.nextFloat() * r.nextFloat(), x = side ? u(r, -20, 12) : 20 + q * (pw - 50), y = side ? 60 + q * 250 : u(r, 4, 42);
                    c.save(); c.translate(x, y); c.rotate(u(r, 0, 180)); c.drawRect(-3.4f, -2, 3.4f, 2, Style.fill(col[i % 5])); c.restore();
                }
                spark(c, 4, 34, 43, col[0]); spark(c, 84, 22, 25, col[1]); spark(c, 148, 24, 19, col[2]); spark(c, 204, 22, 14, col[3]);
                spark(c, -4, 118, 19, col[2]); spark(c, -5, 172, 14, col[1]);
                break;
            }
            case Season.SUMMER: rim(c, pw, Style.light ? 0xffe09a2c : 0xffffc56b); fronds(c); break;
            case Season.BASTILLE:
                tricolour(c, pw);
                pennants(c, pw);
                rosette(c, 4, 34, 34); rosette(c, -5, 128, 14); rosette(c, -6, 176, 10);
                break;
            case Season.SPRING: branch(c, pw); break;
            case Season.EASTER:
                branch(c, pw);
                egg(c, 206, 12, 11, 0xff8fc7e8, 0.10f);
                egg(c, 230, 13, 10, 0xfff2b6c6, -0.12f);
                egg(c, 252, 13, 10.5f, 0xfff4d58a, 0.05f);
                break;
            case Season.MAY_DAY: {
                Path stem = new Path();
                stem.moveTo(-8, 70); stem.cubicTo(-14, 130, -2, 190, -8, 262);
                c.drawPath(stem, Style.stroke(0xff7dbb6e, 2.8f));
                for (int i = 0; i < 6; i++) bell(c, i % 2 == 0 ? -10 : 0, 112 + i * 27, 11 - i * 1.1f);
                c.save(); c.translate(-6, 6); c.scale(1.38f, 1.3f); c.translate(6, -6);
                lily(c);
                c.restore();
                break;
            }
            case Season.AUTUMN: leaves(c, pw, 62, 1, FALL, r); break;
            case Season.HALLOWEEN: web(c); leaves(c, pw, 34, 0.85f, FALL, r); break;
            case Season.AURORA: rim(c, pw, Style.light ? 0xff1fa58a : 0xff5df0b8); veil(c, pw);
                stars(c, pw, 20, r); star(c, 6, 32, 30, 1); star(c, 70, 20, 15, 1); star(c, 132, 26, 10, 1); star(c, -5, 104, 13, 1); star(c, -6, 156, 9, 1);
                break;
            case Season.SPACE: rim(c, pw, Style.light ? 0xff7a62d6 : 0xffa995ff); stars(c, pw, 26, r);
                shape(c, disc(), 106, 22, 17, 0, 1, 0xffe9edf4, 0xff76839a);
                for (float[] v : new float[][]{{100, 17, 3.6f}, {111, 25, 4.4f}, {102, 28, 2.4f}}) c.drawCircle(v[0], v[1], v[2], Style.fill(0x40303c50));
                shape(c, disc(), 164, 24, 11, 0, 1, 0xff7ad0e8, 0xff2a5a8c);
                shape(c, disc(), -4, 118, 15, 0, 1, 0xffff9a78, 0xff9c3b4a);
                shape(c, disc(), -6, 170, 9, 0, 1, 0xffb9a2ff, 0xff5a3fa0);
                star(c, 206, 22, 10, 1); star(c, -4, 214, 9, 1);
                planet(c, 6, 34, 29);
                break;
            case Season.CITY: {
                rim(c, pw, Style.light ? 0xffb8862a : 0xffffd76a);
                Path bat = bat();
                glow(c, 6, 34, 62, 0xffe08a, 0.5f);                                 // the light in the sky
                c.save(); c.translate(6, 34); c.rotate(-10); c.scale(1.12f, 1); shape(c, disc(), 0, 0, 35, 0, 1, 0xfffff2b8, 0xffffcf5c); c.restore();
                float[][] q = {{6, 36, 35, -10}, {84, 24, 30, 8}, {150, 24, 22, -7}, {204, 24, 16, 8}, {248, 24, 11, -6}, {-5, 112, 17, -12}, {-4, 158, 13, 10}, {-6, 198, 9, -8}};
                for (int i = 0; i < q.length; i++) {
                    float[] v = q[i];
                    c.save(); c.translate(v[0], v[1]); c.rotate(v[3]); c.scale(v[2], v[2] * 1.15f);
                    c.drawPath(bat, Style.fill(i == 0 ? 0xff17141f : Style.light ? 0xff3b3550 : 0xff8b95bd));
                    c.restore();
                }
                break;
            }
            case Season.BALLOONS:
                cloud(c, 74, 32, 32, 0.95f); cloud(c, 176, 28, 27, 0.9f); cloud(c, pw - 62, 26, 24, 0.75f); cloud(c, 0, 206, 17, 0.9f);
                balloon(c, 126, 19, 17, 1); balloon(c, 232, 18, 13, 3); balloon(c, -5, 122, 14, 2);
                balloon(c, 5, 33, 27, 0);
                break;
            case Season.LANTERNS: {
                Path q = new Path();
                q.moveTo(20, 20); q.quadTo(pw / 2, 34, pw - 20, 20);
                c.drawPath(q, Style.stroke(0xff7a4a34, 1.6f));
                int n = Math.round(pw / 62);
                for (int i = 0; i < n; i++) { float f = (i + 0.5f) / n; lantern(c, 20 + f * (pw - 40), 33 + 14 * f * (1 - f) * 2, 11, i); }
                break;
            }
            case Season.FOREST:
                leaves(c, pw, 48, 0.95f, GREEN, r);
                for (int i = 0; i < 14; i++) { float x = u(r, 6, pw * 0.9f), y = u(r, 16, 32); glow(c, x, y, 13, 0xe8ff8a, 0.8f); c.drawCircle(x, y, 2, Style.fill(0xfff6ffcf)); }
                break;
            case Season.VALENTINE:
                for (int i = 0; i < 24; i++) {
                    float q = (float) Math.pow(r.nextFloat(), 1.5) * 0.9f;
                    heart(c, 16 + q * pw, 24 + u(r, -4, 5) + (q < 0.04f ? 9 : 0), u(r, 7, 14), u(r, -0.4f, 0.4f), 255);
                }
                for (int i = 0; i < 7; i++) heart(c, u(r, -8, 8), 60 + i * 30 + u(r, -8, 8), 12 - i * 1.1f, u(r, -0.4f, 0.4f), 255 - i * 22);
                break;
            case Season.APRIL_FOOL:
                fish(c, 30, 32, 31, -0.22f, 0xffffa07a);
                fish(c, 104, 22, 22, 0.12f, 0xff8fd3ee);
                fish(c, 164, 24, 17, -0.08f, 0xfff7e08a);
                fish(c, 212, 23, 13, 0.1f, 0xffc9b2f2);
                fish(c, -2, 112, 15, 1.35f, 0xff8fd3ee);
                fish(c, -5, 168, 12, 1.7f, 0xfff7e08a);
                for (int i = 0; i < 22; i++) {
                    boolean side = i % 3 == 0;
                    c.drawCircle(side ? u(r, -20, 8) : u(r, 60, pw * 0.75f), side ? u(r, 80, 250) : u(r, 6, 40), u(r, 1.6f, 4.4f), Style.stroke(Style.light ? 0xcc4a9cc4 : 0xccbfe9ff, 1.3f));
                }
                break;
            case Season.MUSIC: {
                int[] col = {0xff36b9ff, 0xffff6fa3, 0xffffb63f, 0xff4fce7c};
                Paint stave = Style.stroke(Style.light ? 0x80607090 : 0x80c8d4ee, 1.3f);
                for (int k = 0; k < 5; k++) {
                    Path p = new Path();
                    p.moveTo(-24, 14 + k * 6); p.cubicTo(pw * 0.25f, -4 + k * 6, pw * 0.5f, 26 + k * 6, pw * 0.86f, 8 + k * 6);
                    c.drawPath(p, stave);
                }
                float[][] q = {{4, 40, 21, -0.14f, 1, 1}, {74, 28, 15, 0.12f, 0, 0}, {118, 30, 15, -0.1f, 2, 1}, {184, 30, 13, 0.1f, 3, 0}, {226, 28, 12, -0.1f, 1, 1}, {282, 26, 10, 0.1f, 0, 0},
                        {-4, 112, 14, 0.15f, 2, 0}, {-8, 162, 12, -0.15f, 3, 0}, {-3, 208, 10, 0.1f, 0, 0}};
                for (float[] v : q) note(c, v[0], v[1], v[2], v[3], col[(int) v[4]], v[5] > 0);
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
        c.clipRect(-4, 18, pw + 4, RIM_H);
        // fades out down the sides
        int layer = c.saveLayer(-4, 0, pw + 4, RIM_H, null);
        c.drawRoundRect(new RectF(1, 25, pw - 1, 695), 31, 31, p);
        Paint fade = new Paint();
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        fade.setShader(new LinearGradient(0, 50, 0, RIM_H, 0xffffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        c.drawRect(-4, 0, pw + 4, RIM_H, fade);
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

    /** Leaves lying along the top, thick at the outer corner, and a few caught down the outer side. */
    private static void leaves(Canvas c, float pw, int n, float reach, int[] pal, Random r) {
        for (int i = n / 4; i > 0; i--) {
            float q = i / (n / 4f);
            leaf(c, u(r, -10, 7), 40 + q * q * 250, 20 - 9 * q + u(r, -2, 2), u(r, 0, 6.3f), u(r, 0.6f, 1), pal[r.nextInt(5)], pal == FALL && r.nextInt(5) < 3);
        }
        for (int i = 0; i < n; i++) {
            float q = (float) Math.pow(r.nextFloat(), 1.7) * reach;
            leaf(c, 10 + q * (pw - 20), 23 + u(r, -7, 6) + (q < 0.06f ? 12 : 0), u(r, 11, 21) * (1 - 0.3f * q), u(r, 0, 6.3f), u(r, 0.6f, 1), pal[r.nextInt(5)], pal == FALL && r.nextInt(5) < 3);
        }
    }

    /** Wide palm leaves and two hibiscus over the outer corner. */
    private static void fronds(Canvas c) {
        blade(c, -18, 6, 120, -4, 262, 30, 27, 0xff34a56e, 0xff17694a);
        blade(c, -18, 6, -10, 110, -2, 262, 24, 0xff34a56e, 0xff17694a);
        blade(c, -18, 4, 70, 4, 158, 44, 26, 0xff57d391, 0xff1f8a5a);
        blade(c, -20, 6, 6, 70, 8, 160, 24, 0xff57d391, 0xff1f8a5a);
        hibiscus(c, 6, 28, 21, 0.2f);
        hibiscus(c, 44, 17, 14, 1.1f);
    }

    /** One wide palm leaf, notched underneath, from its stalk by a control point to its tip. */
    private static void blade(Canvas c, float x0, float y0, float x1, float y1, float x2, float y2, float wide, int from, int to) {
        int n = 16;
        float[] x = new float[n + 1], y = new float[n + 1], nx = new float[n + 1], ny = new float[n + 1], k = new float[n + 1];
        float turn = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0) >= 0 ? 1 : -1;      // the notches hang on the inside of the bend
        for (int i = 0; i <= n; i++) {
            float t = i / (float) n, v = 1 - t;
            x[i] = v * v * x0 + 2 * v * t * x1 + t * t * x2;
            y[i] = v * v * y0 + 2 * v * t * y1 + t * t * y2;
            float dx = 2 * v * (x1 - x0) + 2 * t * (x2 - x1), dy = 2 * v * (y1 - y0) + 2 * t * (y2 - y1), d = Math.max(0.01f, (float) Math.hypot(dx, dy));
            nx[i] = -dy / d * turn;
            ny[i] = dx / d * turn;
            k[i] = wide * (float) Math.pow(Math.sin(Math.PI * (0.06 + 0.94 * t)), 0.65);
        }
        Path p = new Path();
        p.moveTo(x0, y0);
        for (int i = 1; i <= n; i++) p.lineTo(x[i] - nx[i] * k[i] * 0.42f, y[i] - ny[i] * k[i] * 0.42f);
        p.lineTo(x2, y2);
        for (int i = n - 1; i > 0; i--) {
            float m = i % 2 == 0 ? 0.28f : 1;
            int a = i % 2 == 0 ? i : Math.min(n, i + 1);                                // the points lean towards the tip
            p.lineTo(x[a] + nx[i] * k[i] * m, y[a] + ny[i] * k[i] * m);
        }
        p.close();
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(x0, y0, x2 + 0.1f, y2, to, from, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
        Path rib = new Path();
        rib.moveTo(x0, y0); rib.quadTo(x1, y1, x2, y2);
        c.drawPath(rib, Style.stroke(0x80e9ffd0, Math.max(1.2f, wide * 0.07f)));
    }

    private static void hibiscus(Canvas c, float x, float y, float s, float rot) {
        for (int k = 0; k < 5; k++) {
            double a = rot + k * Math.PI * 2 / 5;
            Path p = new Path();
            p.moveTo(0, 1); p.cubicTo(-1.1f, 0.4f, -1, -0.9f, 0, -1); p.cubicTo(1, -0.9f, 1.1f, 0.4f, 0, 1); p.close();
            shape(c, p, x + (float) Math.sin(a) * s * 0.55f, y - (float) Math.cos(a) * s * 0.55f, s * 0.55f, (float) a, 1, k % 2 == 0 ? 0xffff7f9f : 0xffff6a8e, 0xffd92f66);
        }
        c.drawCircle(x, y, s * 0.17f, Style.fill(0xff9c1f4a));
        float ex = x + s * 0.5f * (float) Math.cos(rot - 0.9f), ey = y + s * 0.5f * (float) Math.sin(rot - 0.9f);
        c.drawLine(x, y, ex, ey, Style.stroke(0xffffd35c, s * 0.09f));
        c.drawCircle(ex, ey, s * 0.09f, Style.fill(0xffffe88a));
    }

    /** One frond, from its stalk by a control point to its tip: a rib and its leaflets. */
    private static void frond(Canvas c, float x0, float y0, float x1, float y1, float x2, float y2, float len, int col, int deep) {
        Path rib = new Path();
        rib.moveTo(x0, y0); rib.quadTo(x1, y1, x2, y2);
        int n = Math.max(12, Math.round((float) Math.hypot(x2 - x0, y2 - y0) / 6));
        for (int side = -1; side <= 1; side += 2) {
            Paint f = Style.fill(side < 0 ? col : deep);
            for (int i = 1; i <= n; i++) {
                float t = i / (float) n, v = 1 - t;
                float x = v * v * x0 + 2 * v * t * x1 + t * t * x2, y = v * v * y0 + 2 * v * t * y1 + t * t * y2;
                float dx = 2 * v * (x1 - x0) + 2 * t * (x2 - x1), dy = 2 * v * (y1 - y0) + 2 * t * (y2 - y1), d = Math.max(0.01f, (float) Math.hypot(dx, dy));
                dx /= d; dy /= d;
                float l = len * (float) Math.pow(Math.sin(Math.PI * (0.14 + 0.8 * t)), 0.7);
                float ex = x + (dx * 0.75f - dy * side * 0.66f) * l, ey = y + (dy * 0.75f + dx * side * 0.66f) * l + l * 0.16f;
                float wide = len * 0.085f;
                Path q = new Path();
                q.moveTo(x - dx * wide, y - dy * wide);
                q.quadTo((x + ex) / 2 + dx * wide, (y + ey) / 2 + dy * wide - l * 0.06f, ex, ey);
                q.quadTo((x + ex) / 2 - dx * wide * 1.4f, (y + ey) / 2 - dy * wide * 1.4f, x + dx * wide, y + dy * wide);
                q.close();
                c.drawPath(q, f);
            }
        }
        c.drawPath(rib, Style.stroke(blend(col, 0xffe8e6a0, 0.35f), Math.max(1.2f, len * 0.055f)));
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

    private static void branch(Canvas c, float pw) {
        Path p = new Path();
        p.moveTo(-6, 88); p.cubicTo(4, 23, 60, 17, 150, 24);
        c.drawPath(p, Style.stroke(0xf25b4238, 4.2f));
        p.reset();
        p.moveTo(150, 24); p.cubicTo(200, 29, 230, 13, 286, 16);
        p.lineTo(pw - 50, 22);
        c.drawPath(p, Style.stroke(0xf25b4238, 2.4f));
        p.reset();
        p.moveTo(-6, 80); p.cubicTo(-12, 140, 6, 180, -2, 250);
        c.drawPath(p, Style.stroke(0xf25b4238, 3));
        float[][] f = {{-2, 246, 8, 1}, {2, 204, 11, 0.4f}, {-6, 166, 13, 1.3f}, {4, 128, 13, 2.2f}, {-6, 92, 16, 0.8f}, {3, 53, 18, 0.3f}, {30, 23, 21, 1}, {64, 16, 15, 2}, {96, 23, 18, 0.6f}, {148, 21, 15, 1.7f}, {pw - 116, 17, 14, 0.2f}, {pw - 84, 24, 12, 1.4f}, {pw - 50, 20, 10, 0.9f}};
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
        f.setShader(new LinearGradient(-1, 0, 1, 1.6f, 0xffffffff, Style.light ? 0xff9dbba6 : 0xffd5e2da, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
        if (Style.light) c.drawPath(p, Style.stroke(0xff4f8a5c, 1.1f / s));
        c.restore();
    }

    private static final int[] GREEN = {0xff4f9355, 0xff3c7d4a, 0xff6fb36a, 0xff2f6a3e, 0xff86b85e};

    private static void stars(Canvas c, float pw, int n, Random r) {
        for (int i = 0; i < n; i++) star(c, u(r, 4, pw - 4), u(r, 12, 34), u(r, 1.4f, i % 5 == 0 ? 6.5f : 3), 1);
    }

    /** A firework held open, drawn bold. */
    private static void spark(Canvas c, float x, float y, float s, int col) {
        glow(c, x, y, s * 1.2f, col, 0.4f);
        int n = s > 22 ? 18 : 12, tip = Style.light ? dark(col) : blend(col, 0xffffffff, 0.55f);
        Paint p = Style.stroke(col, Math.max(1.6f, s * 0.07f));
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < n; i++) {
            double a = i * 2 * Math.PI / n;
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a), l = s * (i % 2 == 0 ? 0.94f : 0.68f);
            c.drawLine(x + cos * s * 0.26f, y + sin * s * 0.26f, x + cos * l, y + sin * l, p);
            c.drawCircle(x + cos * l, y + sin * l, Math.max(1.6f, s * 0.07f), Style.fill(tip));
        }
        c.drawCircle(x, y, s * 0.1f, Style.fill(tip));
    }

    /** A paper streamer curling from one point to another. */
    private static void streamer(Canvas c, float x0, float y0, float x1, float y1, float wave, int col) {
        float d = (float) Math.hypot(x1 - x0, y1 - y0), dx = (x1 - x0) / d, dy = (y1 - y0) / d;
        Paint p = Style.stroke(col, 4);
        p.setStrokeCap(Paint.Cap.ROUND);
        Paint back = Style.stroke(dark(col), 4);
        float px = x0, py = y0;
        for (float t = 0; t <= d; t += 2) {
            float w = wave * (float) Math.sin(t / 8.5f), x = x0 + dx * t - dy * w, y = y0 + dy * t + dx * w;
            c.drawLine(px, py, x, y, Math.cos(t / 8.5f) > 0 ? p : back);
            px = x;
            py = y;
        }
    }

    /** Blue, white and red flags on a string along the top. */
    private static void pennants(Canvas c, float pw) {
        int[] f = {0xff2f6df0, 0xffffffff, 0xfff0404c};
        int n = Math.round((pw - 60) / 27);
        float w = (pw - 60) / n;
        for (int i = 0; i < n; i++) {
            float x = 40 + i * w, y = 23 + 5 * (float) Math.sin(Math.PI * (i + 0.5f) / n);
            Path p = new Path();
            p.moveTo(x + 1.5f, y); p.lineTo(x + w - 1.5f, y); p.lineTo(x + w / 2, y + 24); p.close();
            c.drawPath(p, Style.fill(f[i % 3]));
            if (Style.light && i % 3 == 1) c.drawPath(p, Style.stroke(0xffa9b6c6, 1.2f));
        }
    }

    /** A pleated tricolour rosette and its two ribbons. */
    private static void rosette(Canvas c, float x, float y, float s) {
        c.save();
        c.translate(x, y); c.scale(s, s);
        int[] f = {0xfff0404c, 0xffffffff, 0xff2f6df0};
        for (int k = -1; k <= 1; k += 2) {                                             // ribbons, down the outer side
            Path t = new Path();
            t.moveTo(-0.1f, 0.5f); t.lineTo(k * 0.34f - 0.42f, 1.95f); t.lineTo(k * 0.34f - 0.16f, 1.76f); t.lineTo(k * 0.34f + 0.1f, 1.95f); t.lineTo(0.35f, 0.5f); t.close();
            c.drawPath(t, Style.fill(k < 0 ? 0xff2f6df0 : 0xfff0404c));
        }
        float[] ring = {1, 0.72f, 0.44f};
        for (int k = 0; k < 3; k++) {
            int n = 20;
            Path p = new Path();
            for (int i = 0; i <= n; i++) {
                double a = i * 2 * Math.PI / n, m = a - Math.PI / n;
                float q = ring[k], ex = q * (float) Math.cos(a), ey = q * (float) Math.sin(a);
                if (i == 0) p.moveTo(ex, ey); else p.quadTo(q * 1.1f * (float) Math.cos(m), q * 1.1f * (float) Math.sin(m), ex, ey);
            }
            p.close();
            c.drawPath(p, Style.fill(f[k]));
            Paint fold = Style.stroke(0x26000000, 0.03f);
            for (int i = 0; i < n; i++) { double a = i * 2 * Math.PI / n; c.drawLine(0, 0, ring[k] * (float) Math.cos(a), ring[k] * (float) Math.sin(a), fold); }
        }
        c.drawCircle(-0.12f, -0.14f, 0.12f, Style.fill(0x59ffffff));
        c.restore();
    }

    /** The northern lights hanging over the top and the outer side of the glass. */
    private static void veil(Canvas c, float pw) {
        int[] col = {0x2ee6a0, 0x46d8e0, 0x9a6bff};
        for (int k = 2; k >= 0; k--) for (int x = -24; x < pw; x += 3) {
            float a = (Style.light ? 0.75f : 0.62f) * (0.6f + 0.4f * (float) Math.sin(x / 13f + k * 2)) * Math.min(1, (pw - x) / 120f);
            float low = 40 + 9 * (float) Math.sin(x / 31f + k * 1.8f);
            Paint p = new Paint();
            p.setShader(new LinearGradient(0, -6, 0, low, new int[]{alpha(0x9a6bff, a * 0.5f), alpha(col[k], a), alpha(col[k], 0)}, new float[]{0, 0.62f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(x, 0, x + 3, low, p);
        }
        for (int k = 1; k >= 0; k--) for (int y = 40; y < 280; y += 3) {
            float a = 0.55f * (0.6f + 0.4f * (float) Math.sin(y / 13f + k * 2)) * (1 - y / 280f), in = 12 + 7 * (float) Math.sin(y / 27f + k * 1.8f);
            Paint p = new Paint();
            p.setShader(new LinearGradient(-24, 0, in, 0, alpha(col[k], a), alpha(col[k], 0), Shader.TileMode.CLAMP));
            c.drawRect(-24, y, in, y + 3, p);
        }
    }

    /** A four-pointed star. */
    private static void star(Canvas c, float x, float y, float s, float a) {
        int rgb = Style.light ? 0x7d90b8 : 0xf2f6ff;
        glow(c, x, y, s * 1.8f, rgb, 0.4f * a);
        Path p = new Path();
        p.moveTo(0, -1); p.quadTo(0.12f, -0.12f, 1, 0); p.quadTo(0.12f, 0.12f, 0, 1); p.quadTo(-0.12f, 0.12f, -1, 0); p.quadTo(-0.12f, -0.12f, 0, -1); p.close();
        shape(c, p, x, y, s, 0, 1, alpha(rgb, a), alpha(rgb, a));
    }

    private static void planet(Canvas c, float x, float y, float s) {
        c.save();
        c.translate(x, y); c.rotate(-18); c.scale(s, s);
        Paint ring = Style.stroke(0xffe2c391, 0.13f), thin = Style.stroke(0xb3b7a2e8, 0.07f);
        RectF o = new RectF(-1.85f, -0.5f, 1.85f, 0.5f), o2 = new RectF(-1.6f, -0.4f, 1.6f, 0.4f);
        c.drawArc(o, 180, 180, false, ring);
        c.drawArc(o2, 180, 180, false, thin);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(-0.7f, -0.8f, 0.8f, 0.8f, 0xffffc58f, 0xff8b4a86, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, 1, f);
        Path disc = new Path();
        disc.addCircle(0, 0, 1, Path.Direction.CW);
        c.save();
        c.clipPath(disc);
        for (int i = 0; i < 4; i++) c.drawLine(-1, -0.55f + i * 0.36f, 1, -0.5f + i * 0.36f, Style.stroke(i % 2 == 0 ? 0x30fff0dc : 0x3052204f, 0.14f));
        c.restore();
        c.drawArc(o, 0, 180, false, ring);
        c.drawArc(o2, 0, 180, false, thin);
        c.restore();
    }

    private static void cloud(Canvas c, float x, float y, float s, float a) {
        Path p = new Path();
        for (float[] q : new float[][]{{-0.95f, 0.05f, 0.34f}, {-0.42f, -0.16f, 0.5f}, {0.22f, -0.1f, 0.44f}, {0.8f, 0.06f, 0.32f}}) {
            Path o = new Path();
            o.addCircle(x + q[0] * s, y + q[1] * s, q[2] * s, Path.Direction.CW);
            p.op(o, Path.Op.UNION);
        }
        Path base = new Path();
        base.addRoundRect(new RectF(x - 1.25f * s, y - 0.08f * s, x + 1.1f * s, y + 0.38f * s), 0.23f * s, 0.23f * s, Path.Direction.CW);
        p.op(base, Path.Op.UNION);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(0, y - 0.6f * s, 0, y + 0.4f * s, alpha(0xffffff, a), alpha(Style.light ? 0xb9c8dc : 0x8296b4, a), Shader.TileMode.CLAMP));
        c.drawPath(p, f);
    }

    private static final int[][] SILK = {{0xffff6b5e, 0xfffff0dc}, {0xff36a3e0, 0xfffff0dc}, {0xffffb648, 0xffe2553f}, {0xff7b62d8, 0xffffc9dd}};

    /** A hot-air balloon; x, y: the middle of the envelope, s its radius. */
    private static void balloon(Canvas c, float x, float y, float s, int k) {
        c.save();
        c.translate(x, y); c.scale(s, s);
        Path p = new Path();
        p.moveTo(0, -1); p.cubicTo(0.62f, -1, 1, -0.55f, 1, -0.05f); p.cubicTo(1, 0.5f, 0.42f, 0.85f, 0.2f, 1.22f); p.lineTo(-0.2f, 1.22f);
        p.cubicTo(-0.42f, 0.85f, -1, 0.5f, -1, -0.05f); p.cubicTo(-1, -0.55f, -0.62f, -1, 0, -1); p.close();
        c.save();
        c.clipPath(p);
        float[] at = {-1.02f, -0.72f, -0.26f, 0.26f, 0.72f, 1.02f};
        for (int i = 0; i < 5; i++) {
            Path g = new Path();
            g.moveTo(0, -1.05f); g.cubicTo(at[i], -0.95f, at[i] * 1.05f, 0.35f, at[i] * 0.2f, 1.25f); g.lineTo(at[i + 1] * 0.2f, 1.25f); g.cubicTo(at[i + 1] * 1.05f, 0.35f, at[i + 1], -0.95f, 0, -1.05f); g.close();
            c.drawPath(g, Style.fill(SILK[k % 4][i % 2]));
        }
        Paint sh = new Paint();
        sh.setShader(new LinearGradient(-1, -0.4f, 1, 0.4f, 0x26ffffff, 0x66100a20, Shader.TileMode.CLAMP));
        c.drawRect(-1.1f, -1.1f, 1.1f, 1.3f, sh);
        c.restore();
        Paint rope = Style.stroke(0xffc9b79c, 0.035f);
        c.drawLine(-0.19f, 1.22f, -0.14f, 1.5f, rope);
        c.drawLine(0.19f, 1.22f, 0.14f, 1.5f, rope);
        c.drawRoundRect(new RectF(-0.17f, 1.5f, 0.17f, 1.76f), 0.05f, 0.05f, Style.fill(0xff8a5a38));
        c.restore();
    }

    private static void lantern(Canvas c, float x, float y, float s, int k) {
        glow(c, x, y, s * 2, 0xff9c3a, 0.5f);
        Path p = new Path();
        p.moveTo(-0.62f, -0.9f); p.quadTo(0, -1.08f, 0.62f, -0.9f); p.cubicTo(0.95f, -0.3f, 0.72f, 0.5f, 0.5f, 0.95f); p.lineTo(-0.5f, 0.95f); p.cubicTo(-0.72f, 0.5f, -0.95f, -0.3f, -0.62f, -0.9f); p.close();
        shape(c, p, x, y, s, 0, 1, k % 3 == 1 ? 0xffe8553a : 0xffe9792c, k % 3 == 1 ? 0xffffb066 : 0xffffd98a);
        glow(c, x, y + s * 0.55f, s * 0.7f, 0xfff3c4, 0.9f);
        c.drawLine(x - s * 0.5f, y + s * 0.95f, x + s * 0.5f, y + s * 0.95f, Style.stroke(0xff8a3f1c, s * 0.12f));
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
            case Season.AURORA: twinkle(c, left, w, sec, 46); break;
            case Season.SPACE: twinkle(c, left, w, sec, 64); break;
            case Season.CITY: bats(c, cx - 40, sec); break;
            case Season.BALLOONS: balloons(c, cx, sec); break;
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
            case Season.WINTER: fall(c, left, w, sec, 130, 26, 52, 1.4f, 5.5f, 14, false); break;
            case Season.CHRISTMAS: fall(c, left, w, sec, 100, 22, 46, 1.4f, 5, 14, false); break;
            case Season.SPRING: case Season.EASTER: fall(c, left, w, sec, 44, 24, 48, 6, 15, 46, true); break;
            case Season.MAY_DAY: fall(c, left, w, sec, 24, 18, 32, 7, 14, 36, true); break;
            case Season.AUTUMN: fall(c, left, w, sec, 34, 28, 58, 11, 30, 60, true); break;
            case Season.VALENTINE: fall(c, left, w, sec, 34, -34, -16, 7, 24, 26, false); break;
            case Season.MUSIC: fall(c, left, w, sec, 26, -36, -20, 10, 24, 40, false); break;
            case Season.SUMMER: fall(c, left, w, sec, 34, -12, -5, 2.5f, 6, 30, false); break;
            case Season.APRIL_FOOL: swim(c, left, w, sec, 3, 0.55f); break;
            case Season.HALLOWEEN: fall(c, left, w, sec, 22, 28, 54, 9, 22, 60, true); break;
            case Season.NEW_YEAR: fall(c, left, w, sec, 34, 10, 22, 2.5f, 6, 20, false); break;
            case Season.BASTILLE: fall(c, left, w, sec, 24, 24, 44, 3, 6, 30, true); break;
            case Season.LANTERNS: fall(c, left, w, sec, 30, -34, -12, 9, 34, 22, false); break;
            case Season.FOREST: fall(c, left, w, sec, 46, -14, -4, 5, 15, 60, false); break;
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

    /** Stars that breathe, and now and then a shooting one. */
    private void twinkle(Canvas c, float left, float w, float sec, int n) {
        int rgb = Style.light ? 0x7d90b8 : 0xf2f6ff;
        for (int i = 0; i < n; i++) {
            float a = 0.35f + 0.6f * Math.abs((float) Math.sin(sec * (0.3f + 0.6f * hash(i, 11)) + 6 * hash(i, 12)));
            float x = left + w * hash(i, 13), y = 255 * hash(i, 14), s = 0.8f + 1.7f * hash(i, 15) * hash(i, 15);
            dot.setColor(alpha(rgb, a * 0.3f));
            c.drawCircle(x, y, s * 2.4f, dot);
            dot.setColor(alpha(rgb, a));
            c.drawCircle(x, y, s, dot);
        }
        float at = sec % 6.5f;
        if (at > 1.1f || app.car.speed > 0) return;
        int k = (int) (sec / 6.5f);
        float x = left + w * (0.35f + 0.5f * hash(k, 16)) - 330 * at, y = 30 + 70 * hash(k, 17) + 120 * at, a = (float) Math.sin(Math.PI * at / 1.1f);
        for (int q = 0; q < 8; q++) {
            line.setColor(alpha(rgb, a * (1 - q / 8f)));
            line.setStrokeWidth(2.6f - q * 0.25f);
            c.drawLine(x + q * 15, y - q * 5.5f, x + (q + 1) * 15, y - (q + 1) * 5.5f, line);
        }
    }

    private void balloons(Canvas c, float cx, float sec) {
        float[][] q = {{-330, 150, 74, 0}, {300, 118, 58, 1}, {412, 238, 34, 2}, {-150, 78, 32, 3}, {130, 66, 24, 0}};
        for (int i = 0; i < q.length; i++) {
            Bitmap s = sprites[(int) q[i][3] % sprites.length];
            float k = q[i][2] / 74;
            m.reset();
            m.postTranslate(-s.getWidth() / 2f, -84);
            m.postScale(k, k);
            m.postRotate((float) Math.sin(sec * 0.5f + i) * 2.5f);
            m.postTranslate(cx + q[i][0] + 26 * (float) Math.sin(sec * 0.09f + i * 1.9f), q[i][1] + 9 * (float) Math.sin(sec * 0.4f + i * 1.3f));
            c.drawBitmap(s, m, bmp);
        }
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
                for (int i = 0; parked && i < 60; i++) petal(c, cx + spot(r), u(r, 570, 660), u(r, 4, 9), u(r, 0, 6.3f), 0.6f);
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
                // the sun setting on the sea, behind the car or at the end of the road
                float hy = 262;
                glow(c, cx, hy, 620, 0xff9a4a, l ? 0.42f : 0.36f);
                glow(c, cx, hy, 260, 0xffc26a, 0.4f);
                Paint sun = new Paint(Paint.ANTI_ALIAS_FLAG);
                sun.setShader(new LinearGradient(0, hy - 122, 0, hy, 0xffffe39a, 0xffff7d4d, Shader.TileMode.CLAMP));
                c.save();
                c.clipRect(0, 0, w, hy);
                c.drawCircle(cx, hy, 122, sun);
                c.restore();
                Paint sea = new Paint();
                sea.setShader(new LinearGradient(0, hy, 0, hy + 190, l ? 0x8c5fb4d6 : 0x8c1f6f92, l ? 0x005fb4d6 : 0x001f6f92, Shader.TileMode.CLAMP));
                c.drawRect(0, hy, w, hy + 190, sea);
                Paint glint = Style.stroke(0, 2.4f);
                glint.setStrokeCap(Paint.Cap.ROUND);
                for (int i = 0; i < 70; i++) {
                    float q = r.nextFloat(), y = hy + 5 + q * q * 150, x = cx + (r.nextFloat() + r.nextFloat() - 1) * (150 + 380 * q), len = u(r, 8, 26) * (0.6f + q);
                    glint.setColor(alpha(i % 3 == 0 ? 0xffffff : 0xffc27a, (l ? 0.7f : 0.45f) * (1 - 0.7f * q)));
                    c.drawLine(x - len, y, x + len, y, glint);
                }
                if (parked) floor(c, cx, 0xe8b878, l ? 0.5f : 0.34f);
                break;
            }
            case Season.AUTUMN:
                glow(c, cx, 60, 640, 0xc9772e, l ? 0.22f : 0.15f);
                floor(c, cx, 0xc9772e, 0.2f);
                for (int i = 0; parked && i < 74; i++) leaf(c, cx + spot(r), u(r, 572, 668), u(r, 9, 19), u(r, 0, 6.3f), 0.55f, FALL[r.nextInt(5)], r.nextInt(5) < 3);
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
                pumpkin(c, cx + 392, 582, 44);
                pumpkin(c, cx + 470, 610, 28);
                pumpkin(c, cx - 440, 600, 34);
                break;
            }
            case Season.AURORA: {
                int[] col = {0x3df0a8, 0x46d8e0, 0x9a6bff};
                for (int k = 2; k >= 0; k--) for (int x = 0; x < w; x += 5) {
                    float y = 205 - k * 32 + 34 * (float) Math.sin(x / 165f + k * 2.1f) + 13 * (float) Math.sin(x / 57f + k);
                    float h = 130 + 46 * (float) Math.sin(x / 90f + k * 1.7f), a = (l ? 0.42f : 0.34f) * (0.62f + 0.38f * (float) Math.sin(x / 23f + k * 3));
                    Paint p = new Paint();
                    p.setShader(new LinearGradient(0, y - h, 0, y + 22, new int[]{alpha(0x9a6bff, 0), alpha(col[k], a * 0.55f), alpha(col[k], a), alpha(col[k], 0)}, new float[]{0, 0.5f, 0.86f, 1}, Shader.TileMode.CLAMP));
                    c.drawRect(x, y - h, x + 5, y + 22, p);
                }
                hills(c, w, 262, 88, l ? 0xff9db4c8 : 0xff22384c, r);
                hills(c, w, 276, 48, l ? 0xff7f9ab2 : 0xff15273a, r);
                floor(c, cx, 0x3df0a8, 0.22f);
                break;
            }
            case Season.BALLOONS:
                glow(c, cx, 262, 640, 0xffa76b, l ? 0.36f : 0.26f);
                cloud(c, cx - 210, 214, 62, l ? 0.9f : 0.24f);
                cloud(c, cx + 180, 190, 74, l ? 0.9f : 0.22f);
                cloud(c, cx - 440, 60, 50, l ? 0.8f : 0.18f);
                hills(c, w, 264, 64, l ? 0xffb6c7a8 : 0xff2f4a4c, r);
                hills(c, w, 280, 36, l ? 0xff94ad88 : 0xff1e3638, r);
                floor(c, cx, 0xffa76b, 0.2f);
                break;
            case Season.CITY: city(c, w, r); floor(c, cx, 0xffd76a, 0.18f); break;
            case Season.SPACE:
                glow(c, cx - 200, 120, 460, 0x6a4bd8, l ? 0.24f : 0.32f);
                glow(c, cx + 240, 170, 420, 0x2f7fd0, l ? 0.2f : 0.24f);
                glow(c, cx + 40, 60, 260, 0xd85a9a, 0.16f);
                planet(c, cx + 300, 132, 72);
                shape(c, disc(), cx - 330, 116, 34, 0, 1, 0xffe9edf4, 0xff76839a);
                for (float[] q : new float[][]{{-342, 106, 7}, {-320, 124, 9}, {-338, 134, 5}}) c.drawCircle(cx + q[0], q[1], q[2], Style.fill(0x33303c50));
                shape(c, disc(), cx - 120, 60, 13, 0, 1, 0xff7ad0e8, 0xff2a5a8c);
                floor(c, cx, 0x8a6bff, 0.24f);
                break;
            case Season.LANTERNS:
                glow(c, cx, 230, 640, 0xff8a3a, l ? 0.26f : 0.22f);
                hills(c, w, 266, 70, l ? 0xffd2b7a6 : 0xff33283a, r);
                hills(c, w, 280, 36, l ? 0xffbd9c8a : 0xff231c2c, r);
                floor(c, cx, 0xff9c3a, 0.26f);
                break;
            case Season.FOREST:
                glow(c, cx + 60, 120, 520, 0xb8d8a0, l ? 0.28f : 0.16f);
                shape(c, disc(), cx + 60, 118, 54, 0, 1, 0xfffbf6df, 0xffd9d3b0);
                for (int k = 0; k < 2; k++) for (int i = 0; i < 15; i++) {
                    float x = w * (i + 0.5f * k) / 14f, h = u(r, 90, 170) - k * 30;
                    if (Math.abs(x - cx - 60) < 110) h *= 0.55f;
                    pine(c, x, 300 + k * 14, h, k == 0 ? (l ? 0xff9db8a4 : 0xff25423f) : (l ? 0xff7c9c86 : 0xff1a322f));
                }
                floor(c, cx, 0xc8f07a, 0.2f);
                break;
            default: break;
        }
        // light, staves and mist fade out before the panels instead of stopping dead at their edge
        Paint fade = new Paint();
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        fade.setShader(new LinearGradient(0, 0, w, 0, new int[]{0, 0xffffffff, 0xffffffff, 0}, new float[]{0, 0.13f, 0.87f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, 720, fade);
        sides(c, t, w, parked, r);
        return b;
    }

    /** The big pieces on both sides, next to the panels: clear of the car and of the road. */
    private static void sides(Canvas c, int t, int w, boolean parked, Random r) {
        float ground = parked ? 590 : 430;
        for (int side = 0; side < 2; side++) {
            c.save();
            if (side == 1) { c.translate(w, 0); c.scale(-1, 1); }
            switch (t) {
                case Season.SUMMER:
                    if (side == 0 || !parked) {
                        palm(c, 52, ground, 150, side == 0 ? 150 : 190, side == 0 ? 172 : 140);
                        palm(c, 14, ground + 14, 40, side == 0 ? 262 : 280, 112);
                    } else {
                        palm(c, 40, 470, 96, 170, 140);
                        parasol(c, 112, 618, 100);
                    }
                    break;
                case Season.WINTER: case Season.CHRISTMAS:
                    fir(c, 128, ground - 16, side == 0 ? 190 : 160, t == Season.CHRISTMAS && side == 1, r);
                    fir(c, 52, ground, side == 0 ? 270 : 310, t == Season.CHRISTMAS, r);
                    c.save();                               // the snow they stand in
                    c.translate(70, ground + 4);
                    c.scale(1, 0.16f);
                    glow(c, 0, 0, 170, Style.light ? 0xffffff : 0xdfeaf7, 0.95f);
                    c.restore();
                    break;
                case Season.FOREST:
                    pine(c, 150, ground - 20, side == 0 ? 230 : 190, Style.light ? 0xff5f8a6c : 0xff24493f);
                    pine(c, 54, ground, side == 0 ? 330 : 380, Style.light ? 0xff47745a : 0xff2d5a4a);
                    break;
                case Season.AUTUMN: case Season.SPRING: case Season.EASTER: limb(c, t == Season.AUTUMN, side == 0 ? 1 : 0.84f, r); break;
                default: break;
            }
            c.restore();
        }
    }

    private static Path disc() {
        Path p = new Path();
        p.addCircle(0, 0, 1, Path.Direction.CW);
        return p;
    }

    /** A line of hills standing on y, melting into the ground below it. */
    private static void hills(Canvas c, int w, float y, float high, int col, Random r) {
        float a = u(r, 0, 6), b = u(r, 0, 6);
        Path p = new Path();
        p.moveTo(0, y + 130);
        for (int x = 0; x <= w; x += 8) p.lineTo(x, y - high * (0.5f + 0.3f * (float) Math.sin(x / 118f + a) + 0.2f * (float) Math.sin(x / 47f + b)));
        p.lineTo(w, y + 130);
        p.close();
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new LinearGradient(0, y, 0, y + 130, col, col & 0xffffff, Shader.TileMode.CLAMP));
        c.drawPath(p, f);
    }

    /** A plain fir, no snow. */
    private static void pine(Canvas c, float x, float y, float h, int col) {
        c.drawRect(x - h * 0.025f, y - h * 0.12f, x + h * 0.025f, y, Style.fill(blend(col, 0xff4a3222, 0.6f)));
        for (int k = 0; k < 5; k++) {
            float top = y - h * (0.42f + 0.145f * k), low = y - h * (0.08f + 0.165f * k), half = h * (0.29f - 0.05f * k);
            Path p = new Path();
            p.moveTo(x, top); p.quadTo(x + half * 0.35f, (top + low) / 2, x + half, low); p.quadTo(x, low + h * 0.05f, x - half, low); p.quadTo(x - half * 0.35f, (top + low) / 2, x, top); p.close();
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setShader(new LinearGradient(x - half, 0, x + half, 0, blend(col, 0xffcfe8b0, 0.14f), dark(col), Shader.TileMode.CLAMP));
            c.drawPath(p, f);
        }
    }

    /** The town at night, a searchlight and a bat in its light: the dash is called Batmobile. */
    private static void city(Canvas c, int w, Random r) {
        boolean l = Style.light;
        float cx = w / 2f, sx = cx + 232, sy = 104, base = 300;
        glow(c, cx, 290, 620, 0xffb45c, l ? 0.26f : 0.2f);
        Path beam = new Path();
        beam.moveTo(cx - 250, 250); beam.lineTo(sx - 30, sy - 74); beam.lineTo(sx + 34, sy + 72); beam.lineTo(cx - 238, 254); beam.close();
        Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
        light.setShader(new LinearGradient(cx - 244, 252, sx, sy, l ? 0x99ffd76a : 0x73ffe9a8, l ? 0x33ffd76a : 0x1fffe9a8, Shader.TileMode.CLAMP));
        c.drawPath(beam, light);
        glow(c, sx, sy, 150, 0xffe08a, 0.45f);
        c.save();
        c.translate(sx, sy); c.rotate(-10); c.scale(1.28f, 1);
        shape(c, disc(), 0, 0, 74, 0, 1, 0xfffff2b8, 0xffffcf5c);
        c.restore();
        c.save();
        c.translate(sx, sy + 4); c.rotate(-10); c.scale(76, 88);
        c.drawPath(bat(), Style.fill(0xff17141f));
        c.restore();
        for (int row = 0; row < 2; row++) {
            int col = row == 0 ? (l ? 0xffb4c0d0 : 0xff25324a) : (l ? 0xff93a3b8 : 0xff18233a);
            float x = -10;
            while (x < w) {
                float bw = u(r, 44, 84), mid = Math.abs(x + bw / 2 - cx) / cx, h = (row == 0 ? 60 : 24) + u(r, 0, 70) + 60 * mid;
                if (x < sx + 110 && x + bw > sx - 110) h = Math.min(h, 72 + (h % 34));      // the light stays in view
                float top = base - h;
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setShader(new LinearGradient(0, base - 10, 0, base + 120, col, col & 0xffffff, Shader.TileMode.CLAMP));
                c.drawRect(x, top, x + bw - 3, base + 120, f);
                if (r.nextInt(3) == 0) c.drawRect(x + bw * 0.45f, top - 22, x + bw * 0.45f + 3, top, f);
                Paint win = Style.fill(0);
                for (float y = top + 10; y < base + 30; y += 13) for (float q = x + 8; q < x + bw - 14; q += 12) {
                    if (r.nextInt(5) > 1) continue;
                    win.setColor(alpha(l ? 0xfff6d8 : 0xffd98a, u(r, 0.35f, 0.9f) * (y > base ? 1 - (y - base) / 40 : 1)));
                    c.drawRect(q, y, q + 5, y + 7, win);
                }
                x += bw;
            }
        }
    }

    private static void palm(Canvas c, float bx, float by, float tx, float ty, float size) {
        float mx = bx + (tx - bx) * 0.12f, my = by + (ty - by) * 0.55f;
        Paint wood = Style.stroke(0, 1);
        wood.setStrokeCap(Paint.Cap.BUTT);
        int n = 44;
        float px = bx, py = by;
        for (int i = 1; i <= n; i++) {                      // ringed trunk, thinner towards the top
            float q = i / (float) n, v = 1 - q;
            float x = v * v * bx + 2 * v * q * mx + q * q * tx, y = v * v * by + 2 * v * q * my + q * q * ty;
            wood.setStrokeWidth(size * (0.125f - 0.06f * q) * (i % 2 == 0 ? 1 : 0.9f));
            wood.setColor(i % 2 == 0 ? 0xff8a6446 : 0xff6d4c36);
            c.drawLine(px, py, x + (x - px) * 0.08f, y + (y - py) * 0.08f, wood);
            px = x;
            py = y;
        }
        // angle, length and droop of each frond, the back ones first
        float[][] f = {{-2.85f, 0.95f, 0.5f}, {-0.3f, 0.95f, 0.5f}, {-2.1f, 0.85f, 0.35f}, {-1.05f, 0.85f, 0.35f}, {-1.57f, 0.72f, 0.12f}, {-3.3f, 0.85f, 0.62f}, {0.16f, 0.85f, 0.62f}, {-2.5f, 1, 0.55f}, {-0.65f, 1, 0.55f}};
        for (int i = 0; i < f.length; i++) {
            float cos = (float) Math.cos(f[i][0]), sin = (float) Math.sin(f[i][0]), l = size * f[i][1];
            boolean near = i > 4;
            frond(c, tx, ty, tx + cos * l * 0.62f, ty + sin * l * 0.62f - l * 0.16f, tx + cos * l, ty + sin * l * 0.6f + l * f[i][2], size * 0.2f,
                    near ? 0xff3fa679 : 0xff2a8460, near ? 0xff237a58 : 0xff175640);
        }
        Paint nut = Style.fill(0xff6d4a30);
        c.drawCircle(tx - size * 0.05f, ty + size * 0.06f, size * 0.052f, nut);
        c.drawCircle(tx + size * 0.06f, ty + size * 0.07f, size * 0.052f, nut);
    }

    /** A leaning beach umbrella, its foot in the sand. */
    private static void parasol(Canvas c, float x, float y, float s) {
        c.save();
        c.translate(x, y);
        c.save();
        c.scale(1, 0.2f);
        glow(c, 0, 0, s, 0x000000, 0.4f);
        c.restore();
        c.rotate(12);
        c.drawLine(0, 0, 0, -s * 1.55f, Style.stroke(0xffe9e2d2, 5));
        c.translate(0, -s * 1.5f);
        int[] col = {0xffff6b5e, 0xfffff3e0, 0xffff6b5e, 0xfffff3e0, 0xffff6b5e, 0xfffff3e0};
        Path dome = new Path();
        dome.moveTo(-s, s * 0.42f); dome.cubicTo(-s * 0.8f, -s * 0.28f, s * 0.8f, -s * 0.28f, s, s * 0.42f);
        for (int i = 5; i >= 0; i--) dome.quadTo(-s + (i + 0.5f) * s / 3, s * 0.33f, -s + i * s / 3, s * 0.42f);
        dome.close();
        c.save();
        c.clipPath(dome);
        for (int i = 0; i < 6; i++) {
            float a = -1 + i / 3f, b = -1 + (i + 1) / 3f;
            Path p = new Path();
            p.moveTo(0, -s * 0.12f); p.quadTo(a * s * 0.85f, -s * 0.12f, a * s * 1.02f, s * 0.5f); p.lineTo(b * s * 1.02f, s * 0.5f); p.quadTo(b * s * 0.85f, -s * 0.12f, 0, -s * 0.12f); p.close();
            c.drawPath(p, Style.fill(col[i]));
        }
        Paint sh = new Paint();
        sh.setShader(new LinearGradient(-s, 0, s, 0, 0x00000000, 0x55200a10, Shader.TileMode.CLAMP));
        c.drawRect(-s, -s, s, s, sh);
        c.restore();
        c.drawCircle(0, -s * 0.13f, 4, Style.fill(0xffe9e2d2));
        c.restore();
    }

    /** A fir under snow; lit: with Christmas lights. */
    private static void fir(Canvas c, float x, float y, float h, boolean lit, Random r) {
        c.drawRect(x - h * 0.03f, y - h * 0.1f, x + h * 0.03f, y, Style.fill(0xff5a4233));
        int[] col = {0xffc95c, 0xff5a4d, 0x55d68a, 0x5ab8ff};
        for (int k = 0; k < 5; k++) {
            float top = y - h * (0.42f + 0.145f * k), low = y - h * (0.08f + 0.165f * k), half = h * (0.33f - 0.055f * k);
            Path p = new Path();
            p.moveTo(x, top);
            p.quadTo(x + half * 0.35f, (top + low) / 2, x + half, low);
            for (int i = 0; i < 6; i++) p.quadTo(x + half * (1 - (i + 0.5f) / 3), low + h * 0.035f, x + half * (1 - (i + 1) / 3f), low - (i < 5 ? h * 0.008f : 0));
            p.quadTo(x - half * 0.35f, (top + low) / 2, x, top);
            p.close();
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setShader(new LinearGradient(x - half, top, x + half, low, 0xff3f8068, 0xff1d4a40, Shader.TileMode.CLAMP));
            c.drawPath(p, f);
            c.save();                                       // snow on the boughs
            c.clipPath(p);
            Path s = new Path();
            s.moveTo(x - half, top - 5); s.lineTo(x + half, top - 5); s.lineTo(x + half, low - h * 0.045f);
            for (int i = 0; i < 6; i++) s.quadTo(x + half * (1 - (i + 0.5f) / 3), low - h * (i % 2 == 0 ? 0.13f : 0.05f), x + half * (1 - (i + 1) / 3f), low - h * (i == 5 ? 0.045f : 0.09f));
            s.close();
            Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
            white.setShader(new LinearGradient(x - half, 0, x + half, 0, 0xfff4f8fd, 0xffa9bfd6, Shader.TileMode.CLAMP));
            c.drawPath(s, white);
            c.restore();
            if (lit) for (int i = 0; i < 5 - k; i++) {
                float q = 5 - k == 1 ? 0 : -0.72f + 1.44f * i / (4 - k), ly = low - h * 0.012f + (1 - q * q) * h * 0.012f;
                int cc = col[(i + k) % 4];
                glow(c, x + q * half, ly, 17, cc, 0.7f);
                c.drawCircle(x + q * half, ly, 3.6f, Style.fill(0xff000000 | cc));
            }
        }
        if (lit) {
            float ty = y - h * 1.01f;
            glow(c, x, ty, 34, 0xffd76a, 0.7f);
            Path st = new Path();
            for (int i = 0; i < 10; i++) {
                double a = -Math.PI / 2 + i * Math.PI / 5;
                float q = i % 2 == 0 ? 11 : 4.6f;
                if (i == 0) st.moveTo(x, ty - q); else st.lineTo(x + (float) Math.cos(a) * q, ty + (float) Math.sin(a) * q);
            }
            st.close();
            c.drawPath(st, Style.fill(0xffffe08a));
        }
    }

    /** A tree's branch reaching in from the top corner, in blossom or in autumn colours. */
    private static void limb(Canvas c, boolean autumn, float k, Random r) {
        c.save();
        c.scale(k, k);
        float[][] q = {{-20, 150, 110, 120, 330, 40, 9}, {90, 108, 170, 150, 262, 146, 5}, {180, 86, 250, 100, 392, 92, 4}, {30, 136, 80, 200, 128, 236, 5}, {60, 118, 100, 60, 190, 14, 5}};
        Paint wood = Style.stroke(autumn ? 0xff6b4a35 : 0xff5b4238, 1);
        for (float[] b : q) {
            Path p = new Path();
            p.moveTo(b[0], b[1]); p.quadTo(b[2], b[3], b[4], b[5]);
            wood.setStrokeWidth(b[6]);
            c.drawPath(p, wood);
        }
        for (int i = 0; i < (autumn ? 95 : 58); i++) {
            float[] b = q[i % q.length];
            float t = (float) Math.pow(r.nextFloat(), 0.75), v = 1 - t;
            float x = v * v * b[0] + 2 * v * t * b[2] + t * t * b[4] + u(r, -20, 20), y = v * v * b[1] + 2 * v * t * b[3] + t * t * b[5] + u(r, -18, 20);
            if (autumn) leaf(c, x, y, u(r, 13, 25), u(r, 2.2f, 4.1f), u(r, 0.6f, 1), FALL[r.nextInt(5)], r.nextInt(5) < 4);
            else if (i % 6 == 0) c.drawCircle(x, y, 5, Style.fill(0xffe87ca2));
            else flower(c, x, y, u(r, 11, 20), u(r, 0, 6.3f));
        }
        c.restore();
    }

    /** On the floor round the car, clear of the odometer. */
    private static float spot(Random r) {
        float x = u(r, 90, 500);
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

    /** The small things that move, each drawn once, in 48 px at twice the size. */
    private static Bitmap[] sprites(int t) {
        int n = t == Season.AUTUMN || t == Season.HALLOWEEN ? 6 : t == Season.BASTILLE ? 3 : t == Season.MUSIC ? 4 : t == Season.APRIL_FOOL || t == Season.LANTERNS ? 3 : t == Season.BALLOONS ? 4 : 1;
        Bitmap[] all = new Bitmap[n];
        for (int i = 0; i < n; i++) {
            Bitmap b = Bitmap.createBitmap(t == Season.APRIL_FOOL ? 256 : 96, t == Season.APRIL_FOOL ? 128 : 96, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            if (t == Season.BALLOONS) {
                b = Bitmap.createBitmap(160, 220, Bitmap.Config.ARGB_8888);
                balloon(new Canvas(b), 80, 84, 74, i);
                all[i] = b;
                continue;
            }
            c.scale(2, 2);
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
                case Season.LANTERNS: lantern(c, o, o, 12, i); break;
                case Season.FOREST: glow(c, o, o, 23, Style.light ? 0x9ab82e : 0xe0ff7a, 0.9f); c.drawCircle(o, o, 5, Style.fill(Style.light ? 0xff9ab82e : 0xfff8ffd6)); break;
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
