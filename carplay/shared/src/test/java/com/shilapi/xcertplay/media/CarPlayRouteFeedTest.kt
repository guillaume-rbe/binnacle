package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.iap2.message.Iap2Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayRouteFeedTest {
    private val seen = mutableListOf<Pair<Iap2Route?, Boolean>>()

    @After
    fun tearDown() {
        CarPlayRouteFeed.observe(null)
        CarPlayRouteFeed.publish(null)
    }

    @Test
    fun arrivalIsMarkedOnceAndNeverReplayed() {
        CarPlayRouteFeed.publish(null)
        CarPlayRouteFeed.observe { route, arrived -> seen += route to arrived }
        val route = Iap2Route(150, destination = "Queen Street")
        CarPlayRouteFeed.publish(route)
        CarPlayRouteFeed.publish(null, arrivedNow = true)
        CarPlayRouteFeed.publish(null, arrivedNow = true)      // Apple Maps repeats "arrived": no second one
        CarPlayRouteFeed.publish(null)                         // then "no route"
        assertEquals(listOf<Pair<Iap2Route?, Boolean>>(null to false, route to false, null to true, null to false), seen)

        seen.clear()
        CarPlayRouteFeed.publish(null, arrivedNow = true)
        CarPlayRouteFeed.observe { r, arrived -> seen += r to arrived }   // a new observer: no old arrival
        assertEquals(listOf<Pair<Iap2Route?, Boolean>>(null to false), seen)
    }

    @Test
    fun arrivalIsIgnoredWithARoute() {
        CarPlayRouteFeed.publish(null)
        CarPlayRouteFeed.observe { route, arrived -> seen += route to arrived }
        val route = Iap2Route(5000)
        CarPlayRouteFeed.publish(route, arrivedNow = true)
        assertEquals(listOf<Pair<Iap2Route?, Boolean>>(null to false, route to false), seen)
    }
}
