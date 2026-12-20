package app.binnacle;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Small own-drawn telltale icons, ~30 design px, centred on (cx, cy). */
final class Icons {
    private static final RectF R = new RectF();

    private Icons() {}

    /** Headlight: a "D" lamp with beams; high beam = horizontal beams, low beam = dipped. */
    static void headlight(Canvas c, float cx, float cy, int col, boolean high, Path p, Paint fill, Paint stroke) {
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        p.reset();
        p.moveTo(cx + 2, cy - 10);
        p.cubicTo(cx + 16, cy - 10, cx + 16, cy + 10, cx + 2, cy + 10);
        p.close();
        c.drawPath(p, stroke);
        for (int i = -1; i <= 1; i++) {
            float y = cy + i * 7;
            c.drawLine(cx - 14, high ? y : y + 4, cx - 4, y, stroke);
        }
    }

    /**
     * Fog light: a lamp with beams crossed by a wavy line. Front fog faces left (beams on the
     * left, like the headlight icons); rear fog faces right.
     */
    static void fog(Canvas c, float cx, float cy, int col, boolean front, Path p, Paint stroke) {
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        float d = front ? 1 : -1;   // +1: lamp on the right, beams to the left
        p.reset();
        p.moveTo(cx + d * 2, cy - 10);
        p.cubicTo(cx + d * 16, cy - 10, cx + d * 16, cy + 10, cx + d * 2, cy + 10);
        p.close();
        c.drawPath(p, stroke);
        for (int i = -1; i <= 1; i++) {
            float y = cy + i * 7;
            c.drawLine(cx - d * 14, y, cx - d * 4, y, stroke);
        }
        stroke.setStrokeWidth(2);
        p.reset();
        float wx = cx - d * 9;
        p.moveTo(wx, cy - 13);
        p.quadTo(wx - 3, cy - 6, wx, cy);
        p.quadTo(wx + 3, cy + 6, wx, cy + 13);
        c.drawPath(p, stroke);
        stroke.setStrokeWidth(3);
    }

    /** Auto Hold: "H" in a circle. */
    static void hold(Canvas c, float cx, float cy, int col, Paint fill, Paint stroke) {
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        c.drawCircle(cx, cy, 13, stroke);
        c.drawLine(cx - 5, cy - 7, cx - 5, cy + 7, stroke);
        c.drawLine(cx + 5, cy - 7, cx + 5, cy + 7, stroke);
        c.drawLine(cx - 5, cy, cx + 5, cy, stroke);
    }

    /** Seatbelt warning: seated figure with a diagonal belt. */
    static void seatbelt(Canvas c, float cx, float cy, int col, Path p, Paint fill, Paint stroke) {
        fill.setColor(col);
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        c.drawCircle(cx, cy - 9, 4, fill);
        p.reset();
        p.moveTo(cx - 8, cy + 13);
        p.lineTo(cx - 7, cy - 1);
        p.quadTo(cx, cy - 5, cx + 7, cy - 1);
        p.lineTo(cx + 8, cy + 13);
        c.drawPath(p, stroke);
        c.drawLine(cx - 6, cy - 2, cx + 6, cy + 10, stroke);
    }

    /** Autopilot / driver-assist: steering wheel. */
    static void autopilot(Canvas c, float cx, float cy, int col, Paint stroke) {
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        c.drawCircle(cx, cy, 12, stroke);
        c.drawLine(cx - 12, cy, cx + 12, cy, stroke);
        c.drawLine(cx, cy, cx, cy + 12, stroke);
    }

    /** Warning triangle with "!". */
    static void warning(Canvas c, float cx, float cy, int col, Path p, Paint fill, Paint stroke) {
        stroke.setColor(col);
        stroke.setStrokeWidth(3);
        p.reset();
        p.moveTo(cx, cy - 12);
        p.lineTo(cx + 13, cy + 11);
        p.lineTo(cx - 13, cy + 11);
        p.close();
        c.drawPath(p, stroke);
        c.drawLine(cx, cy - 4, cx, cy + 3, stroke);
        fill.setColor(col);
        c.drawCircle(cx, cy + 7.5f, 1.8f, fill);
    }

    /** Push pin, head up and needle down. */
    static void pin(Canvas c, float cx, float cy, int col, Path p, Paint fill, Paint stroke) {
        stroke.setColor(col);
        p.reset();
        p.moveTo(cx - 5, cy - 10);
        p.lineTo(cx + 5, cy - 10);
        p.lineTo(cx + 4, cy - 2);
        p.lineTo(cx + 8, cy + 2);
        p.lineTo(cx - 8, cy + 2);
        p.lineTo(cx - 4, cy - 2);
        p.close();
        fill.setColor(col);
        c.drawPath(p, fill);
        c.drawPath(p, stroke);
        c.drawLine(cx, cy + 2, cx, cy + 11, stroke);
    }

    /** Lightning bolt (charging). */
    static void bolt(Canvas c, float cx, float cy, int col, Path p, Paint fill) {
        fill.setColor(col);
        p.reset();
        p.moveTo(cx + 3, cy - 13);
        p.lineTo(cx - 8, cy + 2);
        p.lineTo(cx - 1, cy + 2);
        p.lineTo(cx - 3, cy + 13);
        p.lineTo(cx + 8, cy - 2);
        p.lineTo(cx + 1, cy - 2);
        p.close();
        c.drawPath(p, fill);
    }

    /** Simple top-down car outline for the TPMS tile when no render is available. */
    static void carTop(Canvas c, float cx, float cy, float w, float h, Paint stroke) {
        R.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
        c.drawRoundRect(R, w * 0.4f, w * 0.35f, stroke);
        R.set(cx - w * 0.36f, cy - h * 0.2f, cx + w * 0.36f, cy + h * 0.22f);
        c.drawRoundRect(R, w * 0.2f, w * 0.2f, stroke);
    }

    /**
     * A next-turn arrow (Route.ARROW_*), centred on 0,0, about 64 design px across, in [arrow]'s
     * stroke; shared by the next-turn card and the swipe card's Navigation page. It may flip the
     * canvas (a left turn), so callers save and restore around it.
     */
    static void turnArrow(Canvas c, int kind, Path path, Paint arrow) {
        path.reset();
        switch (kind) {
            case Route.ARROW_LEFT:
            case Route.ARROW_RIGHT:
                if (kind == Route.ARROW_LEFT) c.scale(-1, 1);
                path.moveTo(-22, 32);
                path.lineTo(-22, 2);
                path.quadTo(-22, -14, -6, -14);
                path.lineTo(26, -14);
                path.moveTo(10, -31);
                path.lineTo(27, -14);
                path.lineTo(10, 3);
                break;
            case Route.ARROW_SLIGHT_LEFT:
            case Route.ARROW_SLIGHT_RIGHT:
                // up, then off at 45° (bear / slight)
                if (kind == Route.ARROW_SLIGHT_LEFT) c.scale(-1, 1);
                path.moveTo(-12, 32);
                path.lineTo(-12, 8);
                path.quadTo(-12, -4, -3, -13);
                path.lineTo(14, -30);
                path.moveTo(14, -8);
                path.lineTo(14, -30);
                path.lineTo(-8, -30);
                break;
            case Route.ARROW_SHARP_LEFT:
            case Route.ARROW_SHARP_RIGHT:
                // up, then back down at 135°
                if (kind == Route.ARROW_SHARP_LEFT) c.scale(-1, 1);
                path.moveTo(-18, 32);
                path.lineTo(-18, -4);
                path.quadTo(-18, -30, 2, -12);
                path.lineTo(22, 8);
                path.moveTo(22, -10);
                path.lineTo(22, 8);
                path.lineTo(4, 8);
                break;
            case Route.ARROW_KEEP_LEFT:
            case Route.ARROW_KEEP_RIGHT: {
                // a fork: the road straight on faint, the branch to take at 45° (keep, exit);
                // its head is shorter than the others' so it clears the faint road (9 px stroke)
                if (kind == Route.ARROW_KEEP_LEFT) c.scale(-1, 1);
                int alpha = arrow.getAlpha();
                arrow.setAlpha(Math.round(alpha * 0.35f));
                c.drawLine(-13, 8, -13, -26, arrow);
                arrow.setAlpha(alpha);
                path.moveTo(-13, 32);
                path.lineTo(-13, 8);
                path.quadTo(-13, -2, -6, -9);
                path.lineTo(17, -32);
                path.moveTo(17, -16);
                path.lineTo(17, -32);
                path.lineTo(1, -32);
                break;
            }
            case Route.ARROW_UTURN:
                path.moveTo(14, 32);
                path.lineTo(14, -8);
                path.quadTo(14, -28, -4, -28);
                path.quadTo(-22, -28, -22, -8);
                path.lineTo(-22, 14);
                path.moveTo(-36, 0);
                path.lineTo(-22, 15);
                path.lineTo(-8, 0);
                break;
            case Route.ARROW_ROUNDABOUT:
                // in at the bottom, round the ring, out at the top (a circle with a diagonal
                // arrow read as the male sign, owner 4 Dec)
                c.drawCircle(0, 7, 14, arrow);      // a clear ring, the arrowhead well above it
                path.moveTo(0, 32);
                path.lineTo(0, 21);
                path.moveTo(0, -7);
                path.lineTo(0, -31);
                path.moveTo(-9, -22);
                path.lineTo(0, -31);
                path.lineTo(9, -22);
                break;
            case Route.ARROW_ARRIVE:
                c.drawCircle(0, -8, 16, arrow);
                path.moveTo(0, 8);
                path.lineTo(0, 32);
                break;
            default:
                path.moveTo(0, 32);
                path.lineTo(0, -30);
                path.moveTo(-17, -13);
                path.lineTo(0, -31);
                path.lineTo(17, -13);
                break;
        }
        c.drawPath(path, arrow);
    }
}
