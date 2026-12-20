package com.shilapi.xcertplay.iap2.message

import com.shilapi.xcertplay.iap2.catalog.Iap2Endpoints
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.iap2.wire.Iap2Parameter
import com.shilapi.xcertplay.iap2.wire.Iap2ParameterList
import com.shilapi.xcertplay.iap2.wire.Iap2ProtocolException
import java.time.Instant

/**
 * iAP2 route guidance (issue #180): the display component declared at identification, the
 * StartRouteGuidanceUpdates request that names it, and a log-only decode of what the iPhone sends.
 *
 * The parameter numbers follow public reverse-engineering notes, not Apple's specification, so
 * the decode never trusts a type: each value is shown by its length (a string when it is text, a
 * number when it is 1, 2, 4 or 8 bytes, otherwise hex), with the name it is believed to have.
 */
object Iap2RouteGuidance {
    /** IdentificationInformation parameter of the RouteGuidanceDisplayComponent group. */
    const val DISPLAY_COMPONENT = 30

    /** A component ID no other declared component uses (transports 0/1, vehicle 3/4). */
    const val COMPONENT_ID = 6
    const val MAX_NAME_LENGTH = 128
    const val MAX_MANEUVERS = 8

    const val ROUTE_GUIDANCE_UPDATE = 0x5201
    const val MANEUVER_UPDATE = 0x5202

    /** StartRouteGuidanceUpdates naming the declared component; empty without one, as before. */
    fun start(componentId: Int?): Iap2Frame = Iap2Messages.build(Iap2Endpoints.START_ROUTE_GUIDANCE_UPDATES) {
        if (componentId != null) u16(0, componentId)
    }

    /** One log line for a 0x5201 or 0x5202 frame, or null for any other message. */
    fun describe(frame: Iap2Frame): String? {
        val (label, fields) = when (frame.messageId) {
            ROUTE_GUIDANCE_UPDATE -> "route-guidance" to ROUTE_FIELDS
            MANEUVER_UPDATE -> "maneuver" to MANEUVER_FIELDS
            else -> return null
        }
        val parameters = try {
            Iap2ParameterList.parse(frame.payload).asList()
        } catch (_: Iap2ProtocolException) {
            return "iap2 $label undecodable (${frame.payload.size} bytes): ${hex(frame.payload, MAX_HEX_BYTES)}"
        }
        return buildString {
            append("iap2 ").append(label)
            parameters.forEach { parameter ->
                val field = fields[parameter.id]
                append(' ').append(field?.name ?: "p${parameter.id}").append('=')
                append(value(parameter, field?.kind ?: Kind.NUMBER))
            }
        }
    }

    private enum class Kind { TEXT, NUMBER, METRES, EPOCH, ROUTE_STATE, MANEUVER_STATE, UNITS }

    private class Field(val name: String, val kind: Kind)

    private fun value(parameter: Iap2Parameter, kind: Kind): String {
        val bytes = parameter.payload
        if (bytes.isEmpty()) return "(present)"
        if (kind == Kind.TEXT) text(bytes)?.let { return "\"$it\"" }
        val number = number(bytes) ?: return text(bytes)?.let { "\"$it\"" } ?: "0x${hex(bytes, MAX_HEX_BYTES)}"
        return when (kind) {
            Kind.METRES -> "${number}m"
            Kind.EPOCH -> if (number in 1..MAX_EPOCH) "$number(${Instant.ofEpochSecond(number)})" else number.toString()
            Kind.ROUTE_STATE -> named(number, ROUTE_STATES)
            Kind.MANEUVER_STATE -> named(number, MANEUVER_STATES)
            Kind.UNITS -> named(number, UNITS)
            else -> number.toString()
        }
    }

    /** A route state as the log shows it, e.g. `1(route-set)`. */
    fun stateName(state: Long): String = named(state, ROUTE_STATES)

    private fun named(value: Long, names: List<String>): String =
        if (value in 0 until names.size) "$value(${names[value.toInt()]})" else value.toString()

    /** Unsigned big-endian for 1, 2, 4 or 8 bytes (an 8-byte value is shown as signed). */
    internal fun number(bytes: ByteArray): Long? {
        if (bytes.size !in setOf(1, 2, 4, 8)) return null
        return bytes.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xff) }
    }

    /** NUL-terminated UTF-8 with no other control characters, or null. */
    internal fun text(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.last() != 0.toByte()) return null
        val decoded = bytes.copyOf(bytes.size - 1).decodeToString()
        if (decoded.any { it.isISOControl() || it == '�' }) return null
        return if (decoded.length > MAX_TEXT_CHARS) decoded.take(MAX_TEXT_CHARS) + "…" else decoded
    }

    private fun hex(bytes: ByteArray, limit: Int): String =
        bytes.take(limit).joinToString("") { "%02x".format(it.toInt() and 0xff) } +
            if (bytes.size > limit) "…(${bytes.size} bytes)" else ""

    private const val MAX_HEX_BYTES = 48
    private const val MAX_TEXT_CHARS = 128
    private const val MAX_EPOCH = 253_402_300_799L // 9999-12-31

    private val ROUTE_STATES = listOf(
        "no-route", "route-set", "arrived", "loading", "locating", "rerouting", "proceed-to-route",
    )
    private val MANEUVER_STATES = listOf("continue", "initial", "prepare", "execute")
    private val UNITS = listOf("km", "mi", "m", "yd", "ft")

    private val ROUTE_FIELDS = mapOf(
        0 to Field("component", Kind.NUMBER),
        1 to Field("state", Kind.ROUTE_STATE),
        2 to Field("maneuverState", Kind.MANEUVER_STATE),
        3 to Field("road", Kind.TEXT),
        4 to Field("destination", Kind.TEXT),
        5 to Field("eta", Kind.EPOCH),
        // Seconds left (660 with an ETA 11 minutes away, Apple Maps 27 Nov).
        6 to Field("timeRemaining", Kind.NUMBER),
        7 to Field("distanceRemaining", Kind.METRES),
        8 to Field("distanceRemainingText", Kind.TEXT),
        9 to Field("distanceRemainingUnits", Kind.UNITS),
        10 to Field("distanceToManeuver", Kind.METRES),
        11 to Field("distanceToManeuverText", Kind.TEXT),
        12 to Field("distanceToManeuverUnits", Kind.UNITS),
        13 to Field("maneuverList", Kind.NUMBER),
        14 to Field("maneuverCount", Kind.NUMBER),
        15 to Field("visibleInApp", Kind.NUMBER),
        16 to Field("laneIndex", Kind.NUMBER),
        17 to Field("laneTotal", Kind.NUMBER),
        18 to Field("laneShowing", Kind.NUMBER),
        19 to Field("source", Kind.TEXT),
        20 to Field("sourceSupportsRouteGuidance", Kind.NUMBER),
    )
    private val MANEUVER_FIELDS = mapOf(
        0 to Field("component", Kind.NUMBER),
        1 to Field("index", Kind.NUMBER),
        2 to Field("description", Kind.TEXT),
        3 to Field("type", Kind.NUMBER),
        4 to Field("afterRoad", Kind.TEXT),
        5 to Field("distanceBetween", Kind.METRES),
        6 to Field("distanceBetweenText", Kind.TEXT),
        7 to Field("distanceBetweenUnits", Kind.UNITS),
        8 to Field("drivingSide", Kind.NUMBER),
        9 to Field("junctionType", Kind.NUMBER),
        10 to Field("junctionAngle", Kind.NUMBER),
        11 to Field("exitAngle", Kind.NUMBER),
    )
}

/**
 * The route the iPhone is guiding to, for the dash (issue #180): [distanceMetres] left, and when
 * the iPhone sends them the time left, the ETA (seconds since 1970), the destination's name and
 * the next turn.
 */
data class Iap2Route(
    val distanceMetres: Long,
    val timeRemainingSeconds: Long? = null,
    val etaEpochSeconds: Long? = null,
    val destination: String? = null,
    val nextTurn: Iap2Turn? = null,
)

/**
 * The next turn, for the dash's next-turn card: the iPhone's own [distance] text and [units]
 * ("300", "m"; Apple Maps rounds it as CarPlay shows it), and the maneuver's [type] (ManeuverType:
 * 1 left, 2 right, 3 straight on, 8 off ramp, 11 start, 12 arrive, 13 keep left, 28 and up
 * roundabout exits, seen from Apple Maps, Nov 2026), [description] ("Turn left", or
 * often just the road, "Main St") and [road] after it. Any may be missing.
 */
data class Iap2Turn(
    val distance: String,
    val units: String,
    val type: Int? = null,
    val description: String? = null,
    val road: String? = null,
)

/**
 * Keeps the latest route from RouteGuidanceUpdate (0x5201) frames, and the maneuvers from
 * RouteGuidanceManeuverUpdate (0x5202) frames for its next turn. Fields the iPhone leaves out
 * keep their last value; "no route" (0) and "arrived" (2) clear it. A route counts as active in the
 * states route set (1), rerouting (5) and proceed to route (6), once a distance has arrived.
 * Checked against Apple Maps on 27 Nov 2026: p1 state, p4 destination, p5 ETA, p6 time left (s),
 * p7 distance left (m); route drive 30 Nov: p11/p12 distance to the next maneuver as shown, p13 the current
 * maneuver indexes (u16 each, the next one first), 0x5202 p1 index, p2 description, p3 type,
 * p4 road after it.
 */
class Iap2RouteAccumulator {
    private var state: Long? = null
    private var distance: Long? = null
    private var remaining: Long? = null
    private var eta: Long? = null
    private var destination: String? = null
    private var turnDistance: String? = null
    private var turnUnits: Long? = null
    private var turnIndex: Int? = null
    private val maneuvers = HashMap<Int, Maneuver>()

    private data class Maneuver(val type: Int?, val description: String?, val road: String?)

    /** The route after [frame], or null when none is active. Malformed frames change nothing. */
    @Synchronized
    fun update(frame: Iap2Frame): Iap2Route? {
        if (frame.messageId != Iap2RouteGuidance.ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != Iap2RouteGuidance.MANEUVER_UPDATE
        ) return current()
        val parameters = try {
            Iap2ParameterList.parse(frame.payload).asList()
        } catch (_: Iap2ProtocolException) {
            return current()
        }
        if (frame.messageId == Iap2RouteGuidance.MANEUVER_UPDATE) {
            maneuver(parameters)
            return current()
        }
        val before = state
        val turnBefore = turnIndex
        var turnDistanceSent = false
        parameters.forEach { parameter ->
            val bytes = parameter.payload
            when (parameter.id) {
                STATE -> Iap2RouteGuidance.number(bytes)?.let { state = it }
                DISTANCE -> Iap2RouteGuidance.number(bytes)?.takeIf { it >= 0 }?.let { distance = it }
                TIME_REMAINING -> Iap2RouteGuidance.number(bytes)?.takeIf { it >= 0 }?.let { remaining = it }
                ETA -> Iap2RouteGuidance.number(bytes)?.takeIf { it > 0 }?.let { eta = it }
                DESTINATION -> Iap2RouteGuidance.text(bytes)?.let { destination = it.ifEmpty { null } }
                TURN_DISTANCE_TEXT -> Iap2RouteGuidance.text(bytes)?.let {
                    turnDistance = it.ifEmpty { null }
                    turnDistanceSent = true
                }
                TURN_DISTANCE_UNITS -> Iap2RouteGuidance.number(bytes)?.let { turnUnits = it }
                // the current maneuvers, u16 each, the next one first (empty: none yet)
                MANEUVER_LIST -> turnIndex = if (bytes.size >= 2 && bytes.size % 2 == 0) {
                    (bytes[0].toInt() and 0xff) shl 8 or (bytes[1].toInt() and 0xff)
                } else {
                    null
                }
            }
        }
        // the next maneuver moved on without its distance: the old one's isn't its distance
        if (turnIndex != turnBefore && !turnDistanceSent) turnDistance = null
        if (state == NO_ROUTE || state == ARRIVED) {
            clear()
        } else if (state != before && (state == LOADING || state == REROUTING)) {
            // a new route (or a reroute) numbers its maneuvers afresh; the iPhone sends them after this
            clearTurn()
        }
        return current()
    }

    /** The last route state the iPhone sent, or null before any (see [Iap2RouteGuidance.stateName]). */
    val lastState: Long?
        @Synchronized get() = state

    /** True when the last update said the route ended at its destination (state 2). */
    val arrived: Boolean
        @Synchronized get() = state == ARRIVED

    @Synchronized
    fun reset() {
        state = null
        clear()
    }

    private fun clear() {
        distance = null
        remaining = null
        eta = null
        destination = null
        clearTurn()
    }

    private fun clearTurn() {
        turnDistance = null
        turnUnits = null
        turnIndex = null
        maneuvers.clear()
    }

    private fun maneuver(parameters: List<Iap2Parameter>) {
        var index: Int? = null
        var type: Int? = null
        var description: String? = null
        var road: String? = null
        parameters.forEach { parameter ->
            val bytes = parameter.payload
            when (parameter.id) {
                M_INDEX -> index = Iap2RouteGuidance.number(bytes)?.takeIf { it in 0..MAX_INDEX }?.toInt()
                M_DESCRIPTION -> description = Iap2RouteGuidance.text(bytes)?.ifEmpty { null }
                M_TYPE -> type = Iap2RouteGuidance.number(bytes)?.takeIf { it in 0..MAX_INDEX }?.toInt()
                M_ROAD -> road = Iap2RouteGuidance.text(bytes)?.ifEmpty { null }
            }
        }
        val at = index ?: return
        if (at !in maneuvers && maneuvers.size >= MAX_KEPT) {
            // never grows without bound: the maneuvers already passed go first
            val next = turnIndex ?: 0
            maneuvers.keys.removeAll { it < next }
            if (maneuvers.size >= MAX_KEPT) maneuvers.clear()
        }
        // a field the update leaves out keeps what the iPhone sent before for this maneuver
        val old = maneuvers[at]
        maneuvers[at] = Maneuver(type ?: old?.type, description ?: old?.description, road ?: old?.road)
    }

    private fun turn(): Iap2Turn? {
        val text = turnDistance ?: return null
        val units = turnUnits?.let { UNIT_NAMES.getOrNull(it.toInt()) } ?: return null
        val m = turnIndex?.let { maneuvers[it] } ?: return null
        return Iap2Turn(text, units, m.type, m.description, m.road)
    }

    private fun current(): Iap2Route? {
        val metres = distance ?: return null
        if (state !in ACTIVE) return null
        return Iap2Route(metres, remaining, eta, destination, turn())
    }

    private companion object {
        const val STATE = 1
        const val DESTINATION = 4
        const val ETA = 5
        const val TIME_REMAINING = 6
        const val DISTANCE = 7
        const val TURN_DISTANCE_TEXT = 11
        const val TURN_DISTANCE_UNITS = 12
        const val MANEUVER_LIST = 13
        const val M_INDEX = 1
        const val M_DESCRIPTION = 2
        const val M_TYPE = 3
        const val M_ROAD = 4
        const val MAX_INDEX = 0xffffL
        const val MAX_KEPT = 256
        val UNIT_NAMES = listOf("km", "mi", "m", "yd", "ft")
        const val LOADING = 3L
        const val REROUTING = 5L
        const val NO_ROUTE = 0L
        const val ARRIVED = 2L
        val ACTIVE = setOf(1L, 5L, 6L)
    }
}
