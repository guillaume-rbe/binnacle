package app.binnacle;

/**
 * What a tap on a swipe card does (owner, 13 Dec). Pure logic, so tests/run.sh can check it.
 *
 * Now playing: a tap on playing music pauses it. A tap on paused music plays it again only when
 * this dash paused it and the car's Bluetooth audio is still there: a pause from anywhere else
 * may be the car itself, which pauses CarPlay when the driver picks one of its own sources, and
 * playing then would send music the car isn't listening to, with no way to pause it short of
 * opening CarPlay (owner, 13 Dec drive). Any other tap brings up CarPlay in the centre, where
 * the music can be picked again. Navigation: a tap brings up CarPlay in the centre, like a
 * tapped phone notification (owner, 13 Dec).
 */
final class MediaTap {
    static final int NONE = 0, PAUSE = 1, PLAY = 2, OPEN = 3;

    private MediaTap() {}

    /**
     * A tap on the Now playing page.
     * @param playing  the iPhone reports it playing
     * @param controls the iPhone takes media controls (its media remote is up)
     * @param keys     CarPlay's session takes keys now (streaming)
     * @param resumable the pause was this dash's own and the car's Bluetooth audio is there ({@link PausedHere})
     * @param canOpen  CarPlay can be brought up in the centre (connected and not on screen)
     */
    static int onMedia(boolean playing, boolean controls, boolean keys, boolean resumable, boolean canOpen) {
        if (keys && controls) {
            if (playing) return PAUSE;
            if (resumable) return PLAY;
        }
        return canOpen ? OPEN : NONE;
    }

    /** A tap on the Navigation page. */
    static int onNavigation(boolean canOpen) {
        return canOpen ? OPEN : NONE;
    }

    /**
     * Remembers that this dash paused the music (a card tap; the wheel's keys don't count), until
     * the music plays again from anywhere, the dash plays it itself, the music goes away, or
     * {@link #LIMIT_MS} passes. A "playing" heard before the iPhone first reports the pause is
     * its last word from before the pause reached it, so that one is ignored (for up to
     * {@link #GRACE_MS}). The time limit is there because the car switching to its own music
     * while CarPlay is already paused sends no word at all.
     */
    static final class PausedHere {
        static final long GRACE_MS = 3000;
        static final long LIMIT_MS = 2 * 60_000;
        private long pausedAt = -1;
        private boolean pauseHeard;

        void paused(long now) { pausedAt = now; pauseHeard = false; }

        void played() { pausedAt = -1; }

        /** Each Now playing report (null: nothing playing any more). */
        void heard(Boolean playing, long now) {
            if (pausedAt < 0) return;
            if (playing == null) pausedAt = -1;
            else if (!playing) pauseHeard = true;
            else if (pauseHeard || now - pausedAt > GRACE_MS) pausedAt = -1;
        }

        /**
         * A tap may play the music again: this dash paused it within the time limit, it is
         * paused, and the car's Bluetooth audio is there.
         */
        boolean resumable(boolean playing, boolean carAudio, long now) {
            return pausedAt >= 0 && now - pausedAt < LIMIT_MS && !playing && carAudio;
        }
    }
}
