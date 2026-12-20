package app.binnacle;

/**
 * Says when the car's Bluetooth has gone to another device while CarPlay is up (car, 9 Dec 2026:
 * after a sleep the Tesla took the owner's iPhone directly, its second device, before the dash's
 * Bluetooth was back; CarPlay then played through the iPhone's own link and a call's sound came
 * out of the dash's speaker instead of the car). Nothing here changes anything: it only decides
 * when the dash shows a note, from what Android already reports (the car's A2DP output present).
 *
 * The note shows once per stretch: CarPlay connected, the screen on with the dash in front, and no car audio for
 * {@link #AFTER_MS}. Any of those ending starts a new stretch. It never shows on a dash that has
 * not yet had the car on its own Bluetooth (one with only the stock Bluetooth, say), since there
 * the car is never on the dash's.
 */
final class CarElsewhere {
    /** How long the car must be missing before the note shows: Android reconnects within this at a wake. */
    static final long AFTER_MS = 30_000;
    /** How often the dash looks while CarPlay is up. */
    static final long STEP_MS = 5_000;

    private long missingSince = -1;
    private boolean shown;

    /** Forgets the stretch: CarPlay ended, so the next session waits afresh. */
    void reset() {
        missingSince = -1;
        shown = false;
    }

    /**
     * One look. carPlay: CarPlay connected; awake: the screen is on; carAudio: the car's
     * Bluetooth audio is connected to the dash; seenBefore: it ever has been. True = show the note now.
     */
    boolean step(long now, boolean carPlay, boolean awake, boolean carAudio, boolean seenBefore) {
        if (!carPlay || !awake || carAudio) {
            reset();
            return false;
        }
        if (missingSince < 0) missingSince = now;
        if (shown || !seenBefore || now - missingSince < AFTER_MS) return false;
        shown = true;
        return true;
    }
}
