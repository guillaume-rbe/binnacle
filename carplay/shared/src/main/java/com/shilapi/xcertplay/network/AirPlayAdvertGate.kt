package com.shilapi.xcertplay.network

/**
 * Decides when a wireless bring-up publishes its AirPlay service. NsdManager can't keep the service
 * to the CarPlay hotspot (Android 10), so a published service also reaches a home Wi-Fi the unit is
 * on; the iPhone gets the receiver's address and port over iAP2, so the service is only a fallback:
 * published if the iPhone hasn't connected some time after it first got the Wi-Fi details, and
 * withdrawn once it connects. Pure and synchronized, so publishing and connecting can't cross (a
 * publish after "connected" would stay up for the whole session).
 */
class AirPlayAdvertGate {
    interface Service {
        /** Publishes the service; true when it was requested. */
        fun advertise(): Boolean

        /** Withdraws the service; true when it was published. */
        fun withdraw(): Boolean
    }

    /** The iPhone connected: [withdrawn] a published service; [afterMillis] since the Wi-Fi details. */
    data class Settled(val withdrawn: Boolean, val afterMillis: Long?)

    private var service: Service? = null
    private var detailsAtNanos: Long? = null
    private var connected = false
    private var published = false
    private var retracted = false
    private var closed = false

    /** The bring-up's Bonjour client, once it exists. */
    @Synchronized
    fun attach(service: Service) {
        if (!closed) this.service = service
    }

    /** The iPhone got the Wi-Fi details. True the first time only, when the fallback timer starts. */
    @Synchronized
    fun detailsSent(nowNanos: Long): Boolean {
        if (closed || connected || detailsAtNanos != null) return false
        detailsAtNanos = nowNanos
        return true
    }

    /** The fallback timer ran out (and the networks allow it). True when this published the service. */
    @Synchronized
    fun fallbackDue(): Boolean {
        val current = service ?: return false
        if (closed || connected || published || retracted) return false
        if (!current.advertise()) return false
        published = true
        return true
    }

    /** The iPhone connected. Null when it already had, or the bring-up has ended. */
    @Synchronized
    fun connected(nowNanos: Long): Settled? {
        if (closed || connected) return null
        connected = true
        val withdrawn = published && service?.withdraw() == true
        published = false
        return Settled(withdrawn, detailsAtNanos?.let { (nowNanos - it) / 1_000_000 })
    }

    /** Still waiting for the iPhone: neither connected, published nor closed. */
    @Synchronized
    fun waiting(): Boolean = !closed && !connected && !published

    /** The service is published now. */
    @Synchronized
    fun isPublished(): Boolean = published

    /** The fallback may still publish, or is published: worth watching the networks for. */
    @Synchronized
    fun watching(): Boolean = !closed && !connected && !retracted

    /**
     * The networks stopped allowing a published service (the unit joined another one): withdraw it,
     * and publish nothing more in this bring-up. True when it was published.
     */
    @Synchronized
    fun retract(): Boolean {
        if (closed || connected || !published) return false
        published = false
        retracted = true
        service?.withdraw()
        return true
    }

    /**
     * The bring-up ended; nothing is published after this (its Bonjour client is closed apart, which
     * unregisters a published service). True when a service was still published.
     */
    @Synchronized
    fun close(): Boolean {
        if (closed) return false
        closed = true
        val wasPublished = published
        published = false
        return wasPublished
    }

    companion object {
        /**
         * Why the fallback may not publish now, or null when it may: only when the CarPlay [hotspot]
         * is the one network a published service would be announced on ([candidates], null when
         * they couldn't be read). On a dash also on home Wi-Fi, every fallback announced a receiver
         * with that session's new deviceid there, and AirPlay clients (Music Assistant) added a new
         * speaker each time. Fails closed.
         */
        fun blockedReason(candidates: List<String>?, hotspot: String?): String? = when {
            hotspot == null -> "hotspot interface unknown"
            candidates == null -> "networks unreadable"
            hotspot !in candidates -> "hotspot $hotspot not among the networks (${candidates.joinToString().ifEmpty { "none" }})"
            candidates.size > 1 -> "also on ${candidates.filter { it != hotspot }.joinToString()}"
            else -> null
        }
    }
}
