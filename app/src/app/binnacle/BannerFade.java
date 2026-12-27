package app.binnacle;

/**
 * AlertBanner's fade (owner, 4 Dec: the directions snapped on and off). The card fades in, out,
 * and from one turn to the next (the old one out, then the new one in), about a
 * sixth of a second each way; a new distance to the same turn changes in place, without a fade.
 * Pure logic, so it is tested on the JVM (BannerFadeTest).
 */
final class BannerFade {
    static final float FADE_MS = 160;
    /** What the card shows now, or null. */
    Route.Turn shown;
    /** How opaque it is, 0..1. */
    float level;

    /** The same place in the fade: the same turn at any distance. */
    static boolean sameSlot(Route.Turn a, Route.Turn b) {
        if (a == null || b == null) return a == b;
        return a.type == b.type && a.text.equals(b.text) && a.road.equals(b.road);
    }

    /** Moves dt ms toward showing want. */
    void step(Route.Turn want, float dt) {
        if (sameSlot(shown, want)) {
            shown = want;
            level = want == null ? 0 : Math.min(1, level + dt / FADE_MS);
        } else if (shown != null && level > 0) {
            level = Math.max(0, level - dt / FADE_MS);
            if (level == 0) shown = want;
        } else {
            shown = want;
            level = 0;
        }
    }

    /** Nothing left to animate for want. */
    boolean settled(Route.Turn want) {
        return sameSlot(shown, want) && (shown == null || level >= 1);
    }
}
