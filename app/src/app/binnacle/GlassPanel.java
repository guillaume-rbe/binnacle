package app.binnacle;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * One of the two side panels (fork guillaume-rbe, 23 Dec): tinted glass in the map's own tone over
 * CarPlay or the car's scene, so the streets show faintly through it, with a barely visible edge.
 * No blur: CarPlay's picture is a video surface behind this window. Design px.
 */
final class GlassPanel {
    static final float TOP = 24, BOTTOM = 696, RADIUS = 32;
    /** Secondary text on the glass: lighter than MUTED, which the map behind would eat. */
    static int soft() { return Style.light ? Style.MUTED : 0xffc3ccd8; }
    /** Past this x the glass is only a hint: CarPlay's own icons are under it and must stay bright. */
    private float clearFrom = Float.MAX_VALUE;
    private final float left;
    private float right;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = Style.stroke(0xffffffff, 1.5f), warn = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    GlassPanel(float left, float right) {
        this.left = left;
        this.right = right;
        boolean l = Style.light;
        fill.setShader(new LinearGradient(0, TOP, 0, BOTTOM, l ? 0xc8f8fafc : 0xb5222d3a, l ? 0xd8e9eef4 : 0xc9161e29, Shader.TileMode.CLAMP));
        edge.setShader(new LinearGradient(0, TOP, 0, BOTTOM, l ? 0x30000000 : 0x26ffffff, l ? 0x12000000 : 0x0affffff, Shader.TileMode.CLAMP));
        int bad = Style.BAD & 0x00ffffff;
        // strongest behind the speed, which is half way down
        warn.setShader(new LinearGradient(0, TOP, 0, BOTTOM,
                new int[]{bad | 0x1c000000, bad | 0x42000000, bad | 0x3a000000, bad}, new float[]{0, 0.38f, 0.66f, 1}, Shader.TileMode.CLAMP));
    }

    void setRight(float x, float clearFrom) { right = x; this.clearFrom = clearFrom; }

    private final SideGlow glow = new SideGlow();
    private final android.graphics.Path shape = new android.graphics.Path();

    /** Autopilot's call for the wheel, 0..1 (SideGlow); while it isn't 0 the view keeps drawing. */
    float alert(CarState car) { return glow.level(car); }

    /**
     * red: how far over the speed limit (SpeedGlow, 0..1); alert: the light from the screen's side
     * (alert(), 0..1), whose edge is at screenEdge.
     */
    void draw(Canvas c, float red, float alert, float screenEdge) {
        r.set(left, TOP, right, BOTTOM);
        if (clearFrom < right) {
            c.save();
            c.clipRect(clearFrom, TOP, right, BOTTOM);
            tint(c, red, 0.18f);
            c.restore();
            c.save();
            c.clipRect(left, TOP, clearFrom, BOTTOM);
            tint(c, red, 1);
            c.restore();
        } else {
            tint(c, red, 1);
        }
        if (alert > 0) {
            // what the glass took of the overlay's light under it, given back
            shape.reset();
            shape.addRoundRect(r, RADIUS, RADIUS, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(shape);
            glow.draw(c, screenEdge, screenEdge > left, alert * 0.8f);
            c.restore();
        }
        r.inset(1, 1);
        c.drawRoundRect(r, RADIUS - 1, RADIUS - 1, edge);
    }

    private void tint(Canvas c, float red, float k) {
        fill.setAlpha(Math.round(255 * k));
        c.drawRoundRect(r, RADIUS, RADIUS, fill);
        if (red <= 0) return;
        warn.setAlpha(Math.round(255 * red * (k < 1 ? 0.6f : 1)));
        c.drawRoundRect(r, RADIUS, RADIUS, warn);
    }
}
