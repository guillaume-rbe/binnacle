package app.binnacle;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * The widget in the middle of the right panel (fork guillaume-rbe, 23 Dec). It picks its page itself
 * (CardChoice): the trip or the music on the road, the sensors while manoeuvring, the car in Park,
 * the charge while charging; the LED strip's page only comes by a swipe. A swipe goes to the next
 * page and holds until the car's situation changes (parked, driving, charging); a finger held on
 * the card pins the page for good, a small pin showing it, and held again lets it go.
 *
 * Music is there only while CarPlay plays something, the charge while charging, the strip while
 * Ruban LED (1.2 or later) is running.
 *
 * Drawn in its own frame (X0..X1 x CARD_TOP..CARD_BOTTOM, design px), which the host maps onto its
 * panel; touches come in the same frame.
 */
final class SwipeCard {

    static final float X0 = 6, X1 = 334, CARD_TOP = 262, CARD_BOTTOM = 594;
    static final int PAGE_TRIP = CardChoice.TRIP, PAGE_MEDIA = CardChoice.MEDIA, PAGE_SENSORS = CardChoice.SENSORS,
            PAGE_CAR = CardChoice.CAR, PAGE_CHARGE = CardChoice.CHARGE, PAGE_STRIP = CardChoice.STRIP, PAGES = CardChoice.PAGES;

    private final View host;
    private final DashApp app;
    private final CarState car;
    private final String pinKey;

    private final Paint tyreText = Style.text(Style.DISPLAY, 38, Style.FG, Paint.Align.LEFT);
    private final Paint carStroke = Style.stroke(Style.MUTED, 2.5f);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    SwipeCard(View host, DashApp app, String pinKey) {
        this.host = host;
        this.app = app;
        this.car = app.car;
        this.pinKey = pinKey;
        int saved = app.prefs().getInt(pinKey, -1);
        pinned = saved >= 0 && saved < PAGES ? saved : -1;
    }

    private final CardChoice choice = new CardChoice();
    /** The page pinned for good, or -1. */
    private int pinned;
    /** The page a swipe went to, or -1, and the situation it was in: it goes when that changes. */
    private int swiped = -1, swipedIn;
    private int shownPage;

    /** What CarPlay is playing; the music page is there only while this isn't null. */
    private NowPlaying nowPlaying;

    void setNowPlaying(NowPlaying now) {
        nowPlaying = now;
        host.invalidate();
    }

    /** CarPlay for a tap on the music (DashActivity: media keys to the iPhone). */
    interface Player {
        /** CarPlay would take a media key now (its session is up). */
        boolean canPlay();
        /**
         * A tap may play paused music again: this dash paused it lately and the car's Bluetooth
         * audio is there (drawing: as last seen, no fresh look).
         */
        boolean resumable(boolean playing, boolean drawing);
        void play();
        void pause();
        void next();
        void previous();
    }

    private Player player;

    void setPlayer(Player p) { player = p; }

    /** CarPlay's state changed (whether it takes a play key): redraws the play button. */
    void carPlayChanged() { host.invalidate(); }

    private boolean available(int page) {
        if (page == PAGE_MEDIA) return nowPlaying != null;
        if (page == PAGE_CHARGE) return choice.situation() == CardChoice.CHARGING;
        if (page == PAGE_STRIP) return app.stripControls().available(SystemClock.elapsedRealtime());
        return page >= 0 && page < PAGES;
    }

    /** The pages there are now, in order (filled by pages()). */
    private final int[] visible = new int[PAGES];

    /** Fills [visible] and returns how many pages there are. */
    private int pages() {
        int n = 0;
        for (int p = 0; p < PAGES; p++) if (available(p)) visible[n++] = p;
        return n;
    }

    /** Where [page] is among the pages there now, or -1. */
    private int indexOf(int page, int n) {
        for (int i = 0; i < n; i++) if (visible[i] == page) return i;
        return -1;
    }

    /** The page to show: the swiped one, the pinned one, or the automatic one. */
    private int cardPage() {
        int auto = choice.page(SystemClock.elapsedRealtime(), car.charging, car.gear, car.speedKmh(), closest(), nowPlaying != null);
        if (swiped >= 0 && swipedIn != choice.situation()) swiped = -1;
        shownPage = available(swiped) ? swiped : available(pinned) ? pinned : auto;
        return shownPage;
    }

    /** The nearest thing any parking sensor sees. */
    private int closest() {
        int near = CarState.SENSOR_NONE;
        for (int i = 0; i < 4; i++) {
            if (car.front[i] > 0) near = Math.min(near, car.front[i]);
            if (car.rear[i] > 0) near = Math.min(near, car.rear[i]);
        }
        return near;
    }

    /** The page on screen, as last drawn. */
    int shown() { return shownPage; }

    /** The next page round the loop in direction dir. */
    private int step(int from, int dir) {
        int n = pages(), i = indexOf(from, n);
        return i < 0 ? cardPage() : visible[((i + dir) % n + n) % n];
    }

    private void setPinned(int page) {
        pinned = page;
        swiped = -1;
        app.prefs().edit().putInt(pinKey, page).apply();
        host.invalidate();
    }

    private final Paint pinFill = Style.fill(Style.MUTED), pinStroke = Style.stroke(Style.MUTED, 2f);
    private static final float PIN_X = X1 - 8, PIN_Y = CARD_BOTTOM - 14, PIN_SCALE = 0.65f;

    /** A small, quiet pin while a page is pinned, even one that waits (music while nothing plays). */
    private void drawPin(Canvas c) {
        if (pinned < 0) return;
        c.save();
        c.scale(PIN_SCALE, PIN_SCALE, PIN_X, PIN_Y);
        Icons.pin(c, PIN_X, PIN_Y, Style.MUTED, path, pinFill, pinStroke);
        c.restore();
    }

    private static final long CARD_SLIDE_MS = 280;
    private float cardPos = Float.NaN;    // set on the first draw (negative is a valid looped position)
    private long cardLastMs;
    private boolean cardMoving;
    /** The page the card last settled on: the same page stays put when pages come or go around it. */
    private int settledPage = -1;
    /** The pages there were at the last draw, one bit each: positions in the loop change with them. */
    private int drawnPages = -1;

    /**
     * Draws the card in its frame. It slides between its pages over CARD_SLIDE_MS per page when it
     * switches, by itself or by a swipe (the owner, 29 Oct).
     */
    void draw(Canvas c) {
        int pageId = cardPage();
        int count = pages();
        int page = Math.max(0, indexOf(pageId, count));   // position in the loop of pages there now
        int mask = 0;
        for (int i = 0; i < count; i++) mask |= 1 << visible[i];
        long now = SystemClock.uptimeMillis();
        // no slide on the first frame, nor when a page comes or goes beside the one showing (Now
        // playing appearing moves Navigation one place along, but it is the same page). Pages that
        // change mid-slide leave the slide's place meaningless in the new order: it ends there and then
        boolean reordered = mask != drawnPages && drawnPages != -1;
        drawnPages = mask;
        if (Float.isNaN(cardPos) || (!cardMoving && pageId == settledPage) || (reordered && cardMoving)) {
            cardPos = page;
            cardMoving = false;
        } else if (reordered) {
            int was = indexOf(settledPage, count);   // the settled page's new place, slid from there
            cardPos = was >= 0 ? was : page;
        }
        // the pages loop (owner, 5 Nov): slide the short way round, from last to first included
        float goal = page;
        while (goal - cardPos > count / 2f) goal -= count;
        while (cardPos - goal > count / 2f) goal += count;
        // the clock starts at the switch itself: the panel may not have drawn for minutes, and the
        // time since that last draw used to finish the slide in one frame (in-car: animated ~20%)
        if (!cardMoving) { cardLastMs = now; cardMoving = cardPos != goal; }
        float step = (now - cardLastMs) / (float) CARD_SLIDE_MS;
        cardLastMs = now;
        cardPos = cardPos < goal ? Math.min(goal, cardPos + step) : Math.max(goal, cardPos - step);
        r.set(X0, CARD_TOP, X1, CARD_BOTTOM);
        float base = (float) Math.floor(cardPos), f = cardPos - base;
        float pos = base + f * f * (3 - 2 * f), width = X1 - X0;
        c.save();
        c.clipRect(r);
        for (int i = 0; i < count; i++) {
            float d = i - pos;
            while (d >= count / 2f) d -= count;      // the page's nearest copy round the loop
            while (d < -count / 2f) d += count;
            float off = d * width;
            if (Math.abs(off) >= width) continue;
            c.save();
            c.translate(off, 0);
            int p = visible[i];
            if (p == PAGE_SENSORS) drawSensorCard(c);
            else if (p == PAGE_MEDIA) drawNowPlaying(c);
            else if (p == PAGE_CAR) drawCar(c);
            else if (p == PAGE_CHARGE) drawCharge(c);
            else if (p == PAGE_STRIP) drawStrip(c);
            else drawTrip(c);
            c.restore();
        }
        c.restore();
        pageDots(c, page, count);
        drawPin(c);
        cardMoving = cardPos != goal;
        if (cardMoving) host.postInvalidateOnAnimation();
        else { cardPos = page; settledPage = pageId; }   // settled: back inside 0..count-1
    }

    /** Page dots at the bottom of the card: which page is showing (its place among [count]). */
    private void pageDots(Canvas c, int page, int count) {
        float cx = (X0 + X1) / 2f;
        for (int p = 0; p < count; p++) {
            dot.setColor(p == page ? Style.FG : Style.DIM);
            c.drawCircle(cx + (p - (count - 1) / 2f) * 14, CARD_BOTTOM - 12, 3.5f, dot);
        }
    }

    // ---- touch: swipe for another page, hold to pin it or let it go ----

    private static final long HOLD_MS = 600;
    private static final float SWIPE_MIN = 40;
    private float swipeX = Float.NaN, swipeY;
    /** The current touch started on the card. */
    private boolean cardTouch;

    private final Runnable hold = new Runnable() {
        @Override public void run() {
            if (Float.isNaN(swipeX)) return;
            swipeX = Float.NaN;                           // this touch is used up: no swipe on release
            host.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            host.playSoundEffect(android.view.SoundEffectConstants.CLICK);
            setPinned(pinned >= 0 ? -1 : shownPage);
        }
    };

    /** A touch in card coordinates (x, y in the card's frame). True while the card owns the gesture. */
    boolean touch(int action, float x, float y) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                cardTouch = !(y < CARD_TOP || y > CARD_BOTTOM || x < X0 || x > X1);
                if (!cardTouch) { swipeX = Float.NaN; return false; }
                swipeX = x; swipeY = y;
                host.postDelayed(hold, HOLD_MS);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!cardTouch) return false;
                if (!Float.isNaN(swipeX) && Math.hypot(x - swipeX, y - swipeY) > SWIPE_MIN / 2) host.removeCallbacks(hold);
                return true;                                  // a used-up hold keeps the gesture to the end
            case MotionEvent.ACTION_UP:
                host.removeCallbacks(hold);
                if (!cardTouch) return false;
                cardTouch = false;
                if (Float.isNaN(swipeX)) return true;
                if (Math.abs(x - swipeX) > SWIPE_MIN && Math.abs(x - swipeX) > Math.abs(y - swipeY)) {
                    swiped = step(shownPage, x < swipeX ? 1 : -1);   // left = next; the pages loop round
                    swipedIn = choice.situation();
                    host.invalidate();
                } else if (Math.hypot(x - swipeX, y - swipeY) <= SWIPE_MIN / 2 && !cardMoving) {
                    tap(x, y);
                }
                swipeX = Float.NaN;
                return true;
            case MotionEvent.ACTION_CANCEL:
                host.removeCallbacks(hold);
                swipeX = Float.NaN;
                boolean was = cardTouch;
                cardTouch = false;
                return was;
        }
        return false;
    }

    /**
     * A tap: the music pauses, and plays again only when this dash paused it (MediaTap, owner 13
     * Dec); the strip's page has its own buttons.
     */
    private void tap(float x, float y) {
        if (shownPage == PAGE_STRIP) { tapStrip(x, y); return; }
        NowPlaying np = nowPlaying;
        if (player == null || shownPage != PAGE_MEDIA || np == null) return;
        boolean previous = x < X0 + 90, next = x > X1 - 90;
        if (y > KEYS_Y - 50 && (previous || next)) {
            if (!np.controls || !player.canPlay()) return;
            click();
            if (next) player.next(); else player.previous();
            return;
        }
        int action = MediaTap.onMedia(np.playing, np.controls, player.canPlay(), player.resumable(np.playing, false));
        if (action == MediaTap.NONE) return;
        click();
        if (action == MediaTap.PAUSE) player.pause(); else player.play();
    }

    private void click() { host.playSoundEffect(android.view.SoundEffectConstants.CLICK); }

    // ---- what the pages share: a quiet title, one big figure, rows of a name and its value ----

    private final Paint title = Style.text(Style.BODY, 24, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint name = Style.text(Style.BODY, 23, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint unitText = Style.text(Style.BODY, 22, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint figure = Style.text(Style.DISPLAY, 70, Style.FG, Paint.Align.LEFT);
    private final Paint value = Style.text(Style.DISPLAY, 34, Style.FG, Paint.Align.LEFT);
    private final Paint box = Style.fill(Style.FG);
    private static final float TITLE_Y = CARD_TOP + 44, FIGURE_Y = CARD_TOP + 116;

    private void title(Canvas c, String text, int colour) {
        Style.size(title, 24);
        title.setColor(colour);
        Style.fit(title, text, X1 - X0);
        c.drawText(text, X0, TITLE_Y, title);
    }

    /** The big figure on the left and another on the right, on one line. */
    private void figures(Canvas c, String big, String unit, int colour, String right, String rightUnit) {
        Style.size(figure, 70);
        Style.size(value, 46);
        Style.size(unitText, 24);
        float k = Math.min(1, (X1 - X0 - 24) / (figure.measureText(big) + value.measureText(right) + unitText.measureText(unit + rightUnit) + 14));
        for (Paint p : new Paint[] {figure, value, unitText}) p.setTextSize(p.getTextSize() * k);
        figure.setColor(colour);
        c.drawText(big, X0, FIGURE_Y, figure);
        c.drawText(unit, X0 + figure.measureText(big) + 8, FIGURE_Y, unitText);
        atRight(c, right, rightUnit, FIGURE_Y);
    }

    private void row(Canvas c, String label, String v, String unit, float y) {
        Style.size(name, 23);
        Style.size(value, 34);
        Style.size(unitText, 22);
        Style.fit(name, label, X1 - X0 - 16 - value.measureText(v) - unitText.measureText(unit));
        c.drawText(label, X0, y, name);
        atRight(c, v, unit, y);
    }

    private void atRight(Canvas c, String v, String unit, float y) {
        float x = X1 - unitText.measureText(unit);
        c.drawText(unit, x, y, unitText);
        c.drawText(v, x - value.measureText(v), y, value);
    }

    private final java.util.Date date = new java.util.Date();
    private final java.text.SimpleDateFormat hour = new java.text.SimpleDateFormat("HH:mm", Locale.FRANCE);

    private String hour(long wall) {
        date.setTime(wall);
        return hour.format(date);
    }

    /** "24" and "min", or "1 h 05" and nothing. */
    private static String[] duration(long ms) {
        long min = ms / 60_000;
        return min < 60 ? new String[] {String.valueOf(min), "min"} : new String[] {String.format(Locale.FRANCE, "%d h %02d", min / 60, min % 60), ""};
    }

    /** These figures move with the clock too, with no word from the car. */
    private void refreshSoon() { host.postInvalidateDelayed(20_000); }

    // ---- the trip (TripLog) ----

    private void drawTrip(Canvas c) {
        TripLog t = app.trip();
        long now = SystemClock.elapsedRealtime();
        title(c, "Trajet", GlassPanel.soft());
        String[] time = t.any() ? duration(t.driveMs(now)) : new String[] {"--", "min"};
        String dist = Units.distLabel(app);
        figures(c, time[0], time[1], Style.FG, t.any() ? String.format(Locale.FRANCE, "%.1f", Units.distance(app, t.km())) : "--", " " + dist);
        float average = t.averageKmh(now), range = t.rangeKm();
        row(c, "Vitesse moyenne", Float.isNaN(average) ? "--" : String.valueOf(Math.round(Units.distance(app, average))), " " + dist + "/h", CARD_TOP + 194);
        row(c, "Départ", t.any() ? hour(t.startWall()) : "--", "", CARD_TOP + 246);
        row(c, "Autonomie réelle", Float.isNaN(range) ? "--" : "≈ " + Math.round(Units.distance(app, range)), " " + dist, CARD_TOP + 298);
        refreshSoon();
    }

    // ---- the car in Park: what is open, and the tyres ----

    private void drawCar(Canvas c) {
        String open = car.openText();
        title(c, open == null ? "Voiture" : open.isEmpty() ? "Tout est fermé" : "Ouvert : " + open,
                open == null ? GlassPanel.soft() : open.isEmpty() ? Style.GOOD : Style.WARN);
        float cx = (X0 + X1) / 2f, top = CARD_TOP + 80, h = 226;
        CarArt a = app.art();
        Bitmap b = a == null ? null : a.top;
        if (b != null) {
            float k = Math.min(150f / b.getWidth(), h / b.getHeight()), w = b.getWidth() * k;
            h = b.getHeight() * k;
            r.set(cx - w / 2, top, cx + w / 2, top + h);
            c.drawBitmap(b, null, r, bmp);
        } else {
            Icons.carTop(c, cx, top + h / 2, 90, 200, carStroke);
        }
        for (int i = 0; i < 4; i++) tyre(c, i, i % 2 == 0, CARD_TOP + (i < 2 ? 144 : 274));
    }

    private void tyre(Canvas c, int i, boolean onLeft, float y) {
        String unit = app.tyreBar() ? "bar" : "psi", v = car.tyre(i, unit);
        String text = v == null ? "--" : v.replace('.', ',');
        Style.size(tyreText, 38);
        Style.size(unitText, 18);
        tyreText.setColor(v == null ? Style.DIM : car.tyreBar(i) < LeftPanelView.LOW_TYRE_BAR ? Style.WARN : Style.FG);
        c.drawText(text, onLeft ? X0 : X1 - tyreText.measureText(text), y, tyreText);
        c.drawText(unit, onLeft ? X0 : X1 - unitText.measureText(unit), y + 24, unitText);
    }

    // ---- the charge (ChargeLog) ----

    private LinearGradient chargeShader;
    private float chargeTip;
    private final Paint chargeFill = new Paint(Paint.ANTI_ALIAS_FLAG);

    private void drawCharge(Canvas c) {
        ChargeLog g = app.charge();
        long wall = System.currentTimeMillis();
        int soc = app.soc();
        title(c, "Recharge", GlassPanel.soft());
        figures(c, soc < 0 ? "--" : String.valueOf(soc), "%", Style.ACCENT, g.active() ? "+ " + g.gained() : "--", " %");
        float top = CARD_TOP + 146, w = X1 - X0;
        r.set(X0, top, X1, top + 14);
        box.setColor(Style.light ? 0x33000000 : 0x40000000);
        c.drawRoundRect(r, 7, 7, box);
        if (soc > 0) {
            float tip = X0 + Math.max(14, w * Math.min(100, soc) / 100f);
            if (chargeShader == null || chargeTip != tip) {
                chargeTip = tip;
                chargeShader = new LinearGradient(X0, 0, tip, 0, CentreView.lerpColor(Style.BG, Style.ACCENT, 0.38f), Style.ACCENT, Shader.TileMode.CLAMP);
                chargeFill.setShader(chargeShader);
            }
            r.right = tip;
            c.drawRoundRect(r, 7, 7, chargeFill);
            box.setColor(0xffffffff);
            c.drawCircle(tip - 7, top + 7, 4.2f, box);
        }
        if (soc < 80) {
            box.setColor(Style.FG);
            c.drawRect(X0 + w * 0.8f - 1.5f, top - 6, X0 + w * 0.8f + 1.5f, top + 20, box);
        }
        long eta = g.etaWall(wall);
        row(c, (g.active() ? g.target() : 80) + " % vers", soc >= 100 ? "pleine" : eta < 0 ? "--" : "≈ " + hour(eta), "", CARD_TOP + 226);
        String[] since = duration(g.active() ? g.sinceMs(wall) : 0);
        row(c, "Branchée depuis", g.active() ? since[0] : "--", since[1].isEmpty() ? "" : " " + since[1], CARD_TOP + 278);
        refreshSoon();
    }

    // ---- the LED strip (StripControls): its colour, brightness, on or off, the animation at a stop ----

    private static final float DOTS_Y = CARD_TOP + 104, DOT = 19, LIGHT_Y = CARD_TOP + 180, KEY_Y = CARD_TOP + 218, KEY = 23, HOLD_Y = CARD_TOP + 290;
    private final Paint ring = Style.stroke(Style.FG, 3), sign = Style.stroke(Style.FG, 3.5f);
    private final float[] hsv = new float[3];

    private int rgb(int[] colour) {
        hsv[0] = colour[0];
        hsv[1] = colour[1] / 100f;
        hsv[2] = 1;
        return Color.HSVToColor(hsv);
    }

    private float dotX(int i, int n) { return X0 + 25 + i * (X1 - X0 - 50) / (n - 1f); }

    private void drawStrip(Canvas c) {
        StripControls s = app.stripControls();
        if (!s.available(SystemClock.elapsedRealtime())) return;     // sliding away
        title(c, "Ruban LED", GlassPanel.soft());
        String state = !s.linked() ? "Pas connecté" : s.on() ? "Allumé" : "Éteint";
        title.setColor(s.linked() && s.on() ? Style.GOOD : Style.MUTED);
        c.drawText(state, X1 - title.measureText(state), TITLE_Y, title);

        int n = s.colourCount(), chosen = s.chosen();
        for (int i = 0; i < n; i++) {
            box.setColor(rgb(s.colourAt(i)));
            c.drawCircle(dotX(i, n), DOTS_Y, DOT, box);
            if (i == chosen) c.drawCircle(dotX(i, n), DOTS_Y, DOT + 5, ring);
        }

        row(c, s.night() ? "Luminosité (nuit)" : "Luminosité", String.valueOf(s.pct()), " %", LIGHT_Y);
        for (int side = -1; side <= 1; side += 2) {
            float x = side < 0 ? X0 + KEY : X1 - KEY;
            box.setColor(Style.light ? 0x12000000 : 0x18ffffff);
            c.drawCircle(x, KEY_Y, KEY, box);
            c.drawLine(x - 8, KEY_Y, x + 8, KEY_Y, sign);
            if (side > 0) c.drawLine(x, KEY_Y - 8, x, KEY_Y + 8, sign);
        }
        float left = X0 + 2 * KEY + 16, right = X1 - 2 * KEY - 16;
        r.set(left, KEY_Y - 7, right, KEY_Y + 7);
        box.setColor(Style.light ? 0x33000000 : 0x40000000);
        c.drawRoundRect(r, 7, 7, box);
        r.right = left + Math.max(14, (right - left) * s.pct() / 100f);
        box.setColor(rgb(new int[] {s.colourAt(Math.max(0, chosen))[0], s.colourAt(Math.max(0, chosen))[1]}));
        c.drawRoundRect(r, 7, 7, box);

        row(c, "Animation à l'arrêt", s.hold() ? "Oui" : "Non", "", HOLD_Y);
    }

    private void tapStrip(float x, float y) {
        StripControls s = app.stripControls();
        if (!s.available(SystemClock.elapsedRealtime())) return;
        int[] order = null;
        if (y < CARD_TOP + 66) {
            if (x > (X0 + X1) / 2) order = s.toggle();
        } else if (y < CARD_TOP + 146) {
            int n = s.colourCount();
            order = s.pick(Math.max(0, Math.min(n - 1, Math.round((x - X0 - 25) * (n - 1) / (X1 - X0 - 50)))));
        } else if (y < CARD_TOP + 254) {
            if (x < X0 + 100) order = s.brighter(-1);
            else if (x > X1 - 100) order = s.brighter(1);
        } else {
            order = s.toggleHold();
        }
        if (order == null) return;
        click();
        app.sendStrip(order);
        host.invalidate();
    }

    // ---- the parking sensors ----

    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    { arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND); arc.setStrokeWidth(6); }
    private static final float[] FRONT = {200, 237, 273, 310}, REAR = {125, 88, 52, 15};

    /** Top-down car with every sensor's arcs around it: front above, rear below. */
    private void drawSensorCard(Canvas c) {
        float cx = (X0 + X1) / 2f, cy = (CARD_TOP + CARD_BOTTOM) / 2f - 6;   // no title: the graphic gets the card
        CarArt a = app.art();
        Bitmap b = a == null ? null : a.top;
        float w = 80, h = 168;
        if (b != null) {
            float k = Math.min(90f / b.getWidth(), 168f / b.getHeight());
            w = b.getWidth() * k; h = b.getHeight() * k;
            r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            c.drawBitmap(b, null, r, bmp);
        } else {
            Icons.carTop(c, cx, cy, w, h, carStroke);
        }
        float rx0 = w * 0.95f, ry0 = h * 0.6f;
        int closest = CarState.SENSOR_NONE;
        for (int side = 0; side < 2; side++) {
            int[] v = side == 0 ? car.front : car.rear;
            float[] starts = side == 0 ? FRONT : REAR;
            for (int i = 0; i < 4; i++) {
                int d = v[i];
                boolean seen = d > 0 && d < CarState.SENSOR_NONE;
                if (seen) closest = Math.min(closest, d);
                int lit = !seen ? -1 : d <= 2 ? 0 : d <= 4 ? 1 : d <= 7 ? 2 : 3;
                int col = !seen ? Style.MUTED : d <= 2 ? Style.BAD : d <= 4 ? 0xffff8a3d : d <= 7 ? Style.WARN : Style.GOOD;
                int idx = i;   // feed order is left to right; seen from above (nose up) left is left at both ends
                for (int band = 0; band < 4; band++) {
                    float rx = rx0 + 12 * band, ry = ry0 + 12 * band;
                    r.set(cx - rx, cy - ry, cx + rx, cy + ry);
                    arc.setColor(col);
                    arc.setAlpha(!seen || band < lit ? 40 : band == lit ? 255 : 255 * 2 / (band - lit + 3));
                    c.drawArc(r, starts[idx], 30, false, arc);
                }
            }
        }
    }

    /**
     * The music is paused and a tap plays it again: the iPhone takes media controls (its media
     * remote is up), CarPlay's session takes keys and this dash paused it with the car listening.
     * Otherwise the paused page is grey with no button.
     */
    private boolean playable() {
        NowPlaying np = nowPlaying;
        return np != null && !np.playing && np.controls && player != null && player.canPlay() && player.resumable(false, true);
    }

    // Now playing (fork guillaume-rbe, 23 Dec: compact, as in the owner's picture): a small cover with
    // the title and artist beside it, a wave whose light part is how far the song is, and previous,
    // pause and next. The keys are there only while the iPhone takes media controls; paused, play is
    // there only when a tap plays it again (MediaTap, owner 13 Dec).
    private static final float ART = 96, ART_Y = CARD_TOP + 26, WAVE_Y = CARD_TOP + 180, KEYS_Y = CARD_TOP + 278;
    private final Paint npTitle = Style.text(Style.BODY_BOLD, 27, Style.FG, Paint.Align.LEFT);
    private final Paint npArtist = Style.text(Style.BODY, 22, GlassPanel.soft(), Paint.Align.LEFT);
    private final Paint npTime = Style.text(Style.BODY, 17, Style.MUTED, Paint.Align.LEFT);
    private final Paint npBg = Style.fill(Style.light ? 0x14000000 : 0x14ffffff), npNote = Style.stroke(Style.DIM, 5), key = Style.fill(Style.FG);
    private final Path npClip = new Path();

    private void drawNowPlaying(Canvas c) {
        NowPlaying np = nowPlaying;
        if (np == null) return;
        r.set(X0, ART_Y, X0 + ART, ART_Y + ART);
        c.save();
        npClip.reset();
        npClip.addRoundRect(r, 14, 14, Path.Direction.CW);
        c.clipPath(npClip);
        c.drawRect(r, npBg);
        if (np.art != null) {
            bmp.setAlpha(np.playing ? 255 : 130);
            c.drawBitmap(np.art, null, r, bmp);
            bmp.setAlpha(255);
        } else {
            c.save();
            c.scale(0.8f, 0.8f, r.centerX(), r.centerY());
            musicNote(c, r.centerX(), r.centerY());
            c.restore();
        }
        c.restore();

        float tx = X0 + ART + 20, tw = X1 - tx;
        Style.size(npTitle, 27);
        Style.size(npArtist, 22);
        npTitle.setColor(np.playing ? Style.FG : Style.MUTED);
        c.drawText(ellipsize(np.title.isEmpty() ? np.app : np.title, npTitle, tw), tx, ART_Y + 42, npTitle);
        String by = np.artist.isEmpty() ? np.album : np.artist;
        if (!by.isEmpty()) c.drawText(ellipsize(by, npArtist, tw), tx, ART_Y + 76, npArtist);

        long at = np.positionNowMs();
        drawWave(c, np.title.hashCode() * 31 + np.artist.hashCode(), np.durationMs > 0 ? at / (float) np.durationMs : 0);
        if (np.durationMs > 0) {
            c.drawText(clock(at), X0, WAVE_Y + 46, npTime);
            String end = clock(np.durationMs);
            c.drawText(end, X1 - npTime.measureText(end), WAVE_Y + 46, npTime);
            if (np.playing) host.postInvalidateDelayed(1000 - at % 1000);
        }

        if (!np.controls) return;
        float cx = (X0 + X1) / 2f;
        key.setColor(GlassPanel.soft());
        skip(c, X0 + 16, -1);
        skip(c, X1 - 16, 1);
        key.setColor(Style.FG);
        if (np.playing) {
            r.set(cx - 15, KEYS_Y - 20, cx - 5, KEYS_Y + 20);
            c.drawRoundRect(r, 2.5f, 2.5f, key);
            r.set(cx + 5, KEYS_Y - 20, cx + 15, KEYS_Y + 20);
            c.drawRoundRect(r, 2.5f, 2.5f, key);
        } else {
            key.setAlpha(playable() ? 255 : 90);
            triangle(c, cx - 14, cx + 20, KEYS_Y, 21);
            key.setAlpha(255);
        }
    }

    /** Not the sound itself, which the dash never gets: a drawing of its own for each song. */
    private void drawWave(Canvas c, int seed, float done) {
        final int n = 66;
        int h = seed;
        for (int i = 0; i < n; i++) {
            h = h * 1103515245 + 12345;                     // the same song always draws the same wave
            float t = i / (n - 1f), rnd = (h >>> 16 & 0x7fff) / 32767f;
            float swell = 0.5f + 0.5f * (float) Math.sin(t * Math.PI * 2.6 + (seed & 7));
            float half = 2 + (float) Math.sin(Math.PI * t) * swell * (4 + 11 * rnd);
            float x = X0 + 1.4f + t * (X1 - X0 - 2.8f);
            key.setColor(t <= done ? Style.FG : Style.light ? 0xffaab4c1 : 0xff5b6777);
            r.set(x - 1.4f, WAVE_Y - half, x + 1.4f, WAVE_Y + half);
            c.drawRoundRect(r, 1.4f, 1.4f, key);
        }
    }

    private void skip(Canvas c, float x, int d) {
        triangle(c, x - d * 13, x + d * 9, KEYS_Y, 15);
        r.set(d > 0 ? x + 10 : x - 15, KEYS_Y - 15, d > 0 ? x + 15 : x - 10, KEYS_Y + 15);
        c.drawRoundRect(r, 1.5f, 1.5f, key);
    }

    private void triangle(Canvas c, float back, float tip, float y, float half) {
        path.reset();
        path.moveTo(back, y - half);
        path.lineTo(tip, y);
        path.lineTo(back, y + half);
        path.close();
        c.drawPath(path, key);
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.FRANCE, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.FRANCE, "%d:%02d", s / 60, s % 60);
    }

    private void musicNote(Canvas c, float x, float y) {
        c.drawCircle(x - 12, y + 24, 12, npNote);
        c.drawLine(x, y + 24, x, y - 30, npNote);
        c.drawLine(x, y - 30, x + 20, y - 18, npNote);
    }

    private static String ellipsize(String text, Paint p, float maxW) {
        if (p.measureText(text) <= maxW) return text;
        int n = p.breakText(text, true, maxW - p.measureText("…"), null);
        return text.substring(0, Math.max(0, n)).trim() + "…";
    }
}
