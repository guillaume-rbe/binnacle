package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDecodeFlowTest {
    @Test
    fun closingQueueDisposesFramesItStillOwns() {
        val discarded = mutableListOf<String>()
        val queue = VideoWorkQueue<String>(1, discarded::add)
        assertTrue(queue.frame("frame"))

        queue.close()

        assertEquals(listOf("frame"), discarded)
        assertFalse(queue.frame("late"))
    }

    @Test
    fun queueReportsFullOnlyWhileEveryFrameSlotIsTaken() {
        val queue = VideoWorkQueue<String>(2)
        queue.control("config")
        assertFalse(queue.framesFull)
        assertTrue(queue.frame("a"))
        assertFalse(queue.framesFull)
        assertTrue(queue.frame("b"))
        assertTrue(queue.framesFull)
        assertEquals("config", queue.poll(0))
        assertTrue(queue.framesFull)
        assertEquals("a", queue.poll(0))
        assertFalse(queue.framesFull)
    }

    @Test
    fun unseenHoldWaitsForAFullQueueAfterTwoSecondsWithNoScreenComing() {
        val hold = UnseenHold(enabled = true)
        val long = UnseenHold.HOLD_NS
        assertFalse(hold.decodeOffscreen(long - 1, queueFull = true, screenPending = false))
        assertFalse(hold.decodeOffscreen(long, queueFull = false, screenPending = false))
        assertFalse(hold.decodeOffscreen(long, queueFull = true, screenPending = true))
        assertTrue(hold.decodeOffscreen(long, queueFull = true, screenPending = false))
        assertTrue(hold.decoding)
    }

    @Test
    fun unseenHoldIsOffForOtherScreensAndAfterTheFirstScreen() {
        val long = UnseenHold.HOLD_NS
        assertFalse(UnseenHold(enabled = false).decodeOffscreen(long, queueFull = true, screenPending = false))
        val hold = UnseenHold(enabled = true)
        assertTrue(hold.decodeOffscreen(long, queueFull = true, screenPending = false))
        hold.screenAttached()
        assertFalse(hold.decoding)
        assertFalse(hold.decodeOffscreen(long, queueFull = true, screenPending = false))
    }

    @Test
    fun unseenHoldDoesNotRetryAfterAFailure() {
        val long = UnseenHold.HOLD_NS
        val hold = UnseenHold(enabled = true)
        assertTrue(hold.decodeOffscreen(long, queueFull = true, screenPending = false))
        hold.failed()
        assertFalse(hold.decoding)
        assertFalse(hold.decodeOffscreen(long, queueFull = true, screenPending = false))
    }

    @Test
    fun pumpReleasesBufferOnlyAfterCodecAcceptsIt() {
        var attempts = 0
        var releases = 0
        val pump = VideoDecodePump(object : VideoDecodePump.Port {
            override fun drain() = Unit
            override fun queue(bytes: ByteArray, size: Int, presentationTimeUs: Long): Boolean {
                attempts++
                assertEquals(3, size)
                return attempts == 2
            }
        })
        pump.submit(ByteArray(16), 3, 42) { releases++ }

        pump.tick()
        assertEquals(0, releases)
        pump.tick()
        assertEquals(1, releases)
    }

    @Test
    fun clearingPumpReleasesPendingBuffer() {
        var releases = 0
        val pump = VideoDecodePump(object : VideoDecodePump.Port {
            override fun drain() = Unit
            override fun queue(bytes: ByteArray, size: Int, presentationTimeUs: Long) = false
        })
        pump.submit(ByteArray(1), 1, 0) { releases++ }

        pump.clear()

        assertEquals(1, releases)
    }
}
