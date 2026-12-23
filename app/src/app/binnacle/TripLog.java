package app.binnacle;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * The trip and the car's real range (fork guillaume-rbe, 23 Dec: the Trip widget, in place of the
 * consumption, which his car can't give: its power reading is unusable). Everything comes from the
 * speed, the gear and the battery %.
 *
 * A trip starts when the car moves off and goes on through short stops: END_PARK_MS in Park, or a
 * charge, ends it, and the next move starts another. Its time leaves Park out.
 *
 * The real range is the % times the km driven for each of the last WINDOW %, timed from one change
 * of the % to the next (between two changes the % is only known to a whole point), over MIN_PCT at
 * least; it is kept from one trip to the next. Only driving counts, never what the car uses parked.
 *
 * Pure logic, tested on the JVM (TripLogTest); saved as one line of text, as the dash restarts at
 * each car sleep and update.
 */
final class TripLog {
    static final long END_PARK_MS = 30 * 60_000;
    /** Longer than this between two readings while moving is data lost, not guessed (the feed's own watchdog). */
    private static final long MAX_GAP_MS = 8_000;
    /** Stopped out of Park the car has nothing new to say: the time still counts, up to this. */
    private static final long MAX_STOP_MS = END_PARK_MS;
    private static final int WINDOW = 10, MIN_PCT = 3, MAX_STEP = 5;
    private static final double MIN_KM_PER_PCT = 1, MAX_KM_PER_PCT = 10;

    private long startWall, parkedWall;
    private boolean running, charged;
    private double km, driven;                    // this trip's, and all this log has seen (the steps' ruler)
    private long driveMs;
    private int startSoc = -1, soc = -1, lastSoc = -1;

    private long lastAt = -1;
    private float lastKmh;

    /** Where the % last changed on this drive, on [driven]; NaN before its first change. */
    private double stepAt = Double.NaN;
    /** {km, % used} for each change of the %, newest last. */
    private final ArrayDeque<double[]> steps = new ArrayDeque<>();
    /** Km per % as last known: it stays while the battery comes back up on a long way down. */
    private float rate = Float.NaN;

    /** A reading: [at] elapsed ms, [wall] clock ms, speed -1 and % -1 while unknown. */
    void feed(long at, long wall, float kmh, int gear, int percent, boolean charging) {
        if (running && lastAt >= 0) {
            long dt = at - lastAt;
            if (dt > 0 && dt <= MAX_GAP_MS) {
                double d = Math.max(0, lastKmh) * dt / 3_600_000.0;
                km += d;
                driven += d;
                driveMs += dt;
            } else if (dt > 0 && lastKmh < 1) {
                driveMs += Math.min(dt, MAX_STOP_MS);
            } else if (dt != 0) {
                stepAt = Double.NaN;               // km missing: this step's length isn't known
            }
        }
        lastAt = at;
        lastKmh = kmh;

        if (gear == CarState.GEAR_P || (charging && kmh < 1)) {
            if (running) parkedWall = wall;
            running = false;
            stepAt = Double.NaN;
            if (charging) charged = true;
        } else if (!running && kmh >= 1) {
            if (startWall == 0 || charged || wall < parkedWall || wall - parkedWall >= END_PARK_MS) {
                startWall = wall;
                km = 0;
                driveMs = 0;
                charged = false;
                startSoc = soc = percent >= 0 ? percent : lastSoc;
            }
            running = true;
            stepAt = Double.NaN;
        }

        if (percent < 0) return;
        if (startWall != 0 && startSoc < 0) startSoc = percent;
        if (running && lastSoc >= 0 && percent != lastSoc) {
            int used = lastSoc - percent;
            if (!Double.isNaN(stepAt) && Math.abs(used) <= MAX_STEP) step(driven - stepAt, used);
            stepAt = driven;
        }
        lastSoc = percent;
        if (!charged) soc = percent;               // what a charge puts back isn't the trip's
    }

    private void step(double d, int pct) {
        steps.addLast(new double[] {d, pct});
        while (steps.size() > 1 && percentOf(steps) - steps.peekFirst()[1] >= WINDOW) steps.removeFirst();
        double all = 0, used = percentOf(steps);
        for (double[] s : steps) all += s[0];
        double k = all / used;
        if (used >= MIN_PCT && k >= MIN_KM_PER_PCT && k <= MAX_KM_PER_PCT) rate = (float) k;
    }

    private static double percentOf(Iterable<double[]> all) {
        double pct = 0;
        for (double[] s : all) pct += s[1];
        return pct;
    }

    /** There has been a trip. */
    boolean any() { return startWall != 0; }
    /** When it started (clock ms). */
    long startWall() { return startWall; }
    double km() { return km; }

    /** Time on the way, Park left out, up to [at]. */
    long driveMs(long at) {
        boolean stopped = running && lastAt >= 0 && lastKmh < 1 && at > lastAt;
        return driveMs + (stopped ? Math.min(at - lastAt, MAX_STOP_MS) : 0);
    }

    /** NaN in the first minute, when it means nothing yet. */
    float averageKmh(long at) {
        long ms = driveMs(at);
        return ms < 60_000 ? Float.NaN : (float) (km * 3_600_000.0 / ms);
    }

    /** The battery % this trip has used, -1 while unknown. */
    int used() { return startSoc < 0 || soc < 0 ? -1 : Math.max(0, startSoc - soc); }

    /** Km driven for each % lately, NaN until enough was seen. */
    float kmPerPercent() { return rate; }

    /** Km left at that rate, NaN while unknown. */
    float rangeKm() { return lastSoc < 0 ? Float.NaN : lastSoc * kmPerPercent(); }

    String save(long wall) {
        StringBuilder b = new StringBuilder("1|");
        b.append(startWall).append('|').append(running ? wall : parkedWall).append('|').append(charged ? 1 : 0).append('|')
                .append(String.format(Locale.US, "%.3f", km)).append('|').append(driveMs).append('|')
                .append(startSoc).append('|').append(soc).append('|');
        for (double[] s : steps) b.append(String.format(Locale.US, "%.3f:%d,", s[0], (int) s[1]));
        b.append('|').append(rate);
        return b.toString();
    }

    /** Reads what save() wrote, into a new log; anything else leaves it empty. */
    void load(String text) {
        if (text == null) return;
        String[] f = text.split("\\|", -1);
        if (f.length != 10 || !"1".equals(f[0])) return;
        try {
            ArrayDeque<double[]> read = new ArrayDeque<>();
            for (String s : f[8].split(",")) {
                if (s.isEmpty()) continue;
                String[] p = s.split(":");
                read.addLast(new double[] {Double.parseDouble(p[0]), Integer.parseInt(p[1])});
            }
            long start = Long.parseLong(f[1]), parked = Long.parseLong(f[2]), ms = Long.parseLong(f[5]);
            double d = Double.parseDouble(f[4]);
            float known = Float.parseFloat(f[9]);
            int from = Integer.parseInt(f[6]), to = Integer.parseInt(f[7]);
            startWall = start;
            parkedWall = parked;
            charged = "1".equals(f[3]);
            km = d;
            driveMs = ms;
            rate = known;
            startSoc = from;
            soc = to;
            steps.clear();
            steps.addAll(read);
        } catch (RuntimeException e) {
            // unreadable: as if there had been none
        }
    }
}
