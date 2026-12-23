package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPlanTest {
    @Test
    fun aSquareCoverIsKeptWhole() {
        assertEquals(CoverPlan(sample = 1, left = 0, top = 0, side = 600, out = 448), CoverPlan.of(600, 600))
    }

    @Test
    fun aVideoThumbnailIsCroppedToItsMiddleNotSquashed() {
        assertEquals(CoverPlan(sample = 1, left = 280, top = 0, side = 720, out = 448), CoverPlan.of(1280, 720))
    }

    @Test
    fun aTallCoverIsCroppedToItsMiddle() {
        assertEquals(CoverPlan(sample = 1, left = 0, top = 100, side = 500, out = 448), CoverPlan.of(500, 700))
    }

    @Test
    fun aSmallCoverIsNeverBlownUp() {
        assertEquals(200, CoverPlan.of(200, 200)!!.out)
    }

    @Test
    fun aHugeCoverIsDecodedSmallerButNeverBelowWhatIsSent() {
        val plan = CoverPlan.of(3000, 3000)!!
        assertEquals(4, plan.sample)
        assertTrue(3000 / plan.sample >= plan.out)
    }

    @Test
    fun anUnreadableImageHasNoPlan() {
        assertNull(CoverPlan.of(-1, -1))
        assertNull(CoverPlan.of(0, 300))
    }
}
