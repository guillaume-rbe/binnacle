package com.shilapi.xcertplay.orchestration

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WirelessBringUpTest {
    /** A clock that only moves when the code under test sleeps. */
    private var now = 0L
    private val sleep: (Long) -> Unit = { now += it }

    @Test
    fun bluetoothAlreadyOnCostsNoTime() {
        assertTrue(WirelessBringUp.awaitBluetooth({ true }, { false }, { now }, sleep))
        assertEquals(0L, now)
    }

    @Test
    fun bluetoothComingBackAfterAWakeIsWaitedFor() {
        assertTrue(WirelessBringUp.awaitBluetooth({ now >= 4_000 }, { false }, { now }, sleep))
        assertTrue("noticed late: $now ms", now in 4_000L..4_500L)
    }

    @Test
    fun bluetoothThatStaysOffIsGivenUpOn() {
        assertFalse(WirelessBringUp.awaitBluetooth({ false }, { false }, { now }, sleep))
        assertEquals(WirelessBringUp.BLUETOOTH_WAIT_MILLIS, now)
    }

    @Test
    fun aCancelledBringUpStopsWaitingForBluetooth() {
        assertFalse(WirelessBringUp.awaitBluetooth({ false }, { now >= 1_000 }, { now }, sleep))
        assertTrue("stopped late: $now ms", now <= 1_500)
    }

    @Test
    fun anIphoneThatAnswersTheSecondCallIsConnected() {
        var calls = 0
        val result = WirelessBringUp.callIphone({ false }, sleep) {
            if (++calls < 2) throw IOException("no answer")
            "connected"
        }
        assertEquals("connected", result)
        assertEquals(2, calls)
        assertEquals(WirelessBringUp.CALL_PAUSE_MILLIS, now)
    }

    @Test
    fun anIphoneThatNeverAnswersFailsWithItsLastError() {
        var calls = 0
        try {
            WirelessBringUp.callIphone<Unit>({ false }, sleep) { throw IOException("no answer ${++calls}") }
            fail("should have thrown")
        } catch (error: IOException) {
            assertEquals("no answer ${WirelessBringUp.CALL_ROUNDS}", error.message)
        }
        assertEquals(WirelessBringUp.CALL_ROUNDS, calls)
    }

    @Test
    fun aCancelledBringUpIsNotCalledAgain() {
        var calls = 0
        try {
            WirelessBringUp.callIphone<Unit>({ calls > 0 }, sleep) { calls++; throw IOException("cancelled") }
            fail("should have thrown")
        } catch (error: IOException) {
            assertEquals("cancelled", error.message)
        }
        assertEquals(1, calls)
    }
}
