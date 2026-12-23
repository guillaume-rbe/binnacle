package app.binnacle;

import java.util.ArrayDeque;

/**
 * A charge, worked out from the battery % alone (fork guillaume-rbe, 23 Dec: the Charge widget): the
 * car sends neither its power nor its time left, so the pace is timed from one change of the % to
 * the next, over the last few, and is always shown as an estimate. Clock time throughout, since the
 * screen sleeps during a charge; saved as one line of text for the same reason.
 * Pure logic, tested on the JVM (ChargeLogTest).
 */
final class ChargeLog {
    /** Unplugged this long: the next charge is another one. */
    static final long OFF_MS = 2 * 60_000;
    private static final long MAX_MS = 48 * 3_600_000L;
    private static final int STEPS = 6, MIN_FROM_START = 3;
    private static final double HOUR = 3_600_000.0;

    private long startWall, offWall, startOdo = -1;
    private int startSoc = -1, lastSoc = -1;
    /** {clock ms, %} at each change of the %, newest last. */
    private final ArrayDeque<long[]> steps = new ArrayDeque<>();

    /** A reading; true when there is something new to save. */
    boolean feed(long wall, boolean charging, int soc, long odometer) {
        if (startWall != 0 && offWall != 0 && (wall < offWall || wall - offWall >= OFF_MS)) clear();
        if (!charging) {
            if (startWall != 0 && offWall == 0) offWall = wall;
            return false;
        }
        offWall = 0;
        if (soc < 0) return false;
        boolean same = startWall != 0 && wall >= startWall && wall - startWall < MAX_MS && soc >= lastSoc - 1
                && (odometer < 0 || startOdo < 0 || odometer == startOdo);
        if (!same) {
            clear();
            startWall = wall;
            startOdo = odometer;
            startSoc = lastSoc = soc;
            return true;
        }
        if (soc <= lastSoc) return false;
        lastSoc = soc;
        steps.addLast(new long[] {wall, soc});
        if (steps.size() > STEPS) steps.removeFirst();
        return true;
    }

    private void clear() {
        startWall = offWall = 0;
        startOdo = startSoc = lastSoc = -1;
        steps.clear();
    }

    boolean active() { return startWall != 0; }
    int gained() { return lastSoc - startSoc; }
    long sinceMs(long wall) { return Math.max(0, wall - startWall); }

    /**
     * % an hour, NaN until two changes were seen. No faster than what the time since the last change
     * still allows, so it falls when the charge slows or stops.
     */
    float perHour(long wall) {
        if (steps.isEmpty()) return Float.NaN;
        long[] a = steps.peekFirst(), b = steps.peekLast();
        long from = a[0];
        int first = (int) a[1];
        if (steps.size() == 1) {
            if (lastSoc - startSoc < MIN_FROM_START) return Float.NaN;
            from = startWall;                      // a long sleep between: near enough
            first = startSoc;
        }
        if (b[0] <= from) return Float.NaN;
        double rate = (b[1] - first) * HOUR / (b[0] - from);
        if (wall > b[0]) rate = Math.min(rate, (b[1] - first + 1) * HOUR / (wall - from));
        return (float) rate;
    }

    /** 80 %, as the car itself advises, then 100. */
    int target() { return lastSoc < 80 ? 80 : 100; }

    /** When the target is reached at this pace (clock ms), -1 while unknown or once full. */
    long etaWall(long wall) {
        float rate = perHour(wall);
        if (Float.isNaN(rate) || rate <= 0 || lastSoc >= 100) return -1;
        return Math.max(wall, steps.peekLast()[0] + Math.round((target() - lastSoc) * HOUR / rate));
    }

    String save() {
        StringBuilder b = new StringBuilder("1|");
        b.append(startWall).append('|').append(startSoc).append('|').append(startOdo).append('|').append(lastSoc).append('|');
        for (long[] s : steps) b.append(s[0]).append(':').append(s[1]).append(',');
        return b.toString();
    }

    /** Reads what save() wrote, into a new log; anything else leaves it empty. */
    void load(String text) {
        if (text == null) return;
        String[] f = text.split("\\|", -1);
        if (f.length != 6 || !"1".equals(f[0])) return;
        try {
            long start = Long.parseLong(f[1]), odo = Long.parseLong(f[3]);
            int from = Integer.parseInt(f[2]), last = Integer.parseInt(f[4]);
            ArrayDeque<long[]> read = new ArrayDeque<>();
            for (String s : f[5].split(",")) {
                if (s.isEmpty()) continue;
                String[] p = s.split(":");
                read.addLast(new long[] {Long.parseLong(p[0]), Long.parseLong(p[1])});
            }
            startWall = start;
            startSoc = from;
            startOdo = odo;
            lastSoc = last;
            steps.clear();
            steps.addAll(read);
        } catch (RuntimeException e) {
            // unreadable: as if there had been none
        }
    }
}
