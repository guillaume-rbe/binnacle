package app.binnacle;

/** Plain-Java checks for Route's arrival estimate (run by tests/run.sh). */
public class RouteTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        // 80 %, 4.3 km at 4.1 km per % (410 km at 100 %): 80 - 1.05 = 79
        check("short trip", Route.arrivalPercent(80, 4.259, 4.1) == 79);
        check("45 km is still estimated", Route.arrivalPercent(60, 45, 4.1) == 49);
        check("over 45 km: no estimate", Route.arrivalPercent(60, 45.1, 4.1) == -1);
        check("never below 0", Route.arrivalPercent(3, 40, 4.1) == 0);
        check("no % yet", Route.arrivalPercent(-1, 4, 4.1) == -1);
        check("no rate", Route.arrivalPercent(50, 4, 0) == -1 && Route.arrivalPercent(50, 4, Double.NaN) == -1);
        check("arrived: the % now", Route.arrivalPercent(50, 0, 4.1) == 50);
        check("4.259 km reads 4.3", "4.3".equals(Route.distanceText(4.259)));
        check("9.96 km reads 10", "10".equals(Route.distanceText(9.96)));
        check("212.4 km reads 212", "212".equals(Route.distanceText(212.4)));
        check("a negative distance is 0 m", new Route(-5).distanceM == 0);

        // the Navigation page's time left and arrival
        check("under a minute reads 1 min", "1 min".equals(Route.timeLeftText(20)));
        check("18 min", "18 min".equals(Route.timeLeftText(18 * 60 + 10)));
        check("59.6 min rounds to 1 h", "1 h".equals(Route.timeLeftText(3576)));
        check("1 h 5 min", "1 h 5 min".equals(Route.timeLeftText(65 * 60)));
        check("unknown time: nothing", "".equals(Route.timeLeftText(-1)));
        Route full = new Route(12000, null, 1080, 1796400000L, "  Queen Street  ");
        check("time, arrival and destination kept", full.remainingS == 1080 && full.etaS == 1796400000L
                && "Queen Street".equals(full.destination));
        Route bare = new Route(12000, null, -1, 0, null);
        check("unknown time and arrival are -1, no destination is empty", bare.remainingS == -1 && bare.etaS == -1
                && "".equals(bare.destination) && bare.arriveMs == -1);
        check("arrival from the iPhone's time", full.arriveMs == 1796400000L * 1000);
        long before = System.currentTimeMillis();
        Route noEta = new Route(12000, null, 600, -1, null);
        check("no arrival time: time left from when it came", noEta.arriveMs >= before + 600_000
                && noEta.arriveMs <= System.currentTimeMillis() + 600_000);

        // the next turn, shaped like what Apple Maps sends (made-up roads: never a real address here)
        check("distance as the iPhone shows it", "300 m".equals(new Route.Turn("300", "m", 1, "Main St", "Main St").distanceLine()));
        check("road only: the move and the road", "Turn left · Main St".equals(new Route.Turn("300", "m", 1, "Main St", "Main St").instruction()));
        check("Apple's own sentence stays", "Turn right".equals(new Route.Turn("50", "m", 2, "Turn right", "Hill St").instruction()));
        check("merge stays as sent", "Merge onto 16".equals(new Route.Turn("1.2", "km", 3, "Merge onto 16", "Highway 20").instruction()));
        check("off ramp", "Take the exit · Park Rd to 19".equals(new Route.Turn("2", "km", 8, "Park Rd to 19", "Park Rd").instruction()));
        check("roundabout exit", "Roundabout, 2nd exit · Station Rd".equals(new Route.Turn("100", "m", 29, "Station Rd", "Station Rd").instruction()));
        check("arrival sentence", "On your right: 1 King St".equals(new Route.Turn("0", "m", 25, "On your right: 1 King St", "King St").instruction()));
        check("no description: the road after", "Keep left · High St".equals(new Route.Turn("400", "m", 13, null, "High St").instruction()));
        check("unknown type: the description", "Somewhere".equals(new Route.Turn("400", "m", 99, "Somewhere", null).instruction()));
        check("a road that starts like a verb", "Roundabout, 2nd exit · Enterprise Dr".equals(new Route.Turn("100", "m", 29, "Enterprise Dr", null).instruction()));
        check("bear left", "Bear left · High St".equals(new Route.Turn("100", "m", 49, "High St", null).instruction())
                && new Route.Turn("", "", 49, "", "").arrow() == Route.ARROW_SLIGHT_LEFT
                && new Route.Turn("", "", 50, "", "").arrow() == Route.ARROW_SLIGHT_RIGHT
                && new Route.Turn("", "", 47, "", "").arrow() == Route.ARROW_SHARP_LEFT
                && new Route.Turn("", "", 48, "", "").arrow() == Route.ARROW_SHARP_RIGHT);
        check("keep, exit and highway change to a side: a fork, not a square turn",
                new Route.Turn("", "", 13, "", "").arrow() == Route.ARROW_KEEP_LEFT
                && new Route.Turn("", "", 14, "", "").arrow() == Route.ARROW_KEEP_RIGHT
                && new Route.Turn("", "", 22, "", "").arrow() == Route.ARROW_KEEP_LEFT
                && new Route.Turn("", "", 23, "", "").arrow() == Route.ARROW_KEEP_RIGHT
                && new Route.Turn("", "", 52, "", "").arrow() == Route.ARROW_KEEP_LEFT
                && new Route.Turn("", "", 53, "", "").arrow() == Route.ARROW_KEEP_RIGHT);
        check("no side given: straight on", new Route.Turn("", "", 8, "", "").arrow() == Route.ARROW_STRAIGHT
                && new Route.Turn("", "", 9, "", "").arrow() == Route.ARROW_STRAIGHT
                && new Route.Turn("", "", 51, "", "").arrow() == Route.ARROW_STRAIGHT);
        check("square turns and U-turns stay", new Route.Turn("", "", 20, "", "").arrow() == Route.ARROW_LEFT
                && new Route.Turn("", "", 21, "", "").arrow() == Route.ARROW_RIGHT
                && new Route.Turn("", "", 26, "", "").arrow() == Route.ARROW_UTURN
                && new Route.Turn("", "", 6, "", "").arrow() == Route.ARROW_ROUNDABOUT
                && new Route.Turn("", "", 46, "", "").arrow() == Route.ARROW_ROUNDABOUT);
        check("card: move on its own", "Turn left".equals(new Route.Turn("300", "m", 1, "Main St", "Main St").action()));
        check("card: road below", "Main St".equals(new Route.Turn("300", "m", 1, "Main St", "Main St").place()));
        check("card: Apple's sentence, road below", "Turn right".equals(new Route.Turn("50", "m", 2, "Turn right", "Hill St").action())
                && "Hill St".equals(new Route.Turn("50", "m", 2, "Turn right", "Hill St").place()));
        check("card: sentence naming the road, no repeat", "".equals(new Route.Turn("0", "m", 25, "On your right: 1 King St", "King St").place()));
        check("card: no move, the description alone", "Somewhere".equals(new Route.Turn("400", "m", 99, "Somewhere", null).action())
                && "".equals(new Route.Turn("400", "m", 99, "Somewhere", null).place()));
        check("nothing at all: empty", "".equals(new Route.Turn("400", "m", -1, null, null).instruction()));
        check("arrows", new Route.Turn("", "", 1, "", "").arrow() == Route.ARROW_LEFT
                && new Route.Turn("", "", 2, "", "").arrow() == Route.ARROW_RIGHT
                && new Route.Turn("", "", 30, "", "").arrow() == Route.ARROW_ROUNDABOUT
                && new Route.Turn("", "", 12, "", "").arrow() == Route.ARROW_ARRIVE
                && new Route.Turn("", "", 3, "", "").arrow() == Route.ARROW_STRAIGHT);

        // arrival (owner, 12 Dec): "Arrived" holds instead of the card just going
        Route going = new Route(150, new Route.Turn("150", "m", 25, "Arrive at Queen Street", "Queen Street"), 30, -1, "Queen Street");
        Route here = Route.next(going, null, true, 1796400000000L);
        check("arrival: the route on show becomes Arrived", here != null && here.arrived && here.distanceM == 0
                && "Queen Street".equals(here.destination) && here.arriveMs == 1796400000000L && here.remainingS == -1);
        check("arrival: pin, words and where", here.turn.arrived && here.turn.arrow() == Route.ARROW_ARRIVE
                && "Queen Street".equals(here.turn.action()) && "".equals(here.turn.place())
                && "Arrived · Queen Street".equals(here.turn.instruction()));
        check("no route after arriving: Arrived stays", Route.next(here, null, false, 0) == here);
        check("a second arrived: the same one stays", Route.next(here, null, true, 0) == here);
        Route fresh = new Route(5000);
        check("a new route takes over at once", Route.next(here, fresh, false, 0) == fresh);
        check("ended without arriving: gone at once", Route.next(going, null, false, 0) == null);
        check("arrived with nothing on show: nothing", Route.next(null, null, true, 0) == null);
        check("a route replaces a route", Route.next(going, fresh, false, 0) == fresh);
        Route.Turn nowhere = Route.Turn.arrival(null);
        check("arrival with no destination: no words beside", "".equals(nowhere.action()) && "Arrived".equals(nowhere.instruction()));
        check("a plain turn isn't an arrival", !new Route.Turn("0", "m", 12, "Arrived", "").arrived && !going.arrived);

        Route back = Route.arrival(null, 1796400000000L);
        check("arrival rebuilt after a theme change", back.arrived && "".equals(back.destination)
                && back.arriveMs == 1796400000000L && back.turn.arrived);

        if (failures > 0) {
            System.out.println(failures + " failed");
            System.exit(1);
        }
        System.out.println("all route checks passed");
    }
}
