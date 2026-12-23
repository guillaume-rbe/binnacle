package app.binnacle;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;

/**
 * Autopilot asks for the wheel (driverwarning): a blue light breathes in from the screen's two sides
 * for as long as the car asks (owner, 23 Dec: like a glow on the sides, not a frame round the screen).
 * Widest half way up, gone at the corners. Drawn twice, by the overlay under the panels
 * (CentreView.attentionOverlay) and by each panel on its glass, so it is even all along and always
 * behind the text. Every view takes the time from the same clock, so all breathe together.
 */
final class SideGlow {
    /** How far it reaches in, design px. */
    static final float REACH = 170;
    private static final long PULSE_MS = 1200, FADE_MS = 250;
    /** The left side's light at half size, white; the right one is its mirror. Made once. */
    private static Bitmap light;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect from = new Rect(0, 0, W, H);
    private final RectF to = new RectF();
    private long until;
    private static final int W = 85, H = 360;

    SideGlow() {
        paint.setColorFilter(new PorterDuffColorFilter(Style.light ? 0xff0a7fe0 : 0xff36b9ff, PorterDuff.Mode.SRC_IN));
    }

    /** 0 = nothing to show, up to 1; while it isn't 0 the view keeps drawing. */
    float level(CarState car) {
        long now = SystemClock.uptimeMillis();
        if (car.driverWarning != 0) until = now + FADE_MS;
        if (now >= until) return 0;
        float breath = 0.25f + 0.375f * (1 - (float) Math.cos(2 * Math.PI * (now % PULSE_MS) / PULSE_MS));
        return Math.min(1f, (until - now) / (float) FADE_MS) * breath;
    }

    /** One side's light with the screen's edge at x = edge (design px). */
    void draw(Canvas c, float edge, boolean right, float level) {
        if (level <= 0) return;
        if (light == null) light = make();
        paint.setAlpha(Math.round(255 * level));
        c.save();
        c.translate(edge, 0);
        if (right) c.scale(-1, 1);
        to.set(0, 0, REACH, Style.DESIGN_H);
        c.drawBitmap(light, from, to, paint);
        c.restore();
    }

    private static Bitmap make() {
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) {
            float v = Math.abs(y + 0.5f - H / 2f) / (H / 2f), tall = 1 - v * v;
            for (int x = 0; x < W; x++) {
                float t = (x + 0.5f) / (W * Math.max(0.05f, tall));
                if (t >= 1) continue;
                float e = 1 - t * t * (3 - 2 * t);
                px[y * W + x] = Math.round(255 * 0.85f * e * e * (float) Math.sqrt(tall)) << 24 | 0xffffff;
            }
        }
        return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888);
    }
}
