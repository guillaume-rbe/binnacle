package app.binnacle;

/**
 * The route the iPhone is guiding to, as xcertplay reports it (CarPlayLink, issue #180): the
 * distance left, and the next turn (xcertplay API 5). Read only: the battery column shows the
 * distance, with an estimate of the battery % at arrival on short trips, and the centre's
 * next-turn card shows the turn while CarPlay isn't on screen, and the swipe card's Navigation
 * page shows the turn, the time of arrival and what is left (SwipeCard). When Apple Maps says the
 * route ended at its destination, both say "Arrived" for ARRIVED_HOLD_MS before going (owner,
 * 12 Dec: it just disappeared).
 */
final class Route {
    /** Metres left to the destination. */
    final long distanceM;
    /** The next turn, or null when the iPhone hasn't sent one. */
    final Turn turn;
    /** Seconds left, and the arrival time in seconds since 1970; -1 when the iPhone hasn't said. */
    final long remainingS, etaS;
    /** Where the route goes ("Home", a place or an address), or "". */
    final String destination;
    /**
     * When the trip ends (ms since 1970): the iPhone's arrival time, else the time left counted
     * from when this message came, so it holds still between messages; -1 when neither is known.
     */
    final long arriveMs;
    /**
     * Apple Maps said the route ended at its destination: the cards say "Arrived" (with where, and
     * arriveMs the time it did) for ARRIVED_HOLD_MS. Its turn is Turn.arrival.
     */
    final boolean arrived;

    /** How long "Arrived" stays up (owner, 12 Dec: "10 seconds or so"). */
    static final long ARRIVED_HOLD_MS = 10_000;

    Route(long distanceM) {
        this(distanceM, null);
    }

    Route(long distanceM, Turn turn) {
        this(distanceM, turn, -1, -1, null);
    }

    Route(long distanceM, Turn turn, long remainingS, long etaS, String destination) {
        this.distanceM = Math.max(0, distanceM);
        this.turn = turn;
        this.remainingS = remainingS >= 0 ? remainingS : -1;
        this.etaS = etaS > 0 ? etaS : -1;
        this.destination = destination == null ? "" : destination.trim();
        this.arriveMs = this.etaS > 0 ? this.etaS * 1000
                : this.remainingS >= 0 ? System.currentTimeMillis() + this.remainingS * 1000 : -1;
        this.arrived = false;
    }

    /** The "Arrived" route: to [destination], reached at [atMs]. */
    private Route(String destination, long atMs) {
        distanceM = 0;
        this.destination = destination == null ? "" : destination;
        turn = Turn.arrival(destination);
        remainingS = -1;
        etaS = -1;
        arriveMs = atMs;
        arrived = true;
    }

    /** "Arrived" at [destination] at [atMs] (ms since 1970), as Route.next makes it. */
    static Route arrival(String destination, long atMs) {
        return new Route(destination, atMs);
    }

    /**
     * What to show after CarPlay's route message: [incoming] (null: no route), [arrived] when that
     * null ended the route at its destination; [shown] is on the dash now. A route always shows;
     * an arrival turns the route on show into "Arrived", which a plain "no route" then leaves up
     * until its time is over (DashActivity clears it); with no route on show there is nothing to
     * have arrived at.
     */
    static Route next(Route shown, Route incoming, boolean arrived, long nowMs) {
        if (incoming != null) return incoming;
        if (shown == null) return null;
        if (shown.arrived) return shown;
        return arrived ? new Route(shown.destination, nowMs) : null;
    }

    /** Time left for the navigation card: "1 min" (never "0"), "18 min", "1 h 5 min", "2 h"; "" when unknown. */
    static String timeLeftText(long seconds) {
        if (seconds < 0) return "";
        long min = Math.max(1, Math.round(seconds / 60.0));
        if (min < 60) return min + " min";
        long h = min / 60, m = min % 60;
        return m == 0 ? h + " h" : h + " h " + m + " min";
    }

    /** Settings → Display → Next turn: the card while CarPlay is hidden (on by default). */
    static final String NEXT_TURN_KEY = "next_turn";

    /**
     * The arrow the next-turn card draws: a square turn, a slight one (about 45°), a sharp one
     * (about 135°), or a fork that keeps to one side (owner, 9 Dec: "keep right" and "bear left"
     * all showed as square turns).
     */
    static final int ARROW_STRAIGHT = 0, ARROW_LEFT = 1, ARROW_RIGHT = 2, ARROW_UTURN = 3,
            ARROW_ROUNDABOUT = 4, ARROW_ARRIVE = 5, ARROW_SLIGHT_LEFT = 6, ARROW_SLIGHT_RIGHT = 7,
            ARROW_SHARP_LEFT = 8, ARROW_SHARP_RIGHT = 9, ARROW_KEEP_LEFT = 10, ARROW_KEEP_RIGHT = 11;

    /**
     * The next turn as Apple Maps sends it over CarPlay: its distance as the iPhone shows it
     * ("300" "m"), the maneuver type (iAP2 ManeuverType, the same 0..53 as CarPlay's
     * CPManeuverType: 1 left, 2 right, 3 straight on, 8 off ramp, 11 start, 12 and 25 arrive,
     * 13 keep left, 28 and up roundabout exits, as seen from Apple Maps, Nov 2026; 47 to 53 sharp,
     * slight and highway changes from the published list, not seen yet), its description ("Turn
     * left", or often just the road) and the road after it.
     */
    static final class Turn {
        final String distance, units, text, road;
        final int type;
        /** The "Arrived" card (Turn.arrival): no distance, the destination as its road. */
        final boolean arrived;

        Turn(String distance, String units, int type, String text, String road) {
            this(distance, units, type, text, road, false);
        }

        private Turn(String distance, String units, int type, String text, String road, boolean arrived) {
            this.distance = distance == null ? "" : distance;
            this.units = units == null ? "" : units;
            this.type = type;
            this.text = text == null ? "" : text;
            this.road = road == null ? "" : road;
            this.arrived = arrived;
        }

        /** The words the cards show large in the distance's place on arrival. */
        static final String ARRIVED = "Arrived";

        /** The turn the cards show on arrival: the arrive pin, "Arrived", and where (may be ""). */
        static Turn arrival(String destination) {
            return new Turn("", "", 12, ARRIVED, destination, true);
        }

        /** "300 m". */
        String distanceLine() {
            return units.isEmpty() ? distance : distance + " " + units;
        }

        /**
         * What to do: Apple Maps' own sentence when it sent one ("Turn left", "Merge onto 16",
         * "Arrive at …"), else the move and the road ("Turn left · Main St").
         */
        String instruction() {
            if (arrived) return road.isEmpty() ? text : text + " · " + road;
            if (isSentence(text)) return text;
            String move = move(type);
            String where = !text.isEmpty() ? text : road;
            if (move == null) return where;
            return where.isEmpty() ? move : move + " · " + where;
        }

        /** The move on its own: Apple Maps' sentence, or the move for its type, else the road (owner, 4 Dec: one line). */
        String action() {
            if (arrived) return road;          // "Arrived" itself goes large, in the distance's place
            if (isSentence(text)) return text;
            String move = move(type);
            if (move != null) return move;
            return !text.isEmpty() ? text : road;
        }

        /** The road, for the line below the move; empty when the move already names it. */
        String place() {
            if (arrived) return "";
            if (isSentence(text)) return !road.isEmpty() && !text.contains(road) ? road : "";
            if (move(type) == null) return "";
            return !text.isEmpty() ? text : road;
        }

        /**
         * The arrow for the maneuver type. Types with no side (8 off ramp, 9 on ramp, 51 change
         * highway) stay straight: which side they leave by depends on the country's driving side,
         * which the turn doesn't carry.
         */
        int arrow() {
            switch (type) {
                case 1: case 20: return ARROW_LEFT;                 // left turn, left turn at the end of the road
                case 2: case 21: return ARROW_RIGHT;
                case 49: return ARROW_SLIGHT_LEFT;
                case 50: return ARROW_SLIGHT_RIGHT;
                case 47: return ARROW_SHARP_LEFT;
                case 48: return ARROW_SHARP_RIGHT;
                case 13: case 22: case 52: return ARROW_KEEP_LEFT;   // keep left, off ramp left, change highway left
                case 14: case 23: case 53: return ARROW_KEEP_RIGHT;
                case 4: case 18: case 19: case 26: return ARROW_UTURN;
                case 6: case 7: return ARROW_ROUNDABOUT;
                case 10: case 12: case 24: case 25: case 27: return ARROW_ARRIVE;
                default: return type >= 28 && type <= 46 ? ARROW_ROUNDABOUT : ARROW_STRAIGHT;
            }
        }

        /** First words of Apple Maps' own sentences ("Turn left", "Arrive at …", "On your right: …"). */
        private static final String[] SENTENCE_STARTS = {
            "Turn", "Keep", "Merge", "Proceed", "Start", "Arrive", "On your", "Take", "Exit",
            "Continue", "Make", "Head", "Go", "Enter", "At the", "Bear", "Change",
        };

        /** A whole first word only: "Enterprise Dr" is a road, not "Enter …". */
        private static boolean isSentence(String s) {
            for (String start : SENTENCE_STARTS) {
                if (s.startsWith(start) && (s.length() == start.length() || !Character.isLetterOrDigit(s.charAt(start.length())))) return true;
            }
            return false;
        }

        /** The move for a maneuver type, or null where the description says it best. */
        static String move(int type) {
            switch (type) {
                case 1: case 20: return "Turn left";
                case 2: case 21: return "Turn right";
                case 4: case 18: case 19: case 26: return "Make a U-turn";
                case 6: return "Enter the roundabout";
                case 7: return "Exit the roundabout";
                case 8: case 22: case 23: return "Take the exit";
                case 9: return "Take the ramp";
                case 10: case 12: case 24: case 25: case 27: return "Arrive";
                case 13: return "Keep left";
                case 14: return "Keep right";
                case 15: case 16: case 17: return "Take the ferry";
                case 47: return "Sharp left";
                case 48: return "Sharp right";
                case 49: return "Bear left";
                case 50: return "Bear right";
                case 51: return "Change highway";
                case 52: return "Change highway left";
                case 53: return "Change highway right";
                default:
                    if (type < 28 || type > 46) return null;
                    int exit = type - 27;
                    return "Roundabout, " + exit + (exit == 1 ? "st" : exit == 2 ? "nd" : exit == 3 ? "rd" : "th") + " exit";
            }
        }
    }

    /**
     * Longest trip, in km, that gets an arrival estimate. Beyond it the % drifts too far from the
     * car's own figure (climbs, motorway speed, heating), so only the distance is shown.
     */
    static final double MAX_ESTIMATE_KM = 45;

    /**
     * The battery % at arrival: now [soc] %, [km] to go, [kmPerPercent] km on each %. -1 when
     * there is no sensible estimate (no %, no rate, or a trip over MAX_ESTIMATE_KM). Never below 0.
     */
    static int arrivalPercent(int soc, double km, double kmPerPercent) {
        if (soc < 0 || km < 0 || km > MAX_ESTIMATE_KM || !(kmPerPercent > 0)) return -1;
        return (int) Math.max(0, Math.round(soc - km / kmPerPercent));
    }

    /** A distance for the line: one decimal under 10, whole numbers above. */
    static String distanceText(double value) {
        if (value < 9.95) return String.format(java.util.Locale.UK, "%.1f", value);
        return String.valueOf(Math.round(value));
    }
}
