package app.binnacle;

/** carspeed 255 is the CAN box's "no speed", never 255 km/h (issue #187; tests/run.sh). */
public class CarSpeedTest {
    static int fails;

    static void check(String name, int got, int want) {
        System.out.println((got == want ? "ok   " : "FAIL ") + name + (got == want ? "" : " (got " + got + ")"));
        if (got != want) fails++;
    }

    public static void main(String[] a) {
        check("real speed passes", CarState.speedFrom(87, 80, CarState.GEAR_D), 87);
        check("254 is still a speed", CarState.speedFrom(254, 250, CarState.GEAR_D), 254);
        check("charging in Park shows 0", CarState.speedFrom(255, 0, CarState.GEAR_P), 0);
        check("dash started mid-charge: 0, not --", CarState.speedFrom(255, -1, CarState.GEAR_P), 0);
        check("Park after a crawl: 0", CarState.speedFrom(255, 2, CarState.GEAR_P), 0);
        check("wake-up blip before any speed stays unknown", CarState.speedFrom(255, -1, CarState.GEAR_UNKNOWN), -1);
        check("moving: last real speed until the next reading", CarState.speedFrom(255, 62, CarState.GEAR_D), 62);
        check("next real reading after 255", CarState.speedFrom(1, 0, CarState.GEAR_D), 1);
        CarState car = new CarState();
        String[] want = {null, "", "porte conducteur", "2 portes, coffre", "coffre avant", "porte"};
        int[] bits = {-1, 0, 0x80, 0x80 | 0x10 | 0x08, 0x04, 0x01};
        for (int i = 0; i < bits.length; i++) {
            car.doors = bits[i];
            check("open: " + want[i], java.util.Objects.equals(car.openText(), want[i]) ? 1 : 0, 1);
        }
        if (fails > 0) { System.out.println(fails + " failed"); System.exit(1); }
    }
}
