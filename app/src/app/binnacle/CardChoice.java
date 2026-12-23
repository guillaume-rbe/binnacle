package app.binnacle;

/**
 * Which widget the right panel shows by itself (fork guillaume-rbe, 23 Dec): the charge while
 * charging, the car in Park, the sensors while manoeuvring, otherwise the music, or the trip when
 * there is none. Pure logic, tested on the JVM (CardChoiceTest).
 */
final class CardChoice {
    /** The widgets, in the order a swipe goes through them. */
    static final int TRIP = 0, MEDIA = 1, SENSORS = 2, CAR = 3, CHARGE = 4, STRIP = 5, PAGES = 6;
    static final int DRIVING = 0, PARKED = 1, CHARGING = 2;

    /** The sensors stay this long after the last thing near, so they don't come and go. */
    static final long HOLD_MS = 4000;
    private static final float MANOEUVRE_KMH = 10;
    /** Going forward only something this close counts (orange or red arcs): a jam has cars ahead all the time. */
    private static final int CLOSE = 4;

    private int situation = PARKED;
    private long nearUntil = Long.MIN_VALUE;

    /** What the car is doing, as of the last page(). */
    int situation() { return situation; }

    /** closest: the nearest thing a parking sensor sees, SENSOR_NONE for nothing. Speed -1 while unknown. */
    int page(long now, boolean charging, int gear, float kmh, int closest, boolean music) {
        // nothing known at all: just woken (parked), or the data lost on the road (still driving)
        if (gear != CarState.GEAR_UNKNOWN || kmh >= 0) {
            boolean still = kmh < 1;
            situation = charging && still ? CHARGING
                    : gear == CarState.GEAR_P || (gear == CarState.GEAR_UNKNOWN && still) ? PARKED : DRIVING;
        }
        if (situation != DRIVING || kmh >= MANOEUVRE_KMH) nearUntil = Long.MIN_VALUE;
        else if (closest < CarState.SENSOR_NONE && (gear == CarState.GEAR_R || closest <= CLOSE)) nearUntil = now + HOLD_MS;
        if (situation == CHARGING) return CHARGE;
        if (situation == PARKED) return CAR;
        if (now < nearUntil) return SENSORS;
        return music ? MEDIA : TRIP;
    }
}
