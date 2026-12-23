package com.shilapi.xcertplay

/**
 * How the iPhone's cover becomes the square one the dash shows (fork guillaume-rbe): decode at
 * 1/[sample], take the middle square ([left], [top], [side], in the source's pixels), scale it to
 * [out]. A video thumbnail (YouTube Music) is cropped, where it used to be squashed into the square.
 */
internal data class CoverPlan(val sample: Int, val left: Int, val top: Int, val side: Int, val out: Int) {
    companion object {
        /** Twice the 224 px the dash draws it at, so it is only ever scaled down, by exactly two. */
        const val MAX_PX = 448

        fun of(width: Int, height: Int): CoverPlan? {
            if (width <= 0 || height <= 0) return null
            val side = minOf(width, height)
            var sample = 1
            while (side / (sample * 2) >= MAX_PX) sample *= 2
            return CoverPlan(sample, (width - side) / 2, (height - side) / 2, side, minOf(side, MAX_PX))
        }
    }
}
