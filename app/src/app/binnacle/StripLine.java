package app.binnacle;

/**
 * The line of light under the speed (fork guillaume-rbe, owner 23 Dec: in place of the power line):
 * the dashboard part of the owner's LED strip, live, as the Ruban LED app tells it (DashApp), its
 * animations included; never the doors' part. 15 colours from left to right, each segment's
 * brightness in the alpha. Between two pictures the colours glide, so 10 a second look smooth.
 * Dark when Ruban LED has gone quiet. Pure logic, so it is tested on the JVM (StripLineTest).
 */
final class StripLine {
    static final int N = 15;
    /** Ruban LED repeats itself every 2 s: after this long without a word the line goes dark. */
    static final long STALE_MS = 6000;
    /** How fast the colours follow: about two thirds of the way in this long. */
    private static final float GLIDE_MS = 45;

    private final int[] heard = new int[N], shown = new int[N];
    private final float[][] now = new float[N][4];     // a, r, g, b
    private long heardAt = -STALE_MS;

    /** A picture from Ruban LED; false when it is malformed or nothing new. */
    boolean hear(int[] colours, long at) {
        if (colours == null || colours.length != N) return false;
        boolean fresh = at - heardAt >= STALE_MS || !java.util.Arrays.equals(colours, heard);
        System.arraycopy(colours, 0, heard, 0, N);
        heardAt = at;
        return fresh;
    }

    /** Moves the shown colours dt ms on; true while they are still moving. */
    boolean step(long at, float dt) {
        boolean quiet = at - heardAt >= STALE_MS, moving = false;
        float k = 1 - (float) Math.exp(-dt / GLIDE_MS);
        for (int i = 0; i < N; i++) {
            int c = heard[i];
            float level = quiet ? 0 : (c >>> 24) / 255f;
            // a strip lights a dark car at 20 %; on a screen that would hardly show: lift the low end
            float a = 255 * (float) Math.sqrt(level);
            float[] v = now[i];
            moving |= glide(v, 0, a, k);
            if (level > 0) {                            // a dark segment keeps its colour while it fades
                boolean was = v[0] > 1;
                for (int ch = 1; ch < 4; ch++) {
                    float to = c >> (24 - 8 * ch) & 0xff;
                    if (!was) v[ch] = to; else moving |= glide(v, ch, to, k);
                }
            }
            shown[i] = Math.round(v[0]) << 24 | Math.round(v[1]) << 16 | Math.round(v[2]) << 8 | Math.round(v[3]);
        }
        return moving;
    }

    private static boolean glide(float[] v, int i, float to, float k) {
        v[i] += (to - v[i]) * k;
        if (Math.abs(to - v[i]) < 0.75f) { v[i] = to; return false; }
        return true;
    }

    /** The colours to draw, left to right (the same array each time). */
    int[] colours() { return shown; }

    /** Any light at all. */
    boolean lit() {
        for (int c : shown) if (c >>> 24 != 0) return true;
        return false;
    }
}
