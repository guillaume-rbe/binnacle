package app.binnacle;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * The next turn of an Apple Maps route, along the top of the centre window while CarPlay isn't on
 * screen (owner, 3 Dec): "300 m" over "Turn left · Main St", with an arrow. It only shows; touches
 * go through it. It stays off CarPlay and the camera.
 *
 * The card sits over the speed dial, so it is raised off it: the lighter panel colour, a shadow
 * and an accent-tinted edge (owner, 4 Dec: it blended into the dial). It fades in and out, and
 * from one turn to the next, in about a sixth of a second each way (owner, 4 Dec: the directions
 * snapped on and off); a new distance to the same turn changes in place.
 *
 * Fork: the iPhone's notifications (lotech's banner) are gone since 1.1.7.
 */
final class AlertBanner extends View {
    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG), body = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float scale = 1;
    /** The next turn to show, or null (DashActivity decides). */
    private Route.Turn turn;
    /** True while the dash's own view is up: the card stays off CarPlay and the camera. */
    private boolean dashView = true;
    private final BannerFade fade = new BannerFade();
    /** The card's top, design px (30 until 4 Dec: higher, off the dial's top labels). */
    private static final float TOP = 16;
    /** The card's width, design px (760 until 4 Dec, owner: a quarter narrower). */
    private static final float CARD_W = 570;
    private long lastFrame;

    void setDashView(boolean on) {
        if (on == dashView) return;
        dashView = on;
        invalidate();
    }

    AlertBanner(Context c) {
        super(c);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2);
        head.setTypeface(Style.BODY_BOLD);
        body.setTypeface(Style.BODY);
        big.setTypeface(Style.BODY_BOLD);
        arrow.setStyle(Paint.Style.STROKE);
        arrow.setStrokeWidth(9);
        arrow.setStrokeCap(Paint.Cap.ROUND);
        arrow.setStrokeJoin(Paint.Join.ROUND);
    }

    /** The next-turn card's turn, or null to hide it. Redraws only on a change. */
    void setTurn(Route.Turn next) {
        if (next == null ? turn == null : turn != null && same(turn, next)) return;
        turn = next;
        invalidate();
    }

    private static boolean same(Route.Turn a, Route.Turn b) {
        return a.type == b.type && a.arrived == b.arrived && a.distance.equals(b.distance) && a.units.equals(b.units)
                && a.text.equals(b.text) && a.road.equals(b.road);
    }

    /** Off screen (the car asleep): what was showing is stale, so nothing fades out of it later. */
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) clearNow();
    }

    private void clearNow() {
        fade.shown = null;
        fade.level = 0;
        lastFrame = 0;
    }

    @Override protected void onDraw(Canvas c) {
        if (!dashView) {      // CarPlay or the camera is up: gone at once, never fading over them
            clearNow();
            return;
        }
        Route.Turn want = turn;
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(BannerFade.FADE_MS, now - lastFrame);
        fade.step(want, dt);
        boolean settled = fade.settled(want);
        lastFrame = settled ? 0 : now;
        if (!settled) postInvalidateOnAnimation();
        Route.Turn shown = fade.shown;
        float level = fade.level;
        if (shown == null || level <= 0) return;
        // the layer only as deep as the card and its shadow (88 deep, + 40)
        int save = level < 1 ? c.saveLayerAlpha(0, 0, getWidth(), (TOP + 88 + 40) * getHeight() / Style.DESIGN_H, Math.round(255 * level)) : c.save();
        c.translate(0, (1 - level) * -10 * getHeight() / Style.DESIGN_H);   // a small drop as it comes in
        drawTurn(c, shown);
        c.restoreToCount(save);
    }

    /** The raised card (owner, 4 Dec: lifted off the dial). */
    private void drawCard(Canvas c) {
        card.setColor(Style.PANEL2);
        card.setShadowLayer(18, 0, 6, Style.light ? 0x55000000 : 0xcc000000);
        edge.setColor(CentreView.lerpColor(Style.LINE, Style.ACCENT, 0.45f));
        c.drawRoundRect(box, 22, 22, card);
        c.drawRoundRect(box, 22, 22, edge);
    }

    /**
     * The arrow, the distance as big as the arrow (units smaller beside it), then the move on one
     * line and the road below it (owner, 4 Dec).
     */
    private void drawTurn(Canvas c, Route.Turn t) {
        scale = getHeight() / Style.DESIGN_H;
        float w = getWidth() / scale, cw = Math.min(w - 28 - 80, CARD_W);
        box.set((w - cw) / 2, TOP, (w + cw) / 2, TOP + 88);   // 104 tall until 4 Dec: it hid the dial's top labels
        arrow.setColor(Style.ACCENT);
        big.setColor(Style.FG);
        head.setColor(Style.FG);
        body.setColor(Style.MUTED);
        Style.size(big, 72);
        Style.size(head, 26);
        Style.size(body, 22);

        c.save();
        c.scale(scale, scale);
        drawCard(c);
        c.save();
        c.translate(box.left + 54, box.centerY());
        c.scale(0.85f, 0.85f);
        drawArrow(c, t.arrow());
        c.restore();
        // the digits' tops and bottoms line up with the arrow's (it is about 54 tall here)
        float base = box.centerY() + 26, x = box.left + 100;
        String num;
        if (t.arrived) {
            // "Arrived" in the distance's place, a little smaller so where it went fits beside it
            num = Route.Turn.ARRIVED;
            Style.size(big, 56);
            Style.fit(big, num, cw * 0.45f);
            base = box.centerY() + 20;
        } else {
            num = t.distance.isEmpty() ? t.distanceLine() : t.distance;
            num = TextUtils.ellipsize(num, big, cw * 0.4f, TextUtils.TruncateAt.END).toString();
        }
        c.drawText(num, x, base, big);
        x += big.measureText(num) + 6;
        if (!t.distance.isEmpty() && !t.units.isEmpty()) {
            c.drawText(t.units, x, base, head);
            x += head.measureText(t.units);
        }
        x += 20;
        float textW = box.right - 20 - x;
        if (textW > 40 && !t.action().isEmpty()) {
            String place = t.place();
            float moveY = place.isEmpty() ? box.centerY() + 9 : box.top + 39;
            c.drawText(fit(t.action(), head, 26, 21, textW), x, moveY, head);
            if (!place.isEmpty()) c.drawText(fit(place, body, 22, 18, textW), x, base, body);
        }
        c.restore();
    }

    /** Text at its size, or a little smaller (down to min) to fit, else cut. */
    private static String fit(String s, TextPaint p, float size, float min, float w) {
        for (float sz = size; ; sz -= 1) {
            Style.size(p, sz);
            if (p.measureText(s) <= w || sz <= min) return cut(s, p, w);
        }
    }

    /** Cut to fit with "…", without a full stop or comma left just before it ("minutes.…"). */
    private static String cut(String s, TextPaint p, float w) {
        String out = TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString();
        if (out.length() < s.length() && out.endsWith("…")) {
            String head = out.substring(0, out.length() - 1);
            int end = head.length();
            while (end > 0 && ".,;: ".indexOf(head.charAt(end - 1)) >= 0) end--;
            out = head.substring(0, end) + "…";
        }
        return out;
    }

    /** The turn's arrow, centred on 0,0, about 64 design px across. */
    private void drawArrow(Canvas c, int kind) {
        Icons.turnArrow(c, kind, path, arrow);
    }
}
