package app.binnacle;

/** Plain-Java checks for which widget shows by itself (run by tests/run.sh). */
public class CardChoiceTest {
    private static int failures;
    private static final int P = 0, R = 1, D = 3, UNKNOWN = -1, NOTHING = 255;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        CardChoice c = new CardChoice();
        check("just woken, nothing known: the car", c.page(0, false, UNKNOWN, -1, NOTHING, false) == CardChoice.CAR);
        check("in Park: the car, music or not", c.page(0, false, P, 0, 3, true) == CardChoice.CAR);
        check("charging: the charge", c.page(0, true, P, 0, NOTHING, true) == CardChoice.CHARGE);
        check("driving with music: the music", c.page(0, false, D, 50, NOTHING, true) == CardChoice.MEDIA);
        check("driving without: the trip", c.page(0, false, D, 50, NOTHING, false) == CardChoice.TRIP);
        check("a car ahead in a jam: the music stays", c.page(0, false, D, 4, 8, true) == CardChoice.MEDIA);
        check("reversing near something: the sensors", c.page(0, false, R, 3, 9, true) == CardChoice.SENSORS);
        check("reversing with nothing near: no", c.page(9000, false, R, 3, NOTHING, true) == CardChoice.MEDIA);
        check("nosing in, close: the sensors", c.page(10_000, false, D, 3, 4, true) == CardChoice.SENSORS);
        check("they stay a moment, no flicker", c.page(11_000, false, D, 3, 5, true) == CardChoice.SENSORS);
        check("then go", c.page(10_000 + CardChoice.HOLD_MS, false, D, 3, 5, true) == CardChoice.MEDIA);
        c.page(20_000, false, D, 3, 2, true);
        check("not at speed", c.page(20_100, false, D, 30, 2, true) == CardChoice.MEDIA);
        c.page(30_000, false, R, 3, 2, true);
        check("parked: straight to the car", c.page(30_100, false, P, 0, 2, true) == CardChoice.CAR);
        c.page(40_000, false, D, 50, NOTHING, false);
        check("the car's data lost on the road: still driving", c.page(40_100, false, UNKNOWN, -1, NOTHING, false) == CardChoice.TRIP
                && c.situation() == CardChoice.DRIVING);
        check("a charge light on the move isn't a charge", c.page(41_000, true, D, 50, NOTHING, false) == CardChoice.TRIP);

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
    }
}
