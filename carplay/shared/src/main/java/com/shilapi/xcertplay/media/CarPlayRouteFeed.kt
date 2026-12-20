package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.iap2.message.Iap2Route

/**
 * The route the iPhone is guiding to, for a host app (Binnacle, through CarPlayEmbedService;
 * issue #180). Null while no route is active or no session runs. Only sent when it changes.
 */
object CarPlayRouteFeed {
    private var observer: ((Iap2Route?, Boolean) -> Unit)? = null
    private var current: Iap2Route? = null
    private var arrived = false

    /**
     * One observer at a time; null stops it. It gets the current route at once (never an old
     * arrival), then each change, called under the lock so deliveries keep the order the routes were
     * set in: it must only post (CarPlayEmbedService hands each one to its main thread). The flag is
     * true on the null that ends a route at its destination (Apple Maps' "arrived").
     */
    @Synchronized
    fun observe(next: ((Iap2Route?, Boolean) -> Unit)?) {
        observer = next
        next?.invoke(current, false)
    }

    /** True while a route is being shown. */
    val hasRoute: Boolean
        @Synchronized get() = current != null

    /**
     * Called on the iAP2 thread, and with null when a session ends. [arrivedNow] marks a null that
     * ends the route on show at its destination; it is ignored with a route or with none on show.
     */
    @Synchronized
    fun publish(route: Iap2Route?, arrivedNow: Boolean = false) {
        val nextArrived = route == null && arrivedNow && (current != null || arrived)
        if (route == current && nextArrived == arrived) return
        current = route
        arrived = nextArrived
        observer?.invoke(route, nextArrived)
    }
}
