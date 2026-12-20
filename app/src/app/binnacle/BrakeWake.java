package app.binnacle;

/**
 * The car woken by the brake pedal, for CarPlay auto-connect. The pedal isn't in the feed, but
 * pressing it wakes the car properly: speed data (code 10) starts coming, showing 0 km/h, and the
 * dash turns the parked car to face forward. A wake the car does by itself while parked (about every
 * 30 min) sends no speed data, apart from the odd single message, so this waits for a short run of
 * them: RUN code 10 messages, each within GAP_MS of the one before. DashApp feeds it only real
 * readings (not 255, which comes while charging and for a moment at a wake) while the screen is on.
 */
final class BrakeWake {
    static final int RUN = 3;
    static final long GAP_MS = 5_000;

    private int count;
    private long last;

    /** One code 10 message at nowMs (elapsed time); true once the run is long enough. */
    boolean feed(long nowMs) {
        count = count > 0 && nowMs - last <= GAP_MS ? count + 1 : 1;
        last = nowMs;
        return count >= RUN;
    }

    /** The car slept: the next wake starts counting afresh. */
    void reset() { count = 0; }
}
