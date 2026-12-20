package app.binnacle;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

/**
 * The phone-notification banner (PhoneAlerts, owner OK 3 Dec 2026): a card along the top of the
 * centre window, over the dash's own view (not over CarPlay, which shows them itself, or the
 * camera, after which a held one shows; owner, 3 Dec). "Messages · Sam", plus the message itself
 * only in Park (owner: no reading while driving). Goes after DashApp.PHONE_ALERT_MS, when the
 * phone says it was read, or on a tap, which also brings up CarPlay when it is connected (owner,
 * 4 Dec). Touches outside the card fall through to what's below.
 *
 * Between notifications the same place shows the next turn of an Apple Maps route while CarPlay
 * isn't on screen (owner, 3 Dec): "300 m" over "Turn left · Main St", with an arrow. It only
 * shows; touches go through it.
 *
 * The card sits over the speed dial, so it is raised off it: the lighter panel colour, a shadow
 * and an accent-tinted edge (owner, 4 Dec: it blended into the dial). It fades in and out, and
 * from one turn or notification to the next, in about a sixth of a second each way (owner, 4 Dec:
 * the directions snapped on and off); a new distance to the same turn changes in place.
 */
final class AlertBanner extends View {
    private final DashApp app;
    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
            dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG), body = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF(), glyph = new RectF();
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float scale = 1;
    /** The next turn to show when there is no notification, or null (DashActivity decides). */
    private Route.Turn turn;
    /**
     * True while the dash's own view is up: CarPlay on screen shows the iPhone's notifications
     * itself, and the camera stays clear (owner, 3 Dec: no double notifications).
     */
    private boolean dashView = true;
    private final BannerFade fade = new BannerFade();
    /** The card's top, design px (30 until 4 Dec: higher, off the dial's top labels). */
    private static final float TOP = 16;
    /** Both cards' width, design px (760 until 4 Dec, owner: a quarter narrower, the same for both). */
    private static final float CARD_W = 570;
    private long lastFrame;
    /** Called on a tap on a notification (it is dismissed too); null for none. */
    private Runnable onAlertTap;

    void setOnAlertTap(Runnable r) { onAlertTap = r; }

    void setDashView(boolean on) {
        if (on == dashView) return;
        dashView = on;
        invalidate();
    }

    /** The notification to show now: none while CarPlay or the camera is up. */
    private PhoneAlert alert() {
        return dashView ? app.phoneAlert() : null;
    }

    AlertBanner(Context c, DashApp app) {
        super(c);
        this.app = app;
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
        Object want = alert();
        if (want == null) want = turn;
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(BannerFade.FADE_MS, now - lastFrame);
        fade.step(want, dt);
        boolean settled = fade.settled(want);
        lastFrame = settled ? 0 : now;
        if (!settled) postInvalidateOnAnimation();
        Object shown = fade.shown;
        float level = fade.level;
        if (shown == null || level <= 0) return;
        // the layer only as deep as the card and its shadow (the deepest card, Park text, + 40)
        int save = level < 1 ? c.saveLayerAlpha(0, 0, getWidth(), (TOP + 104 + 40) * getHeight() / Style.DESIGN_H, Math.round(255 * level)) : c.save();
        c.translate(0, (1 - level) * -10 * getHeight() / Style.DESIGN_H);   // a small drop as it comes in
        if (shown instanceof PhoneAlert) drawAlert(c, (PhoneAlert) shown); else drawTurn(c, (Route.Turn) shown);
        c.restoreToCount(save);
    }

    /** The raised card both kinds share (owner, 4 Dec: lifted off the dial). */
    private void drawCard(Canvas c) {
        card.setColor(Style.PANEL2);
        card.setShadowLayer(18, 0, 6, Style.light ? 0x55000000 : 0xcc000000);
        edge.setColor(CentreView.lerpColor(Style.LINE, Style.ACCENT, 0.45f));
        c.drawRoundRect(box, 22, 22, card);
        c.drawRoundRect(box, 22, 22, edge);
    }

    private void drawAlert(Canvas c, PhoneAlert a) {
        boolean parked = app.car.gear == CarState.GEAR_P && app.car.speedKmh() < 1;
        boolean showText = parked && !a.message.isEmpty() && !a.missedCall;
        scale = getHeight() / Style.DESIGN_H;
        float w = getWidth() / scale, cw = Math.min(w - 28 - 80, CARD_W), h = showText ? 104 : 66;
        box.set((w - cw) / 2, TOP, (w + cw) / 2, TOP + h);
        dot.setColor(a.missedCall ? Style.BAD : Style.ACCENT);
        head.setColor(Style.FG);
        body.setColor(Style.MUTED);
        Style.size(head, 24);
        Style.size(body, 21);

        c.save();
        c.scale(scale, scale);
        drawCard(c);
        float x = box.left + 26, textW = box.right - 24 - (x + 40);
        c.save();
        c.translate(x + 13, box.top + 33);
        if (a.missedCall) drawHandset(c); else drawBubble(c);
        c.restore();
        String who = a.sender.isEmpty() ? "New message" : a.sender;
        String line = a.missedCall ? "Missed call · " + who : (a.app.isEmpty() ? who : a.app + " · " + who);
        c.drawText(TextUtils.ellipsize(line, head, textW, TextUtils.TruncateAt.END).toString(), x + 40, box.top + 42, head);
        if (showText) {
            String msg = a.message.replace('\n', ' ');
            c.drawText(cut(msg, body, textW), x + 40, box.top + 80, body);
        }
        c.restore();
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

    /** A filled speech bubble, centred on 0,0, about 26 design px across: a message (owner, 3 Dec). */
    private void drawBubble(Canvas c) {
        dot.setStyle(Paint.Style.FILL);
        glyph.set(-13, -11, 13, 7);
        c.drawRoundRect(glyph, 7, 7, dot);
        path.reset();
        path.moveTo(-7, 5);
        path.lineTo(-10, 13);
        path.lineTo(1, 6);
        path.close();
        c.drawPath(path, dot);
    }

    /** A phone handset (the usual receiver outline), centred on 0,0, about 26 design px across: a missed call. */
    private void drawHandset(Canvas c) {
        dot.setStyle(Paint.Style.FILL);
        c.save();
        c.scale(1.15f, 1.15f);
        c.translate(-12, -12);
        path.reset();
        path.moveTo(6.6f, 10.8f);
        path.cubicTo(8.1f, 13.6f, 10.4f, 15.9f, 13.2f, 17.4f);
        path.lineTo(15.4f, 15.2f);
        path.quadTo(15.85f, 14.75f, 16.4f, 14.95f);
        path.cubicTo(17.55f, 15.3f, 18.75f, 15.5f, 20f, 15.5f);
        path.quadTo(21f, 15.5f, 21f, 16.5f);
        path.lineTo(21f, 20f);
        path.quadTo(21f, 21f, 20f, 21f);
        path.cubicTo(10.6f, 21f, 3f, 13.4f, 3f, 4f);
        path.quadTo(3f, 3f, 4f, 3f);
        path.lineTo(7.5f, 3f);
        path.quadTo(8.5f, 3f, 8.5f, 4f);
        path.cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.05f, 7.55f);
        path.quadTo(9.2f, 8.2f, 8.8f, 8.6f);
        path.close();
        c.drawPath(path, dot);
        c.restore();
    }

    /** The turn's arrow, centred on 0,0, about 64 design px across. */
    private void drawArrow(Canvas c, int kind) {
        Icons.turnArrow(c, kind, path, arrow);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        // only the notification actually on the card (not one fading out for the next, or a turn)
        PhoneAlert a = alert();
        if (a == null || fade.level <= 0 || !(fade.shown instanceof PhoneAlert) || !BannerFade.sameSlot(fade.shown, a)) return false;
        boolean on = box.contains(e.getX() / scale, e.getY() / scale);
        if (!on) return false;
        if (e.getAction() == MotionEvent.ACTION_UP) {
            app.dismissPhoneAlert();
            if (onAlertTap != null) onAlertTap.run();
            performClick();
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }
}
