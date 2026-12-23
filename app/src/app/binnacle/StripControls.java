package app.binnacle;

import java.util.Arrays;

/**
 * The owner's LED strip on its own page (fork guillaume-rbe, 23 Dec): its settings as Ruban LED (1.2
 * and later) tells them with the colours, and the few orders the page can give it. An order is
 * {what, a, b}, sent by DashApp.sendStrip to Ruban LED only, which checks it, saves it and drives
 * the strip; nothing here ever reaches the car. The page shows an order at once; Ruban LED's next
 * word settles it. Pure logic, tested on the JVM (StripControlsTest).
 */
final class StripControls {
    /** Orders: the steady colour (hue, saturation), its brightness (%), on or off, the animation at a stop. */
    static final int COLOUR = 1, PCT = 2, ON = 3, HOLD = 4;
    /** Ruban LED repeats itself every 2 s. */
    static final long STALE_MS = 8000;

    /** What Ruban LED tells, in its order (StripShare there). */
    private static final int LINKED = 0, LIT = 1, HUE = 2, SAT = 3, BRIGHT = 4, HOLDS = 5, NIGHT = 6, FROM = 7, TO = 8, NIGHT_PCT = 9, N = 10;
    private static final int MIN_PCT = 5;

    /** Hue and saturation of the page's colours; the first is the one made in Ruban LED, the owner's to begin with. */
    private final int[][] colours = {{332, 87}, {14, 95}, {40, 90}, {150, 90}, {205, 90}, {265, 85}};

    private int[] state;
    private long heardAt;

    /** True when something changed. Null (an older Ruban LED) or malformed: ignored. */
    boolean hear(int[] told, long at) {
        if (told == null || told.length != N) return false;
        boolean fresh = !available(at) || !Arrays.equals(told, state);
        state = told.clone();
        heardAt = at;
        if (chosen() < 0) colours[0] = new int[] {state[HUE], state[SAT]};
        return fresh;
    }

    boolean available(long at) { return state != null && at - heardAt < STALE_MS; }
    boolean linked() { return state[LINKED] == 1; }
    boolean on() { return state[LIT] == 1; }
    boolean hold() { return state[HOLDS] == 1; }
    int pct() { return state[BRIGHT]; }
    boolean night() { return state[NIGHT] == 2; }
    int nightPct() { return state[NIGHT_PCT]; }
    boolean nightMode() { return state[NIGHT] != 0; }

    String nightText() {
        return !nightMode() ? "Mode nuit" : night() ? "Nuit jusqu'à " + state[TO] + " h" : "Nuit à " + state[FROM] + " h";
    }

    int colourCount() { return colours.length; }
    /** {hue, saturation}. */
    int[] colourAt(int i) { return colours[i]; }

    /** Which of the page's colours the strip has, -1 for none. */
    int chosen() {
        for (int i = 0; i < colours.length; i++)
            if (colours[i][0] == state[HUE] && colours[i][1] == state[SAT]) return i;
        return -1;
    }

    /** The first colour as one number, to save; setOwn puts it back. */
    int own() { return colours[0][0] << 8 | colours[0][1]; }

    void setOwn(int saved) {
        if (saved >= 0 && saved >> 8 < 360 && (saved & 0xff) <= 100) colours[0] = new int[] {saved >> 8, saved & 0xff};
    }

    // ---- orders: null when there is nothing to change ----

    int[] pick(int i) {
        if (chosen() == i) return null;
        state[HUE] = colours[i][0];
        state[SAT] = colours[i][1];
        return new int[] {COLOUR, colours[i][0], colours[i][1]};
    }

    /** The next ten up (1) or down (-1), never down to off. */
    int[] brighter(int dir) {
        int was = state[BRIGHT], pct = dir > 0 ? Math.min(100, (was / 10 + 1) * 10) : Math.max(MIN_PCT, (was - 1) / 10 * 10);
        if (pct == was || dir < 0 && pct > was) return null;
        state[BRIGHT] = pct;
        return new int[] {PCT, pct, 0};
    }

    int[] toggle() { return new int[] {ON, state[LIT] ^= 1, 0}; }
    int[] toggleHold() { return new int[] {HOLD, state[HOLDS] ^= 1, 0}; }
}
