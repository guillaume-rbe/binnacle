package app.binnacle;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * The battery in the left panel, under the gears: a large %, the range beside it and a thin lit bar (fork
 * guillaume-rbe, 23 Dec; moved out of RightPanelView). Drawn in the panel's design px.
 */
final class BatteryPanel {
    private static final float X0 = LeftPanelView.A, X1 = LeftPanelView.B, NUM_Y = 200, BAR_TOP = 220;

    private final View host;
    private final DashApp app;
    private final CarState car;
    private final Paint big = Style.text(Style.DISPLAY, 54, Style.FG, Paint.Align.LEFT);
    private final Paint mid = Style.text(Style.DISPLAY, 32, Style.FG, Paint.Align.LEFT);
    private final Paint small = Style.text(Style.BODY, Style.T_SMALL, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint pctP = Style.text(Style.DISPLAY, 24, Style.MUTED, Paint.Align.LEFT);
    private final Paint fill = Style.fill(Style.GOOD);
    private final Path path = new Path();
    private final RectF r = new RectF();

    BatteryPanel(View host, DashApp app) {
        this.host = host;
        this.app = app;
        this.car = app.car;
    }

    /** Draws it between X0 and X1: the numbers on NUM_Y, the bar under them, and a line under that when needed. */
    void draw(Canvas c) {
        // fork guillaume-rbe, 23 Dec: a large % and the range on one line over a thin lit bar, as wide
        // as the card below; the line under it only when there is something else to say
        // the car's % field (batterylevel) is stuck on some cars (77 % all day on the owner's); there
        // the % is decoded from the code 11 jhmail field (BatteryDecoder, table recorded at a
        // Supercharger). Once batterylevel has been seen to change it is used instead.
        boolean moves = levelMoves();
        int soc = BatteryDecoder.pick(BatteryDecoder.percent(car.jhmail), car.soc, moves);
        // no live % yet (just woke, or a value off the table): show the last one, marked estimated
        boolean estimated = soc < 0;
        if (estimated) soc = lastSoc();
        else if (!app.isDemo()) rememberSoc(soc);
        boolean charging = car.charging;
        // the big % on the left, no label, like the car's own screen (the owner, 30 Nov); charging
        // shows in its colour and the bar's sweep
        String pct = soc < 0 ? "--" : String.valueOf(soc);
        String range = null;                              // "≈ 308", its unit drawn after it

        String line = null;
        int carRange = soc >= 0 && !estimated ? carRange(moves) : -1;   // as before: not while estimated
        boolean low = false;
        int arrival = -1;
        if (estimated && soc >= 0) {
            line = "Estimation";                           // quiet (the owner): no colour, no time; before the route, so a saved % stays marked
        } else if (route != null) {
            // a CarPlay route (issue #180): the distance left and, on short trips with a live %,
            // the % at arrival from the same km-per-% as the range below, also marked on the bar
            // (the owner, 30 Nov: "Destination · 4.2 km · 49%")
            double km = route.distanceM / 1000.0;
            line = "Arrivée · " + Route.distanceText(Units.distance(app, km)) + " " + Units.distLabel(app);
            double kmPerPercent = carRange >= 0 && soc > 0
                    ? (Units.carMiles(car) ? carRange * Units.KM_PER_MILE : carRange) / (double) soc
                    : fullRangeKm() / 100.0;
            arrival = charging ? -1 : Route.arrivalPercent(soc, km, kmPerPercent);
            if (arrival >= 0) {
                line += " · " + arrival + "%";
                low = arrival <= 10;
            }
        } else if (carRange >= 0) {
            // the car's own range where jhmail carries it (issue #91), in place of the estimate
            range = String.valueOf(Units.carDistance(app, carRange));
        } else if (soc >= 0) {
            int full = fullRangeKm();
            if (full > 0) range = "≈ " + Math.round(Units.distance(app, full * soc / 100.0));
        }
        batteryNumbers(c, pct, soc >= 0, range, charging);

        r.set(X0, BAR_TOP, X1, BAR_TOP + 12);
        fill.setColor(Style.light ? 0x33000000 : 0x40000000);
        c.drawRoundRect(r, 7, 7, fill);
        if (soc > 0) {
            int col = charging ? Style.ACCENT : soc <= 10 ? Style.BAD : soc <= 20 ? Style.WARN : Style.GOOD;
            float tip = X0 + Math.max(14, (X1 - X0) * Math.min(100, soc) / 100f);
            fill.setColor(col);
            fill.setAlpha(10);
            for (int i = 1; i <= 5; i++) {                // a soft light round the bar's end
                r.set(Math.max(X0, tip - 60) - i * 2, BAR_TOP - i * 2, tip + i * 2, BAR_TOP + 12 + i * 2);
                c.drawRoundRect(r, 7 + i * 2, 7 + i * 2, fill);
            }
            if (barShader == null || barTip != tip || barColour != col) {
                barTip = tip;
                barColour = col;
                barShader = new LinearGradient(X0, 0, tip, 0, CentreView.lerpColor(Style.BG, col, 0.38f), col, Shader.TileMode.CLAMP);
                barFill.setShader(barShader);
            }
            r.set(X0, BAR_TOP, tip, BAR_TOP + 12);
            c.drawRoundRect(r, 7, 7, barFill);
            if (charging) drawChargeSweep(c, r);
            if (arrival >= 0 && arrival < soc) drawArrival(c, r, X0 + (X1 - X0) * arrival / 100f);
            fill.setColor(0xffffffff);
            c.drawCircle(tip - 6, BAR_TOP + 6, 3.6f, fill);
        }
        if (line != null) {
            Style.size(small, Style.T_SMALL);
            Style.fit(small, line, X1 - X0);
            small.setColor(charging ? Style.ACCENT : low ? Style.WARN : GlassPanel.soft());
            c.drawText(line, X0, BAR_TOP + 40, small);
            small.setColor(GlassPanel.soft());
        }
    }

    private final Paint barFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient barShader;
    private float barTip;
    private int barColour;

    /** The % on the left and the range on the right, on one baseline. */
    private void batteryNumbers(Canvas c, String pct, boolean known, String range, boolean charging) {
        Style.size(big, 54);
        Style.size(pctP, 24);
        Style.size(mid, 32);
        Style.size(small, Style.T_SMALL);
        String unit = " " + Units.distLabel(app);
        float left = big.measureText(pct) + (known ? 4 + pctP.measureText("%") : 0);
        float right = range == null ? 0 : mid.measureText(range) + small.measureText(unit);
        float k = Math.min(1f, (X1 - X0 - 20) / (left + right));      // the larger text sizes shrink to fit
        if (k < 1) for (Paint p : new Paint[]{big, pctP, mid, small}) p.setTextSize(p.getTextSize() * k);
        big.setColor(charging ? Style.ACCENT : Style.FG);
        pctP.setColor(GlassPanel.soft());
        float x = X0;
        c.drawText(pct, x, NUM_Y, big);
        x += big.measureText(pct) + 4;
        if (known) {
            c.drawText("%", x, NUM_Y, pctP);
            x += pctP.measureText("%");
        }
        if (range != null) {
            x = X1 - small.measureText(unit);
            c.drawText(unit, x, NUM_Y, small);
            c.drawText(range, x - mid.measureText(range), NUM_Y, mid);
        }
    }

    /**
     * The route's arrival % on the bar: the part the trip will use is dimmed, with a tick where the
     * battery should be on arrival.
     */
    private void drawArrival(Canvas c, RectF bar, float x) {
        c.save();
        c.clipRect(x, bar.top, bar.right, bar.bottom);
        arrivalShade.setColor(Style.light ? 0x8cffffff : 0x8c000000);
        c.drawRoundRect(bar, 7, 7, arrivalShade);
        c.restore();
        arrivalTick.setColor(Style.FG);
        c.drawRect(x - 1.5f, bar.top - 4, x + 1.5f, bar.bottom + 4, arrivalTick);
    }

    private final Paint arrivalShade = new Paint(Paint.ANTI_ALIAS_FLAG), arrivalTick = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * Charging: a soft band of light sweeps along the filled part of the bar, start to tip, every
     * CHARGE_SWEEP_MS. Only that it is charging and the % are shown (the owner): the car sends no charge
     * power or time to full, and estimates from the % alone weren't good enough to show.
     */
    private void drawChargeSweep(Canvas c, RectF bar) {
        long now = android.os.SystemClock.uptimeMillis();
        float t = (now % CHARGE_SWEEP_MS) / (float) CHARGE_SWEEP_MS;
        float band = Math.max(24, bar.width() * 0.35f);
        float x = bar.left - band + t * (bar.width() + band);
        if (sweepShader == null || sweepWidth != band) {
            sweepWidth = band;
            sweepShader = new LinearGradient(0, 0, band, 0, new int[]{0x00ffffff, 0x99ffffff, 0x00ffffff},
                    null, Shader.TileMode.CLAMP);
            sweep.setShader(sweepShader);
        }
        c.save();
        path.reset();
        path.addRoundRect(bar, 7, 7, Path.Direction.CW);
        c.clipPath(path);
        c.translate(x, 0);
        c.drawRect(0, bar.top, band, bar.bottom, sweep);
        c.restore();
        host.postInvalidateDelayed(33);                     // ~30 fps, only while charging
    }

    private static final long CHARGE_SWEEP_MS = 1600;
    private final Paint sweep = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient sweepShader;
    private float sweepWidth;

    private static final String LAST_SOC = "last_soc", LAST_SOC_TIME = "last_soc_time";
    private static final String SOC_FIELD_MOVES = "soc_field_moves";

    /** Watches the car's own % field; once it has changed, it is trusted from then on (saved). */
    private final BatteryDecoder.LevelWatch levelWatch = new BatteryDecoder.LevelWatch();
    private boolean levelChecked;

    private boolean levelMoves() {
        if (!levelChecked) {
            levelWatch.moved = app.prefs().getBoolean(SOC_FIELD_MOVES, false);
            levelChecked = true;
        }
        if (levelWatch.moved || app.isDemo()) return levelWatch.moved;
        // the field seen to change, or jhmail a range that fits it for 10 s (issue #91, 17 Nov)
        long now = android.os.SystemClock.elapsedRealtime();
        if (levelWatch.seeRange(car.jhmail, car.soc, Units.carMiles(car), now) || levelWatch.see(car.soc, now)) {
            app.prefs().edit().putBoolean(SOC_FIELD_MOVES, true).apply();
        }
        return levelWatch.moved;
    }

    /** Keeps the last live % (and when) for after a sleep; saved when it changes, else once a minute. */
    private void rememberSoc(int soc) {
        long now = System.currentTimeMillis();
        if (savedSoc == soc && now - savedSocAt < 60_000) return;   // checked in memory: this runs every frame
        savedSoc = soc;
        savedSocAt = now;
        app.prefs().edit().putInt(LAST_SOC, soc).putLong(LAST_SOC_TIME, now).apply();
    }

    /** The last % saved, read from settings once and then kept in memory. */
    private int savedSoc = Integer.MIN_VALUE;
    private long savedSocAt;

    private int lastSoc() {
        if (savedSoc == Integer.MIN_VALUE) {
            savedSoc = app.prefs().getInt(LAST_SOC, -1);
            savedSocAt = app.prefs().getLong(LAST_SOC_TIME, 0);
        }
        return savedSoc;
    }

    private int fullRangeKm() { return app.fullRangeKm(); }

    /** The route CarPlay is guiding to (issue #180), or null. */
    private Route route;

    void setRoute(Route next) {
        if (next == null && route == null) return;
        route = next;
        host.invalidate();
    }

    /** jhmail was seen to be the car's range: kept from then on. */
    private boolean jhmailIsRange;

    /** The car's own range (car's unit), or -1 where jhmail isn't one (BatteryDecoder.rangeFromCar). */
    private int carRange(boolean moves) {
        if (!jhmailIsRange) jhmailIsRange = BatteryDecoder.rangeFromCar(car.jhmail, car.soc, moves, Units.carMiles(car)) > 0;
        return jhmailIsRange ? BatteryDecoder.rangeKept(car.jhmail, moves) : -1;
    }
}
