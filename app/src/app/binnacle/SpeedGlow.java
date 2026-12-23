package app.binnacle;

/**
 * How red the speed panel is over the posted limit (fork guillaume-rbe, 23 Dec): none up to it, a
 * soft red over it, the digits staying white. The red starts light at 1 over and is full from FULL_OVER over;
 * it fades in and out, and a speed hovering round the limit keeps it on instead of blinking. Speed
 * and limit are both in the display unit. Pure logic, so it is tested on the JVM (SpeedGlowTest).
 */
final class SpeedGlow {
    /** How red it is at 1 over, of 1. */
    private static final float FIRST = 0.45f;
    /** Full red from this much over the limit. */
    private static final int FULL_OVER = 5;
    /** From no red to full red. */
    private static final float FADE_MS = 500;
    /** Back at or under the limit this long before the red starts to go. */
    private static final float HOLD_MS = 800;

    private float level, underMs = HOLD_MS;

    private static float goal(int speed, int limit) {
        if (limit <= 0 || speed <= limit) return 0;
        return FIRST + (1 - FIRST) * Math.min(1f, (speed - limit - 1) / (FULL_OVER - 1f));
    }

    /** Moves dt ms on at this speed and limit (0 = no limit known, speed -1 = not known). */
    void step(int speed, int limit, float dt) {
        float goal = goal(speed, limit);
        underMs = goal > 0 ? 0 : Math.min(HOLD_MS, underMs + dt);
        if (goal == 0 && underMs < HOLD_MS) return;
        float move = dt / FADE_MS;
        level = level < goal ? Math.min(goal, level + move) : Math.max(goal, level - move);
    }

    /** How strong the red is, 0..1. */
    float red() { return level; }

    /** Nothing left to animate at this speed and limit. */
    boolean settled(int speed, int limit) { return level == goal(speed, limit); }
}
