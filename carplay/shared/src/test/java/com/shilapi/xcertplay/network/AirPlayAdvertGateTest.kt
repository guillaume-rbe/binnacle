package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayAdvertGateTest {
    private class FakeService : AirPlayAdvertGate.Service {
        var published = false
        var advertiseCalls = 0
        override fun advertise(): Boolean {
            advertiseCalls++
            published = true
            return true
        }

        override fun withdraw(): Boolean {
            val was = published
            published = false
            return was
        }
    }

    private fun gate(service: FakeService = FakeService()) = AirPlayAdvertGate().apply { attach(service) }

    @Test
    fun nothingIsPublishedWhenTheIphoneConnectsInTime() {
        val service = FakeService()
        val gate = gate(service)
        assertTrue(gate.detailsSent(1_000_000_000L))
        assertEquals(AirPlayAdvertGate.Settled(withdrawn = false, afterMillis = 6_400), gate.connected(7_400_000_000L))
        assertFalse(gate.fallbackDue())
        assertEquals(0, service.advertiseCalls)
    }

    @Test
    fun theFallbackPublishesAndTheConnectionWithdraws() {
        val service = FakeService()
        val gate = gate(service)
        assertTrue(gate.detailsSent(0))
        assertTrue(gate.fallbackDue())
        assertTrue(service.published)
        assertFalse(gate.fallbackDue())
        assertEquals(1, service.advertiseCalls)
        assertEquals(AirPlayAdvertGate.Settled(withdrawn = true, afterMillis = 12_000), gate.connected(12_000_000_000L))
        assertFalse(service.published)
        assertNull(gate.connected(13_000_000_000L))
    }

    @Test
    fun onlyTheFirstWiFiDetailsStartTheTimer() {
        val gate = gate()
        assertTrue(gate.detailsSent(0))
        assertFalse(gate.detailsSent(1))
    }

    @Test
    fun aConnectionBeforeTheWiFiDetailsStopsTheFallback() {
        val service = FakeService()
        val gate = gate(service)
        assertEquals(AirPlayAdvertGate.Settled(withdrawn = false, afterMillis = null), gate.connected(5))
        assertFalse(gate.detailsSent(10))
        assertFalse(gate.fallbackDue())
        assertEquals(0, service.advertiseCalls)
    }

    @Test
    fun aClosedBringUpPublishesNothing() {
        val service = FakeService()
        val gate = gate(service)
        assertTrue(gate.detailsSent(0))
        gate.close()
        assertFalse(gate.fallbackDue())
        assertNull(gate.connected(1))
        assertEquals(0, service.advertiseCalls)
    }

    @Test
    fun closingReportsAServiceStillPublished() {
        val gate = gate()
        assertTrue(gate.detailsSent(0))
        assertTrue(gate.fallbackDue())
        assertTrue(gate.close())
        assertFalse(gate.close())
    }

    @Test
    fun closingWithNothingPublishedReportsNothing() {
        assertFalse(gate().close())
    }

    @Test
    fun theFallbackIsOnlyAllowedWhenTheHotspotIsTheOnlyNetwork() {
        assertNull(AirPlayAdvertGate.blockedReason(listOf("p2p-wlan0-0"), "p2p-wlan0-0"))
        // also on home Wi-Fi: it would be announced there with a new deviceid
        assertEquals("also on wlan0", AirPlayAdvertGate.blockedReason(listOf("wlan0", "p2p-wlan0-0"), "p2p-wlan0-0"))
        assertNotNull(AirPlayAdvertGate.blockedReason(listOf("p2p-wlan0-0", "rmnet0"), "p2p-wlan0-0"))
        // fails closed: interfaces unreadable, hotspot missing from them, or hotspot unknown
        assertEquals("networks unreadable", AirPlayAdvertGate.blockedReason(null, "p2p-wlan0-0"))
        assertNotNull(AirPlayAdvertGate.blockedReason(emptyList(), "p2p-wlan0-0"))
        assertNotNull(AirPlayAdvertGate.blockedReason(listOf("wlan0"), "p2p-wlan0-0"))
        assertEquals("hotspot interface unknown", AirPlayAdvertGate.blockedReason(listOf("p2p-wlan0-0"), null))
    }

    @Test
    fun aRetractedServiceIsWithdrawnAndNeverPublishedAgain() {
        val service = FakeService()
        val gate = gate(service)
        assertTrue(gate.detailsSent(0))
        assertFalse(gate.retract())
        assertTrue(gate.fallbackDue())
        assertTrue(gate.isPublished())
        assertTrue(gate.retract())
        assertFalse(service.published)
        assertFalse(gate.watching())
        assertFalse(gate.fallbackDue())
        assertEquals(1, service.advertiseCalls)
        assertEquals(AirPlayAdvertGate.Settled(withdrawn = false, afterMillis = 5), gate.connected(5_000_000))
    }

    @Test
    fun noServiceYetMeansNoPublish() {
        val gate = AirPlayAdvertGate()
        assertTrue(gate.detailsSent(0))
        assertFalse(gate.fallbackDue())
    }
}
