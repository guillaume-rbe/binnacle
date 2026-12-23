package app.binnacle;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * The swipe card: tyres, efficiency, parking sensors, Now playing while CarPlay plays, and
 * Navigation while Apple Maps guides (owner, 4 Dec). The
 * right column always has one; the left column has a second one while the big dial is in the
 * centre (the owner, 15 Nov). A page never shows on both at once: while both cards are up, the
 * one chosen less recently (by a swipe or a pin) steps on to the next free page.
 *
 * Drawn in the right column's card frame (X0..X1 x CARD_TOP..CARD_BOTTOM, design px); the host
 * maps that frame onto its own rect (Canvas translate and scale) and hands touches over in the
 * same frame.
 *
 * Pages left to right: tyres, efficiency, parking sensors, Now playing, Navigation (owner, 5 Nov:
 * sensors next to Now playing, so switching between the two doesn't slide past the others); Now
 * playing and Navigation are only there while they have something to show. Automatic choice on
 * the right: sensors whenever the car isn't driving (below 10 km/h, or speed not known yet: the
 * dash nearly always starts parked, and tyre pressures only arrive once driving), tyres while
 * driving, or, while CarPlay is in the centre window, Navigation during a route and Now playing
 * while something plays; on the left: Now playing while CarPlay plays, efficiency otherwise (the
 * left card is only up while CarPlay is hidden, when the next-turn card over the centre already
 * shows the turn). That automatic choice is only the starting
 * point: a swipe moves one page and keeps it, across drives and restarts (the owner, 30 Nov: the
 * cards should change only when the user changes them). Each layout keeps its own choice: one
 * card (the right card alone: CarPlay in the centre, or the compact dial on the left) and two
 * cards (the big dial in the centre: left and right), so going between CarPlay and the dial
 * brings back that layout's pages. A
 * small pin shows while a choice is kept; holding a finger on the card drops it, back to the
 * automatic page (the owner, 3 Nov: no button, only a small pin).
 */
final class SwipeCard {

    static final float X0 = 6, X1 = 334, CARD_TOP = 262, CARD_BOTTOM = 594;
    static final int PAGE_TYRES = 0, PAGE_EFFICIENCY = 1, PAGE_SENSORS = 2, PAGE_MEDIA = 3, PAGE_NAV = 4, PAGES = 5;

    private final View host;
    private final DashApp app;
    private final CarState car;
    private final boolean left;
    /** Saved pages: [pinKey] for the one-card layout, [pinKey]_multi for the two-card one. */
    private final String pinKey, pinKeyMulti;
    /** The card in the other column (set on both by link()). */
    private SwipeCard other;
    /** Up on screen: the left card only while the big dial is in the centre. */
    private boolean shown = true;

    private final Paint line = Style.fill(Style.LINE);
    private final Paint psi = Style.text(Style.DISPLAY, Style.T_TYRE, Style.FG, Paint.Align.CENTER);
    private final Paint tyreLbl = Style.text(Style.BODY, Style.T_TYRE_POS, Style.MUTED, Paint.Align.CENTER);
    private final Paint carStroke = Style.stroke(Style.MUTED, 2.5f);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    SwipeCard(View host, DashApp app, boolean left, String pinKey) {
        this.host = host;
        this.app = app;
        this.car = app.car;
        this.left = left;
        this.pinKey = pinKey;
        this.pinKeyMulti = pinKey + "_multi";
        pinnedSingle = valid(app.prefs().getInt(pinKey, -1));
        // before 30 Nov one pin served both layouts: it carries over to the two-card one, saved at
        // once so a later one-card choice can't follow it there at the next start
        if (app.prefs().contains(pinKeyMulti)) {
            pinnedMulti = valid(app.prefs().getInt(pinKeyMulti, -1));
        } else {
            pinnedMulti = pinnedSingle;
            app.prefs().edit().putInt(pinKeyMulti, pinnedMulti).apply();
        }
        // a choice from before a restart still counts
        if (pinnedSingle >= 0) chosenAtSingle = 1;
        if (pinnedMulti >= 0) chosenAtMulti = 1;
    }

    private static int valid(int page) {
        return page >= 0 && page < PAGES ? page : -1;
    }

    /** Pinned page as migrated from an older setting (the right card only): both layouts. */
    void restorePin(int page) {
        pinnedSingle = pinnedMulti = valid(page);
        app.prefs().edit().putInt(pinKeyMulti, pinnedMulti).apply();
        chosenAtSingle = chosenAtMulti = pinnedSingle >= 0 ? 1 : 0;
    }

    static void link(SwipeCard a, SwipeCard b) {
        a.other = b;
        b.other = a;
    }

    void setShown(boolean on) {
        if (on == shown) return;
        shown = on;
        if (!on) {                       // a hold or swipe under way ends with the card
            host.removeCallbacks(hold);
            swipeX = Float.NaN;
            cardTouch = false;
        }
        host.invalidate();
        if (other != null) other.host.invalidate();
        pageMoved();
    }

    boolean shown() { return shown; }

    /** Told when the page on screen may have changed (DashActivity: the next-turn card). */
    private Runnable onPage;

    void setOnPage(Runnable r) { onPage = r; }

    private void pageMoved() {
        if (onPage != null) onPage.run();
    }

    /**
     * The Navigation page is up on this card: the next-turn card over the centre stands down
     * meanwhile, as it would show the same turn twice (owner, 5 Dec).
     */
    boolean showsNavigation() {
        return shown && route != null && page() == PAGE_NAV;
    }

    /** Kept page per layout, or -1: automatic. */
    private int pinnedSingle, pinnedMulti;
    /** When this card's page was last chosen by hand per layout (uptime ms), 0 = never: decides a clash. */
    private long chosenAtSingle, chosenAtMulti;
    private int shownPage;

    /** Both cards are up (the big dial in the centre), rather than this one alone. */
    private boolean multi() {
        return shown && other != null && other.shown;
    }

    /** This layout's kept page, or -1. */
    private int pinned() {
        return multi() ? pinnedMulti : pinnedSingle;
    }

    private long chosenAt() {
        return multi() ? chosenAtMulti : chosenAtSingle;
    }

    /** What CarPlay is playing; the Now playing page is there only while this isn't null. */
    private NowPlaying nowPlaying;

    void setNowPlaying(NowPlaying now) {
        nowPlaying = now;
        host.invalidate();
    }

    /** The route Apple Maps is guiding to; the Navigation page is there only while this isn't null. */
    private Route route;

    void setRoute(Route next) {
        route = next;
        host.invalidate();
    }

    /** CarPlay for a tap on the card (DashActivity: media keys to the iPhone, CarPlay in the centre). */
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
        /** CarPlay is connected and could be brought up in the centre (it isn't on screen). */
        boolean canOpen();
        void open();
    }

    /** CarPlay for taps: Now playing pauses or plays, Navigation brings CarPlay up (MediaTap). */
    private Player player;

    void setPlayer(Player p) { player = p; }

    /** CarPlay's state changed (whether it takes a play key): redraws the play button. */
    void carPlayChanged() { host.invalidate(); }

    /** CarPlay fills the centre window (DashActivity): the right card takes Navigation or Now playing. */
    private boolean carplayCentre;

    void setCarPlayCentre(boolean on) {
        if (on == carplayCentre) return;
        carplayCentre = on;
        host.invalidate();
    }

    /** Whether a page is there now: Now playing while CarPlay plays something, Navigation during a route. */
    private boolean available(int page) {
        if (page == PAGE_MEDIA) return nowPlaying != null;
        if (page == PAGE_NAV) return route != null;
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

    /** The page this card would show on its own. */
    private int wanted() {
        int pinned = pinned();   // a pin or swipe to Now playing or Navigation waits while it has nothing
        if (pinned >= 0 && available(pinned)) return pinned;
        if (left) return available(PAGE_MEDIA) ? PAGE_MEDIA : PAGE_EFFICIENCY;
        // fork guillaume-rbe, 23 Dec: one card, on the right. Music as soon as there is some, whether
        // CarPlay is on screen or not; something near a slow car; otherwise the trip.
        if (available(PAGE_MEDIA)) return PAGE_MEDIA;
        return car.speedKmh() < 10 && near() ? PAGE_SENSORS : PAGE_EFFICIENCY;
    }

    /** A parking sensor sees something. */
    private boolean near() {
        for (int[] row : new int[][]{car.front, car.rear})
            for (int d : row) if (d > 0 && d < CarState.SENSOR_NONE) return true;
        return false;
    }

    private boolean chosen() {
        int pinned = pinned();
        return pinned >= 0 && available(pinned);
    }

    /** True if this card keeps the page when both want the same one. */
    private boolean wins() {
        boolean mine = chosen(), theirs = other.chosen();
        if (mine != theirs) return mine;
        long mineAt = chosenAt(), theirsAt = other.chosenAt();
        if (mineAt != theirsAt) return mineAt > theirsAt;
        return left;   // two automatic choices can't clash today; the left card keeps it if they ever do
    }

    /** The page this card shows now: its own choice, or the next free one if it lost a clash. */
    private int page() {
        int w = wanted();
        if (other == null || !other.shown || !shown) return w;
        int ow = other.wanted();
        return w != ow || wins() ? w : step(w, 1, ow);
    }

    /** The page the other card shows, or -1 while either is hidden. */
    private int otherPage() {
        if (other == null || !other.shown || !shown) return -1;
        return other.page();
    }

    private int cardPage() {
        shownPage = page();
        return shownPage;
    }

    /** The page on screen is [page] (as last drawn). */
    boolean shows(int page) { return shown && shownPage == page; }

    /** The next page round the loop in direction dir, skipping the page the other card shows. */
    private int step(int from, int dir, int skip) {
        // a page that went since the last draw (the route ended, the music went): from the page
        // the card shows now instead, so a swipe never keeps a page that isn't there
        if (!available(from)) from = page();
        int n = pages(), i = indexOf(from, n);
        if (i < 0) return from;
        for (int k = 0; k < n; k++) {
            i = ((i + dir) % n + n) % n;
            if (visible[i] != skip) return visible[i];
        }
        return from;
    }

    /** Keeps [page] (-1: automatic again) for one layout: the one on screen when the touch began. */
    private void setPinned(int page, boolean forMulti) {
        long now = SystemClock.uptimeMillis();
        if (forMulti) {
            pinnedMulti = page;
            chosenAtMulti = now;
            app.prefs().edit().putInt(pinKeyMulti, page).apply();
        } else {
            pinnedSingle = page;
            chosenAtSingle = now;
            app.prefs().edit().putInt(pinKey, page).apply();
        }
        changed();
    }

    private void changed() {
        host.invalidate();
        if (other != null) other.host.invalidate();
        pageMoved();
    }

    private final Paint pinFill = Style.fill(Style.MUTED), pinStroke = Style.stroke(Style.MUTED, 2f);
    private static final float PIN_X = X1 - 8, PIN_Y = CARD_BOTTOM - 14, PIN_SCALE = 0.65f;

    /** Only an indicator: a small, quiet pin while a page is kept (the owner, 3 Nov: subtler, smaller). */
    private void drawPin(Canvas c) {
        // shown whenever this layout keeps a page, even one that waits (Now playing while nothing
        // plays, Navigation without a route): the pin and the hold that drops it always go together
        if (pinned() < 0) return;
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
            else if (p == PAGE_TYRES) drawTyres(c);
            else if (p == PAGE_EFFICIENCY) drawEfficiency(c);
            else if (p == PAGE_MEDIA) drawNowPlaying(c);
            else drawNavigation(c);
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

    // ---- touch: swipe for the next page (kept), hold to go back to automatic ----

    private static final long HOLD_MS = 600;
    private static final float SWIPE_MIN = 40;
    private float swipeX = Float.NaN, swipeY;
    /** The current touch started on the card. */
    private boolean cardTouch;
    /** The layout on screen when the touch began: its choice is the one a swipe or hold changes. */
    private boolean touchMulti;

    /** Long press on the card: drop this layout's kept page, back to automatic. Cancelled by a swipe or lifting early. */
    private final Runnable hold = new Runnable() {
        @Override public void run() {
            if (Float.isNaN(swipeX)) return;
            swipeX = Float.NaN;                           // this touch is used up: no swipe on release
            host.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            host.playSoundEffect(android.view.SoundEffectConstants.CLICK);
            setPinned(-1, touchMulti);
        }
    };

    /**
     * A touch in card coordinates (x, y in the card's frame). True while the card owns the gesture.
     * A horizontal swipe moves one page (left = next), past the page the other card shows.
     */
    boolean touch(int action, float x, float y) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                cardTouch = shown && !(y < CARD_TOP || y > CARD_BOTTOM || x < X0 || x > X1);
                if (!cardTouch) { swipeX = Float.NaN; return false; }
                swipeX = x; swipeY = y;
                touchMulti = multi();
                // only a kept page has something to drop
                if (pinned() >= 0) host.postDelayed(hold, HOLD_MS);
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
                if (touchMulti != multi()) { swipeX = Float.NaN; return true; }   // the layout changed under the finger
                if (Math.abs(x - swipeX) > SWIPE_MIN && Math.abs(x - swipeX) > Math.abs(y - swipeY)) {
                    int next = step(shownPage, x < swipeX ? 1 : -1, otherPage());   // the pages loop round
                    setPinned(next, touchMulti);                    // kept for this layout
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

    // ---- pages (moved from RightPanelView) ----

    /** Tyre display unit: psi by default (what the car and the stock dash show), or bar. */
    private String tyreUnit() {
        return app.tyreBar() ? "bar" : "psi";
    }

    private void drawTyres(Canvas c) {
        float cx = (X0 + X1) / 2f, cy = (CARD_TOP + CARD_BOTTOM) / 2f - 6;   // no title (the owner): the unit goes under each value
        CarArt a = app.art();
        Bitmap b = a == null ? null : a.top;
        if (b != null) {
            float k = Math.min(140f / b.getWidth(), 250f / b.getHeight());
            float w = b.getWidth() * k, h = b.getHeight() * k;
            r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            c.drawBitmap(b, null, r, bmp);
        } else {
            Icons.carTop(c, cx, cy, 62, 140, carStroke);
        }
        tyre(c, 0, X0 + 46, 352);
        tyre(c, 1, X1 - 46, 352);
        tyre(c, 2, X0 + 46, 500);
        tyre(c, 3, X1 - 46, 500);
    }

    private final float[] graph = new float[EfficiencyTracker.BUCKETS];
    private final Paint bar = Style.fill(Style.WARN);
    private final Paint effBig = Style.text(Style.DISPLAY, 66, Style.FG, Paint.Align.LEFT);
    private final Paint centred = Style.text(Style.BODY, Style.T_SMALL, Style.MUTED, Paint.Align.CENTER);

    /**
     * Efficiency, kept to a glance (in-car, 1 Nov: too many words): the net Wh/km over the last
     * 5 km, a 15-minute strip of power (amber, up) and regen (green, down), and one line for this
     * drive's distance and average (EfficiencyTracker; power taken as kW).
     */
    private void drawEfficiency(Canvas c) {
        EfficiencyTracker eff = app.efficiency();
        // While the car's power reading is unusable the power comes from speed alone (PowerDecoder),
        // which can't see heating or the cabin: on a short winter drive that is most of the energy,
        // so the figure came out at a quarter of the car's own (issue #91, 17 Nov: 103 vs 410). No
        // figure then rather than a wrong one, for the rest of the drive once any of it was estimated.
        Style.size(small, 24);
        c.drawText("Trajet", X0, CARD_TOP + 44, small);
        Style.size(effBig, 66);
        String v = consumption(app);
        c.drawText(v, X0, CARD_TOP + 116, effBig);
        c.drawText(consumptionUnit(app), X0 + effBig.measureText(v) + 10, CARD_TOP + 116, small);

        // graph: zero line low in the middle, power up in amber, regen down in green, 15 min wide
        float gTop = CARD_TOP + 146, gBottom = CARD_TOP + 292, zero = gTop + (gBottom - gTop) * 0.62f;
        float gx0 = X0, gx1 = X1;
        c.drawRect(gx0, zero - 0.75f, gx1, zero + 0.75f, line);
        // a slot per 10 s of the last 15 min up to now (same clock as the feed), newest on the right
        eff.graph(android.os.SystemClock.elapsedRealtime(), graph);
        float bw = (gx1 - gx0) / EfficiencyTracker.BUCKETS;
        for (int k = 0; k < EfficiencyTracker.BUCKETS; k++) {
            float kw = graph[k], x = gx0 + k * bw;
            if (kw == 0) continue;
            if (kw > 0) {
                float h = Math.min(1f, kw / GRAPH_MAX_KW) * (zero - gTop);
                bar.setColor(Style.WARN);
                c.drawRect(x, zero - h, x + bw - 1, zero, bar);
            } else {
                float h = Math.min(1f, -kw / GRAPH_MAX_REGEN_KW) * (gBottom - zero);
                bar.setColor(Style.GOOD);
                c.drawRect(x, zero, x + bw - 1, zero + h, bar);
            }
        }
    }

    /** This drive's consumption as people say it here, "14,2" (kWh/100 km); "--" when it isn't known. */
    static String consumption(DashApp app) {
        EfficiencyTracker eff = app.efficiency();
        float wh = app.car.powerEstimated() || eff.estimatedThisDrive() ? Float.NaN : eff.recentWhPerKm();
        return Float.isNaN(wh) ? "--" : String.format(Locale.FRANCE, "%.1f", Units.perDistance(app, wh) / 10);
    }

    static String consumptionUnit(DashApp app) { return "kWh/100 " + Units.distLabel(app); }

    static String tripDistance(DashApp app) {
        double km = app.efficiency().tripKm();
        return km < 0.05 ? "--" : String.format(Locale.FRANCE, "%.1f", Units.distance(app, km));
    }

    private final Paint small = Style.text(Style.BODY, 24, GlassPanel.soft(), Paint.Align.LEFT);

    /** Graph full scale: power and regen of this size fill their half (taller bars are capped). */
    private static final float GRAPH_MAX_KW = 80, GRAPH_MAX_REGEN_KW = 50;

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

    private void tyre(Canvas c, int i, float x, float y) {
        String v = car.tyre(i, tyreUnit());
        String text = v == null ? "--" : v;
        psi.setColor(v == null ? Style.DIM : Style.FG);
        Style.size(psi, Style.T_TYRE);
        Style.fit(psi, text, 86);
        c.drawText(text, x, y, psi);
        Style.size(tyreLbl, Style.T_TYRE_POS);
        // the unit only: each reading sits beside its own tyre (owner, 10 Nov: FL/FR/RL/RR were noise)
        c.drawText(tyreUnit(), x, y + 22, tyreLbl);
    }

    /**
     * A tap on the page showing (owner, 13 Dec): Now playing pauses playing music and plays paused
     * music again only when this dash paused it; Navigation brings up CarPlay in the centre (MediaTap).
     */
    private void tap(float x, float y) {
        if (player == null) return;
        int action = MediaTap.NONE;
        NowPlaying np = nowPlaying;
        if (shownPage == PAGE_MEDIA && np != null) {
            boolean previous = x < X0 + 90, next = x > X1 - 90;
            if (y > KEYS_Y - 50 && (previous || next)) {
                if (!np.controls || !player.canPlay()) return;
                host.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                if (next) player.next(); else player.previous();
                return;
            }
            action = MediaTap.onMedia(np.playing, np.controls, player.canPlay(), player.resumable(np.playing, false));
        } else if (shownPage == PAGE_NAV && route != null) {
            action = MediaTap.onNavigation(player.canOpen());
        }
        if (action == MediaTap.NONE) return;
        host.playSoundEffect(android.view.SoundEffectConstants.CLICK);
        if (action == MediaTap.PAUSE) player.pause();
        else if (action == MediaTap.PLAY) player.play();
        else player.open();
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

    // Navigation page layout (design px), like the next-turn card (owner, 5 Dec: all too small):
    // a big arrow beside a large distance and the move on two lines, the road under them at the
    // body size, then a rule, the arrival time and what is left of the route
    private static final float NAV_ARROW_X = X0 + 52, NAV_ARROW_Y = CARD_TOP + 70, NAV_ARROW_SCALE = 1.2f,
            NAV_TEXT_X = X0 + 104, NAV_DIST_Y = CARD_TOP + 72, NAV_MOVE_Y = CARD_TOP + 110,
            NAV_ROAD_Y = CARD_TOP + 168, NAV_RULE_Y = CARD_TOP + 216,
            NAV_ARRIVE_Y = CARD_TOP + 254, NAV_LEFT_Y = CARD_TOP + 284;
    private static final float NAV_DIST = 58, NAV_UNITS = 26, NAV_MOVE = 26, NAV_MOVE_MIN = 21;
    private final Paint navArrow = Style.stroke(Style.ACCENT, 8);
    { navArrow.setStrokeCap(Paint.Cap.ROUND); navArrow.setStrokeJoin(Paint.Join.ROUND); }
    private final Paint navDist = Style.text(Style.DISPLAY, NAV_DIST, Style.FG, Paint.Align.LEFT);
    private final Paint navUnits = Style.text(Style.BODY_BOLD, NAV_UNITS, Style.FG, Paint.Align.LEFT);
    private final Paint navMove = Style.text(Style.BODY_BOLD, NAV_MOVE, Style.FG, Paint.Align.LEFT);
    private final Paint navText = Style.text(Style.BODY, 19, Style.FG, Paint.Align.CENTER);
    private final Paint navArrive = Style.text(Style.BODY_BOLD, 22, Style.FG, Paint.Align.CENTER);
    private final Paint navLeft = Style.text(Style.BODY, 18, Style.MUTED, Paint.Align.CENTER);
    private final java.util.Date navEta = new java.util.Date();
    /** The unit's 12 or 24-hour clock (a change of either rebuilds the dash). */
    private java.text.DateFormat timeFormat;

    /**
     * Navigation (Apple Maps over CarPlay, owner 4 Dec): the next turn as the next-turn card has it
     * (the arrow beside a large "300 m" over "Turn left", "Main St" below), then "Arrive 14:32"
     * and "12 km · 18 min". With no turn yet, the distance left and where it goes take its place.
     * On arrival, for Route.ARRIVED_HOLD_MS: the arrive pin, a large "Arrived", where it went, and
     * the time it got there.
     */
    private void drawNavigation(Canvas c) {
        Route rt = route;
        if (rt == null) return;
        float cx = (X0 + X1) / 2f, textW = X1 - X0 - 32, sideW = X1 - 12 - NAV_TEXT_X;
        String km = Route.distanceText(Units.distance(app, rt.distanceM / 1000.0)) + " " + Units.distLabel(app);
        Route.Turn t = rt.turn;
        c.save();
        c.translate(NAV_ARROW_X, NAV_ARROW_Y);
        c.scale(NAV_ARROW_SCALE, NAV_ARROW_SCALE);
        navArrow.setColor(Style.ACCENT);
        navArrow.setStrokeWidth(8 / NAV_ARROW_SCALE);   // a bigger arrow, the usual stroke
        Icons.turnArrow(c, t != null ? t.arrow() : Route.ARROW_ARRIVE, path, navArrow);
        c.restore();

        // beside the arrow: the distance (digits large, units smaller), then the move
        String num, units;
        if (rt.arrived) {
            num = Route.Turn.ARRIVED;           // in the distance's place; where it went beside it below
            units = "";
        } else if (t != null) {
            num = t.distance;                   // never a bare unit when the iPhone sent no number
            units = t.distance.isEmpty() ? "" : t.units;
        } else {
            num = Route.distanceText(Units.distance(app, rt.distanceM / 1000.0));
            units = Units.distLabel(app);
        }
        Style.size(navUnits, NAV_UNITS);
        navUnits.setColor(Style.FG);
        float unitsW = units.isEmpty() ? 0 : navUnits.measureText(units) + 6;
        Style.size(navDist, NAV_DIST);
        navDist.setColor(Style.FG);
        // clear of the pin in the corner while this page is kept
        Style.fit(navDist, num, sideW - unitsW - (pinned() >= 0 ? 22 : 0));
        c.drawText(num, NAV_TEXT_X, NAV_DIST_Y, navDist);
        if (!units.isEmpty()) c.drawText(units, NAV_TEXT_X + navDist.measureText(num) + 6, NAV_DIST_Y, navUnits);

        // the move, as the next-turn card words it (owner, 4 Dec); a long one ("Roundabout, 2nd
        // exit") goes a little smaller, then onto a second line rather than lose its end
        // before the first turn, where the route goes takes the move's place
        String move = t != null ? t.action() : rt.destination, road = t != null ? t.place() : "";
        float moveBottom = NAV_MOVE_Y;
        if (!move.isEmpty()) {
            Style.size(navMove, NAV_MOVE);
            navMove.setColor(Style.FG);
            float w = navMove.measureText(move), min = NAV_MOVE_MIN * navMove.getTextSize() / NAV_MOVE;
            if (w > sideW) navMove.setTextSize(Math.max(min, navMove.getTextSize() * sideW / w));
            String[] lines = twoLines(move, navMove, sideW);
            float gap = navMove.getTextSize() * 1.15f;     // follows the user's text size
            c.drawText(lines[0], NAV_TEXT_X, NAV_MOVE_Y, navMove);
            if (!lines[1].isEmpty()) {
                moveBottom += gap;
                c.drawText(lines[1], NAV_TEXT_X, moveBottom, navMove);
            }
            moveBottom += navMove.descent();
        }

        // the road across the card at the body size: centred in the band above the rule, never
        // above the move's last line
        if (!road.isEmpty()) {
            Style.size(navText, 19);
            navText.setColor(Style.FG);
            String[] lines = twoLines(road, navText, textW);
            float gap = navText.getTextSize() * 1.25f;
            float y = lines[1].isEmpty() ? NAV_ROAD_Y : NAV_ROAD_Y - gap / 2;
            y = Math.max(y, moveBottom + 8 - navText.ascent());
            c.drawText(lines[0], cx, y, navText);
            if (!lines[1].isEmpty()) c.drawText(lines[1], cx, y + gap, navText);
        }

        line.setColor(Style.LINE);
        c.drawRect(X0 + 28, NAV_RULE_Y - 0.75f, X1 - 28, NAV_RULE_Y + 0.75f, line);
        long eta = rt.arriveMs;
        String left = t != null && !rt.arrived ? km : "";
        String time = Route.timeLeftText(rt.remainingS);
        if (!time.isEmpty()) left = left.isEmpty() ? time : left + " · " + time;
        float leftY = NAV_LEFT_Y;
        if (eta > 0) {
            navEta.setTime(eta);
            if (timeFormat == null) timeFormat = android.text.format.DateFormat.getTimeFormat(host.getContext());
            // on arrival, just the time it got there under the rule
            String arrive = (rt.arrived ? "" : "Arrive ") + timeFormat.format(navEta);
            Style.size(navArrive, 22);
            navArrive.setColor(Style.FG);
            c.drawText(ellipsize(arrive, navArrive, textW), cx, NAV_ARRIVE_Y, navArrive);
        } else {
            leftY = (NAV_ARRIVE_Y + NAV_LEFT_Y) / 2;     // the one line left takes the middle
        }
        if (!left.isEmpty()) {
            Style.size(navLeft, 18);
            navLeft.setColor(Style.MUTED);
            c.drawText(ellipsize(left, navLeft, textW), cx, leftY, navLeft);
        }
    }

    /** [text] on at most two lines of [maxW], broken between words; the second ellipsized. */
    private static String[] twoLines(String text, Paint p, float maxW) {
        if (p.measureText(text) <= maxW) return new String[] {text, ""};
        int n = p.breakText(text, true, maxW, null);
        int cut = text.lastIndexOf(' ', n);
        if (cut <= 0) cut = n;                       // one long word: break inside it
        return new String[] {text.substring(0, cut).trim(), ellipsize(text.substring(cut).trim(), p, maxW)};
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
