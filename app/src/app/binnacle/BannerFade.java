package app.binnacle;

/**
 * AlertBanner's fade (owner, 4 Dec: the directions snapped on and off). The card fades in, out,
 * and from one turn or notification to the next (the old one out, then the new one in), about a
 * sixth of a second each way; a new distance to the same turn changes in place, without a fade.
 * Pure logic, so it is tested on the JVM (BannerFadeTest).
 */
final class BannerFade {
    static final float FADE_MS = 160;
    /** What the card shows now: a PhoneAlert, a Route.Turn or null. */
    Object shown;
    /** How opaque it is, 0..1. */
    float level;

    /** The same place in the fade: the same notification, or the same turn at any distance. */
    static boolean sameSlot(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof PhoneAlert && b instanceof PhoneAlert) {   // ANCS uids start over when the iPhone links up again
            PhoneAlert x = (PhoneAlert) a, y = (PhoneAlert) b;
            return x.uid == y.uid && x.app.equals(y.app) && x.sender.equals(y.sender) && x.message.equals(y.message);
        }
        if (a instanceof Route.Turn && b instanceof Route.Turn) {
            Route.Turn x = (Route.Turn) a, y = (Route.Turn) b;
            return x.type == y.type && x.text.equals(y.text) && x.road.equals(y.road);
        }
        return false;
    }

    /** Moves dt ms toward showing want. */
    void step(Object want, float dt) {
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
    boolean settled(Object want) {
        return sameSlot(shown, want) && (shown == null || level >= 1);
    }
}
