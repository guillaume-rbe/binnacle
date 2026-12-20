package com.shilapi.xcertplay

/**
 * What the session log file keeps of a debug message. The file is in shared storage and users
 * attach it to public issues, so with Debug logs off it holds no personal data:
 * - `TRACE ` lines (decrypted control traffic) are left out;
 * - iAP2 frames keep their header line only (direction, message name, sizes): their bodies carry
 *   callers' numbers and names, numbers dialled, now playing, Bluetooth devices and location;
 * - the full route guidance decodes (`iap2 route-guidance`, `iap2 maneuver`) are left out: they
 *   name the destination and roads (the short `route state=` lines stay);
 * - Bluetooth device names (`name=… address=`, as the bonded-phone lines log them) are hidden;
 * - hardware addresses (Bluetooth, Wi-Fi, device IDs) keep only their last byte.
 * With Debug logs on, everything is kept as it is.
 */
internal object FileLogPolicy {
    private val HARDWARE_ADDRESS = Regex("""(?<![0-9A-Fa-f])(?:[0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})(?![0-9A-Fa-f])""")
    private const val ROUTE_DECODE = "iap2 route-guidance"
    private const val MANEUVER_DECODE = "iap2 maneuver"
    private val DEVICE_NAME = Regex("""\bname=.*? (?=address=)""")

    fun forFile(message: String, debugLogs: Boolean): String? {
        if (debugLogs) return message
        if (message.startsWith("TRACE ")) return null
        if (message.startsWith(ROUTE_DECODE) || message.startsWith(MANEUVER_DECODE)) return null
        val kept = if (message.startsWith("IAP2 ")) message.substringBefore('\n') else message
        return maskAddresses(maskDeviceNames(kept))
    }

    fun maskDeviceNames(text: String): String = DEVICE_NAME.replace(text, "name=(hidden) ")

    fun maskAddresses(text: String): String =
        HARDWARE_ADDRESS.replace(text) { "xx:xx:xx:xx:xx:${it.groupValues[1]}" }
}
