package com.shilapi.xcertplay.network

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal data class WifiP2pCredentials(
    val ssid: String,
    val passphrase: String,
)

internal fun mfiCertificateWifiP2pCredentials(
    certificate: ByteArray,
    ssidPrefix: String = LEGACY_WIFI_P2P_SSID_PREFIX,
): WifiP2pCredentials {
    require(certificate.isNotEmpty()) { "MFi certificate must not be empty" }
    val digest = MessageDigest.getInstance("SHA-1").digest(certificate)
    val digestHex = buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(HEX_DIGITS[value ushr 4])
            append(HEX_DIGITS[value and 0x0f])
        }
    }
    return WifiP2pCredentials(
        ssid = ssidPrefix + digestHex.take(MFI_CERTIFICATE_SSID_SUFFIX_LENGTH),
        passphrase = digestHex.takeLast(MFI_CERTIFICATE_PASSPHRASE_LENGTH),
    )
}

/**
 * The group's credentials. The SSID ends in 4 hex digits from the MFi certificate (stable, so the
 * phone recognises the network) and the passphrase is random, made once per install and kept in
 * this app's private storage. It used to be the last 8 hex digits of the certificate's SHA-1: 32
 * bits, the same for ever, and the certificate is handed to anyone who asks at /auth-setup. The
 * iPhone is told the SSID and passphrase over iAP2 each session, so neither needs to be derivable.
 *
 * New installs are named "DIRECT-Binnacle-xxxx" (owner, 2 Dec 2026). An install set up by an
 * earlier build keeps "DIRECT-xcertplayxxxx", so its iPhone sees the network it already knows:
 * one with a passphrase saved (every wireless session since 0.9 saves one), or one that Android
 * has updated in place (covers a jump straight from a build before 0.9). The choice is saved the
 * first time; after that only the dash's Bluetooth name moves it, at a session start
 * ([carPlayAccessoryName]), so this reads the saved choice. Clearing the CarPlay app's data makes it again.
 */
internal fun wifiP2pCredentials(context: Context, certificate: ByteArray): WifiP2pCredentials =
    synchronized(WIFI_P2P_PREFS_LOCK) {
        val prefix = if (usesBinnacleNames(context)) WIFI_P2P_SSID_PREFIX else LEGACY_WIFI_P2P_SSID_PREFIX
        val prefs = context.applicationContext.getSharedPreferences(WIFI_P2P_PREFS, Context.MODE_PRIVATE)
        val savedPassphrase = prefs.getString(WIFI_P2P_PASSPHRASE_KEY, null)?.takeIf(::isValidWifiP2pPassphrase)
        val passphrase = savedPassphrase ?: randomWifiP2pPassphrase(SecureRandom()).also {
            prefs.edit().putString(WIFI_P2P_PASSPHRASE_KEY, it).commit()
        }
        mfiCertificateWifiP2pCredentials(certificate, prefix).copy(passphrase = passphrase)
    }

/**
 * The name the iPhone shows for this car under Settings > General > CarPlay (the iAP2
 * identification and AirPlay names): "Batmobile" on new installs, "xcertplay" on installs set up
 * by an earlier build, decided together with the Wi-Fi name by [usesBinnacleNames].
 */
fun carPlayAccessoryName(context: Context, followDash: Boolean = false): String =
    accessoryNameFor(usesBinnacleNames(context, followDash))

internal fun accessoryNameFor(binnacleNames: Boolean): String =
    if (binnacleNames) CARPLAY_ACCESSORY_NAME else LEGACY_CARPLAY_ACCESSORY_NAME

/**
 * Whether this install uses the Binnacle names (Wi-Fi Direct network and CarPlay car name).
 * Decided the first time it is asked (at the app's first start, CarPlaySession.init) and saved:
 * an install that already has a passphrase saved or that Android updated in place was set up by
 * an earlier build and keeps the xcertplay names its iPhone knows. Saved as the SSID prefix
 * (`ssid_prefix`). With [followDash] (only when a session's settings load, so the car name and the
 * Wi-Fi name of one session always match) it then follows the dash's Bluetooth name.
 */
internal fun usesBinnacleNames(context: Context, followDash: Boolean = false): Boolean = synchronized(WIFI_P2P_PREFS_LOCK) {
    val app = context.applicationContext
    val prefs = app.getSharedPreferences(WIFI_P2P_PREFS, Context.MODE_PRIVATE)
    val stored = prefs.getString(WIFI_P2P_SSID_PREFIX_KEY, null)
    val prefix = wifiP2pSsidPrefix(stored) {
        prefs.getString(WIFI_P2P_PASSPHRASE_KEY, null)?.let(::isValidWifiP2pPassphrase) == true ||
            wasUpdatedInPlace(app)
    }
    // the dash's "Name the dash Batmobile" (Binnacle's Unit setup) renames its Bluetooth between
    // "A007" and "Batmobile": follow it, so one switch moves an earlier install to the Binnacle names
    // and back (owner, 3 Dec)
    val followed = prefs.getBoolean(NAMES_FOLLOW_BLUETOOTH_KEY, false)
    val follow = if (followDash) namesFollowingBluetooth(prefix, followed, dashBluetoothName(app)) else null
    val newPrefix = follow?.first ?: prefix
    val edit = prefs.edit()
    var changed = false
    if (newPrefix != stored) { edit.putString(WIFI_P2P_SSID_PREFIX_KEY, newPrefix); changed = true }
    if (follow != null && follow.second != followed) { edit.putBoolean(NAMES_FOLLOW_BLUETOOTH_KEY, follow.second); changed = true }
    // apply(): may run on the main thread at first start; later reads in this process see it at once
    if (changed) edit.apply()
    newPrefix == WIFI_P2P_SSID_PREFIX
}

/**
 * Android Bluetooth's name, or null if it is off, can't be read or the Binnacle dash has never
 * linked up with this app (only its Unit setup sets these names; one a user typed by hand on a
 * unit without the dash is left alone). The dash installs as a head-unit package name this app
 * may not name, so it is known by its bind instead ([markDashLinked]).
 */
private fun dashBluetoothName(context: Context): String? = runCatching {
    val prefs = context.getSharedPreferences(WIFI_P2P_PREFS, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(DASH_LINKED_KEY, false)) return@runCatching null
    BluetoothAdapter.getDefaultAdapter()?.takeIf { it.isEnabled }?.name
}.getOrNull()

/**
 * Notes that the Binnacle dash has bound CarPlayEmbedService (signature-protected, so only an
 * app with this app's key can), so the names may follow its Bluetooth name from now on.
 */
fun markDashLinked(context: Context) {
    val prefs = context.applicationContext.getSharedPreferences(WIFI_P2P_PREFS, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(DASH_LINKED_KEY, false)) prefs.edit().putBoolean(DASH_LINKED_KEY, true).apply()
}

/**
 * The SSID prefix and "follows Bluetooth" flag to save when the dash's Bluetooth name says so, or
 * null for no change. "Batmobile" (or "CarPlay", its earlier name) moves the old names to the Binnacle ones;
 * "A007" (its factory name) moves back, but only names that were switched by following it, so a
 * new install keeps the Binnacle names. Any other name leaves things as they are.
 */
internal fun namesFollowingBluetooth(prefix: String, followed: Boolean, bluetoothName: String?): Pair<String, Boolean>? = when {
    // already the Binnacle names (a new install, or set before): nothing to follow or undo later
    bluetoothName == DASH_BLUETOOTH_NAME || bluetoothName == DASH_BLUETOOTH_OLD_NAME -> if (prefix == WIFI_P2P_SSID_PREFIX) null else WIFI_P2P_SSID_PREFIX to true
    bluetoothName == DASH_BLUETOOTH_FACTORY_NAME && followed -> LEGACY_WIFI_P2P_SSID_PREFIX to false
    else -> null
}

/** True when this app was installed by an earlier build and then updated, not freshly installed. */
private fun wasUpdatedInPlace(context: Context): Boolean = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    info.lastUpdateTime > info.firstInstallTime
}.getOrDefault(false)

/**
 * The SSID prefix to use: the one saved before if it is one of ours, otherwise the old xcertplay
 * name for an install set up by an earlier build, or the Binnacle name for a new one. Android only accepts a group name that starts with "DIRECT-" and two letters
 * or digits; both prefixes do.
 */
internal fun wifiP2pSsidPrefix(storedPrefix: String?, setUpByEarlierBuild: () -> Boolean): String = when {
    storedPrefix == LEGACY_WIFI_P2P_SSID_PREFIX || storedPrefix == WIFI_P2P_SSID_PREFIX -> storedPrefix
    setUpByEarlierBuild() -> LEGACY_WIFI_P2P_SSID_PREFIX
    else -> WIFI_P2P_SSID_PREFIX
}

/** [WIFI_P2P_PASSPHRASE_LENGTH] letters and digits (no look-alikes): about 117 bits. */
internal fun randomWifiP2pPassphrase(random: SecureRandom): String =
    buildString(WIFI_P2P_PASSPHRASE_LENGTH) {
        repeat(WIFI_P2P_PASSPHRASE_LENGTH) { append(PASSPHRASE_ALPHABET[random.nextInt(PASSPHRASE_ALPHABET.length)]) }
    }

internal fun isValidWifiP2pPassphrase(value: String): Boolean =
    value.length == WIFI_P2P_PASSPHRASE_LENGTH && value.all { it in PASSPHRASE_ALPHABET }

private val WIFI_P2P_PREFS_LOCK = Any()

/**
 * Creates a temporary 5 GHz Wi-Fi Direct group owner that can also be joined as a legacy AP.
 *
 * The group is deliberately not persistent. [close] removes it and releases the callback thread.
 */
class WifiP2pGroupManager(
    context: Context,
    private val networkName: String,
    private val passphrase: String,
) : WirelessHotspotManager {
    private val appContext = context.applicationContext
    private val p2pManager = appContext.getSystemService(WifiP2pManager::class.java)
        ?: throw IllegalStateException("WifiP2pManager is unavailable")
    private val stateLock = Object()

    private var channel: WifiP2pManager.Channel? = null
    private var callbackThread: HandlerThread? = null
    private var created = false
    private var closed = false
    private var startAttempt: StartAttempt? = null

    override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IOException("Wi-Fi P2P credentials require Android 10 (API 29) or newer")
        }
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "WifiP2pGroupManager.start must not run on the main thread"
        }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }

        val attempt = StartAttempt()
        synchronized(stateLock) {
            check(!closed) { "WifiP2pGroupManager is closed" }
            check(startAttempt == null && !created) {
                "A Wi-Fi P2P group is already starting or active"
            }
            startAttempt = attempt
        }

        val thread = HandlerThread("xcertplay-wifi-p2p").apply { start() }
        attempt.thread = thread
        val deadlineNanos = deadlineAfter(timeoutMillis)
        val credentials = WifiP2pCredentials(networkName, passphrase)

        try {
            val p2pChannel = p2pManager.initialize(
                appContext,
                thread.looper,
                createChannelListener(attempt),
            )
            attempt.channel = p2pChannel
            synchronized(stateLock) {
                ensureStartActiveLocked(attempt)
                channel = p2pChannel
                callbackThread = thread
            }

            // On a single-radio chip a group on another channel than the station link time-slices
            // the radio between the two, which stutters CarPlay audio and video. Share the
            // station's 5 GHz channel when there is one; fall back to any 5 GHz channel.
            var stationFrequencyMHz = connectedStation5GhzFrequency()
            var config = groupConfig(credentials, stationFrequencyMHz)

            var busyRetries = 0
            while (true) {
                ensureStartActive(attempt)
                p2pManager.createGroup(p2pChannel, config, createActionListener(attempt))
                try {
                    awaitGroupCreated(attempt, deadlineNanos, timeoutMillis)
                    break
                } catch (rejected: P2pCreateRejected) {
                    if (stationFrequencyMHz != null && rejected.reason != WifiP2pManager.BUSY) {
                        Log.w(TAG, "Wi-Fi P2P group refused at ${stationFrequencyMHz}MHz; using any 5 GHz channel")
                        stationFrequencyMHz = null
                        config = groupConfig(credentials, null)
                        synchronized(stateLock) { attempt.failure = null }
                        continue
                    }
                    // Only an explicit BUSY rejection permits another request; a timeout may
                    // still create a group, so it is never retried.
                    if (!P2pCreateRetry.shouldRetry(rejected.reason, busyRetries)) throw rejected
                    // The radio is still releasing a previous hotspot or group. A group left behind
                    // by an earlier run that was killed or reinstalled keeps the radio busy until it
                    // is removed (otherwise only a Wi-Fi off/on clears it), so remove it once.
                    if (busyRetries == 0) {
                        Log.w(TAG, "Wi-Fi P2P busy; removing any leftover group before retrying")
                        removeGroupBlocking(p2pChannel)
                    }
                    busyRetries++
                    val delayMillis = P2pCreateRetry.busyDelayMillis(busyRetries)
                    Log.w(TAG, "Wi-Fi P2P busy; retry $busyRetries in ${delayMillis}ms")
                    synchronized(stateLock) {
                        attempt.failure = null
                        // wait(0) would block forever, so an exhausted deadline fails instead.
                        val waitNanos = minOf(delayMillis * NANOS_PER_MILLISECOND, remainingNanos(deadlineNanos))
                        if (waitNanos <= 0) throw rejected
                        waitNanos(waitNanos)
                        ensureStartActiveLocked(attempt)
                    }
                }
            }

            val group = awaitUsableGroup(
                attempt = attempt,
                channel = p2pChannel,
                credentials = credentials,
                deadlineNanos = deadlineNanos,
                timeoutMillis = timeoutMillis,
            )
            synchronized(stateLock) {
                ensureStartActiveLocked(attempt)
                created = true
                startAttempt = null
            }
            return group
        } catch (failure: Exception) {
            cleanupFailedStart(attempt)
            throw failure
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun groupConfig(credentials: WifiP2pCredentials, frequencyMHz: Int?): WifiP2pConfig {
        val builder = WifiP2pConfig.Builder()
            .setNetworkName(credentials.ssid)
            .setPassphrase(credentials.passphrase)
        if (frequencyMHz != null) {
            builder.setGroupOperatingFrequency(frequencyMHz)
        } else {
            builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
        }
        val config = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            config.groupOwnerIntent = WifiP2pConfig.GROUP_OWNER_INTENT_MAX
        }
        return config
    }

    @Suppress("DEPRECATION")
    private fun connectedStation5GhzFrequency(): Int? = try {
        val info = appContext.getSystemService(WifiManager::class.java)?.connectionInfo
        if (info == null || info.networkId == -1) null else info.frequency.takeIf { sharableStationFrequency(it) }
    } catch (failure: RuntimeException) {
        Log.w(TAG, "Could not read the Wi-Fi station frequency", failure)
        null
    }

    override fun close() {
        val attempt: StartAttempt?
        val activeChannel: WifiP2pManager.Channel?
        val activeThread: HandlerThread?
        val removeGroup: Boolean
        synchronized(stateLock) {
            if (closed) return
            closed = true
            attempt = startAttempt
            attempt?.stopped = true
            stateLock.notifyAll()
            activeChannel = channel ?: attempt?.channel
            activeThread = callbackThread ?: attempt?.thread
            removeGroup = created || attempt?.createSucceeded == true
            channel = null
            callbackThread = null
            startAttempt = null
        }

        if (removeGroup && activeChannel != null) {
            removeGroupBlocking(activeChannel)
        }
        activeThread?.quitSafely()
    }

    private fun createChannelListener(
        attempt: StartAttempt,
    ): WifiP2pManager.ChannelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            failAttempt(attempt, IOException("Wi-Fi P2P channel disconnected"))
        }
    }

    private fun createActionListener(
        attempt: StartAttempt,
    ): WifiP2pManager.ActionListener = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {
            val activeChannel = attempt.channel
            val removeDetachedGroup = synchronized(stateLock) {
                attempt.createSucceeded = true
                created = true
                if (startAttempt === attempt && !attempt.stopped && !closed) {
                    stateLock.notifyAll()
                    false
                } else {
                    true
                }
            }
            if (removeDetachedGroup && activeChannel != null) {
                removeGroup(activeChannel, waitForCallback = false)
            }
        }

        override fun onFailure(reason: Int) {
            failAttempt(
                attempt,
                P2pCreateRejected(reason, "Wi-Fi P2P createGroup failed: ${failureReason(reason)}"),
            )
        }
    }

    private fun failAttempt(attempt: StartAttempt, failure: IOException) {
        synchronized(stateLock) {
            if (startAttempt === attempt && !attempt.stopped && !closed) {
                if (attempt.failure == null) attempt.failure = failure
                stateLock.notifyAll()
            }
        }
    }

    private fun awaitGroupCreated(
        attempt: StartAttempt,
        deadlineNanos: Long,
        timeoutMillis: Long,
    ) {
        synchronized(stateLock) {
            while (true) {
                ensureStartActiveLocked(attempt)
                attempt.failure?.let { throw it }
                if (attempt.createSucceeded) return

                val remainingNanos = remainingNanos(deadlineNanos)
                if (remainingNanos <= 0) {
                    throw IOException(
                        "Timed out after ${timeoutMillis}ms waiting for Wi-Fi P2P group creation",
                    )
                }
                waitNanos(remainingNanos)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun awaitUsableGroup(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        credentials: WifiP2pCredentials,
        deadlineNanos: Long,
        timeoutMillis: Long,
    ): WirelessHotspotInfo {
        var lastReason = "group information was not available"
        while (true) {
            ensureStartActive(attempt)
            val remainingNanos = remainingNanos(deadlineNanos)
            if (remainingNanos <= 0) {
                throw IOException(
                    "Timed out after ${timeoutMillis}ms waiting for a usable Wi-Fi P2P group: " +
                        lastReason,
                )
            }

            val group = requestGroupInfo(
                attempt = attempt,
                channel = channel,
                timeoutNanos = minOf(remainingNanos, REQUEST_POLL_NANOS),
            )
            if (group == null) continue
            if (!group.isGroupOwner) {
                throw IOException("Wi-Fi P2P device became a group client instead of owner")
            }

            val networkName = group.networkName?.takeIf { it.isNotBlank() }
            val passphrase = group.passphrase?.takeIf { it.isNotBlank() }
                ?: credentials.passphrase
            val interfaceName = group.getInterface()?.takeIf { it.isNotBlank() }
            val frequencyMHz = group.frequency
            val channelNumber = wifiFrequencyMhzToChannel(frequencyMHz)
            if (
                networkName == null ||
                interfaceName == null ||
                frequencyMHz <= 0 ||
                channelNumber == null
            ) {
                lastReason = "networkName=$networkName interface=$interfaceName " +
                    "frequencyMHz=$frequencyMHz"
                continue
            }
            if (!is5Ghz(frequencyMHz)) {
                throw IOException(
                    "Wi-Fi P2P created the group at ${frequencyMHz}MHz instead of 5 GHz",
                )
            }

            val hostAddress = interfaceAddress(interfaceName)
                ?: requestConnectionAddress(
                    attempt = attempt,
                    channel = channel,
                    timeoutNanos = minOf(remainingNanos(deadlineNanos), REQUEST_POLL_NANOS),
                )
            if (hostAddress == null) {
                lastReason = "interface $interfaceName has no usable IPv6 or IPv4 address"
                continue
            }

            return WirelessHotspotInfo(
                ssid = networkName,
                passphrase = passphrase,
                security = groupSecurity(group),
                channel = channelNumber,
                frequencyMHz = frequencyMHz,
                bssid = interfaceHardwareAddress(interfaceName)
                    ?: group.owner?.deviceAddress?.takeIf { it.isNotBlank() },
                interfaceName = interfaceName,
                hostAddress = hostAddress,
                bandLabel = "5 GHz",
                backend = WirelessHotspotBackend.WIFI_P2P,
            )
        }
    }

    private fun requestGroupInfo(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        timeoutNanos: Long,
    ): WifiP2pGroup? {
        val result = AtomicReference<WifiP2pGroup?>()
        val latch = CountDownLatch(1)
        p2pManager.requestGroupInfo(channel) {
            result.set(it)
            latch.countDown()
        }
        if (!await(latch, timeoutNanos)) return null
        ensureStartActive(attempt)
        return result.get()
    }

    private fun requestConnectionAddress(
        attempt: StartAttempt,
        channel: WifiP2pManager.Channel,
        timeoutNanos: Long,
    ): InetAddress? {
        val result = AtomicReference<WifiP2pInfo?>()
        val latch = CountDownLatch(1)
        p2pManager.requestConnectionInfo(channel) {
            result.set(it)
            latch.countDown()
        }
        if (!await(latch, timeoutNanos)) return null
        ensureStartActive(attempt)
        val info = result.get() ?: return null
        if (!info.groupFormed) return null
        return info.groupOwnerAddress?.takeUnless(InetAddress::isAnyLocalAddress)
    }

    private fun await(latch: CountDownLatch, timeoutNanos: Long): Boolean = try {
        val waitNanos = timeoutNanos.coerceAtLeast(1L)
        latch.await(waitNanos, TimeUnit.NANOSECONDS)
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("Interrupted while waiting for Wi-Fi P2P", interrupted)
    }

    private fun interfaceAddress(interfaceName: String): InetAddress? {
        val networkInterface = networkInterface(interfaceName) ?: return null
        var ipv4: InetAddress? = null
        for (address in Collections.list(networkInterface.inetAddresses)) {
            if (address is Inet6Address && address.isLinkLocalAddress) {
                if (address.scopeId == networkInterface.index) return address
                try {
                    return Inet6Address.getByAddress(null, address.address, networkInterface)
                } catch (_: UnknownHostException) {
                    continue
                }
            }
            if (address is Inet4Address && !address.isLoopbackAddress && ipv4 == null) {
                ipv4 = address
            }
        }
        return ipv4
    }

    private fun interfaceHardwareAddress(interfaceName: String): String? =
        networkInterface(interfaceName)
            ?.hardwareAddress
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun networkInterface(interfaceName: String): NetworkInterface? = try {
        NetworkInterface.getByName(interfaceName)
    } catch (_: SocketException) {
        null
    }

    private fun groupSecurity(group: WifiP2pGroup): Iap2WirelessSecurity {
        if (Build.VERSION.SDK_INT < 36) return Iap2WirelessSecurity.WPA_WPA2
        return when (group.securityType) {
            WifiP2pGroup.SECURITY_TYPE_WPA2_PSK -> Iap2WirelessSecurity.WPA_WPA2
            WifiP2pGroup.SECURITY_TYPE_WPA3_COMPATIBILITY ->
                Iap2WirelessSecurity.WPA3_TRANSITION
            WifiP2pGroup.SECURITY_TYPE_WPA3_SAE -> Iap2WirelessSecurity.WPA3_ONLY
            // Vendor frameworks can leave the type unset (-1) even after a successful
            // createGroup. Groups created here always use a WPA2-PSK passphrase, so an
            // unreported type must not fail the start and tear the group down.
            else -> {
                Log.w(
                    TAG,
                    "Unreported Wi-Fi P2P security type ${group.securityType}, assuming WPA2-PSK",
                )
                Iap2WirelessSecurity.WPA_WPA2
            }
        }
    }

    private fun ensureStartActive(attempt: StartAttempt) {
        synchronized(stateLock) {
            ensureStartActiveLocked(attempt)
        }
    }

    private fun ensureStartActiveLocked(attempt: StartAttempt) {
        if (closed) throw IOException("WifiP2pGroupManager closed while starting")
        if (startAttempt !== attempt) throw IOException("Wi-Fi P2P startup was cancelled")
        if (attempt.stopped) throw IOException("Wi-Fi P2P group stopped before startup completed")
    }

    private fun cleanupFailedStart(attempt: StartAttempt) {
        val failedChannel: WifiP2pManager.Channel?
        val failedThread: HandlerThread?
        val removeGroup: Boolean
        synchronized(stateLock) {
            if (startAttempt === attempt) startAttempt = null
            attempt.stopped = true
            stateLock.notifyAll()
            failedChannel = attempt.channel
            failedThread = attempt.thread
            removeGroup = attempt.createSucceeded
            if (channel === failedChannel) channel = null
            if (callbackThread === failedThread) callbackThread = null
        }
        if (removeGroup && failedChannel != null) {
            removeGroupBlocking(failedChannel)
        }
        failedThread?.quitSafely()
    }

    private fun removeGroupBlocking(channel: WifiP2pManager.Channel) {
        removeGroup(channel, waitForCallback = true)
    }

    private fun removeGroup(channel: WifiP2pManager.Channel, waitForCallback: Boolean) {
        val latch = CountDownLatch(1)
        try {
            p2pManager.removeGroup(
                channel,
                object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        latch.countDown()
                    }

                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "Wi-Fi P2P removeGroup failed: ${failureReason(reason)}")
                        latch.countDown()
                    }
                },
            )
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Wi-Fi P2P removeGroup could not be issued", failure)
            latch.countDown()
        }
        if (!waitForCallback) return
        try {
            latch.await(REMOVE_GROUP_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun waitNanos(nanos: Long) {
        val millis = nanos / NANOS_PER_MILLISECOND
        val remainder = (nanos % NANOS_PER_MILLISECOND).toInt()
        try {
            stateLock.wait(millis, remainder)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while waiting for Wi-Fi P2P", interrupted)
        }
    }

    private fun deadlineAfter(timeoutMillis: Long): Long {
        val now = System.nanoTime()
        val delta = timeoutMillis * NANOS_PER_MILLISECOND
        return if (Long.MAX_VALUE - now < delta) Long.MAX_VALUE else now + delta
    }

    private fun remainingNanos(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)

    private fun failureReason(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi P2P is unsupported"
        WifiP2pManager.BUSY -> "Wi-Fi P2P is busy"
        WifiP2pManager.ERROR -> "generic error"
        WifiP2pManager.NO_PERMISSION -> "permission denied"
        else -> "reason $reason"
    }

    private fun is5Ghz(frequencyMHz: Int): Boolean = frequencyMHz in 5150..5895

    /**
     * A 5 GHz station channel the group may share. DFS channels (5260-5720 MHz) need radar
     * clearance before a group owner may start there: the request can be accepted and then never
     * form, which only fails at the start-up timeout. Use any 5 GHz channel instead.
     */
    private fun sharableStationFrequency(frequencyMHz: Int): Boolean =
        is5Ghz(frequencyMHz) && frequencyMHz !in DFS_FREQUENCIES_MHZ

    private class StartAttempt {
        var channel: WifiP2pManager.Channel? = null
        var thread: HandlerThread? = null
        var createSucceeded = false
        var failure: IOException? = null
        var stopped = false
    }

    /** createGroup's onFailure, with the WifiP2pManager reason so BUSY can be retried. */
    private class P2pCreateRejected(val reason: Int, message: String) : IOException(message)

    private companion object {
        const val TAG = "xcertplay-usb"
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val REMOVE_GROUP_TIMEOUT_MILLIS = 2_000L
        val REQUEST_POLL_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(500)
        val DFS_FREQUENCIES_MHZ = 5260..5720
    }
}

/** New installs (owner, 2 Dec 2026). */
internal const val WIFI_P2P_SSID_PREFIX = "DIRECT-Binnacle-"
/** Installs set up before 1.4.17 keep this one, so their iPhones still know the network. */
internal const val LEGACY_WIFI_P2P_SSID_PREFIX = "DIRECT-xcertplay"
internal const val CARPLAY_ACCESSORY_NAME = "Batmobile"
/** The dash's Android Bluetooth names that Binnacle's Unit setup switches between (BluetoothName). */
internal const val DASH_BLUETOOTH_NAME = "Batmobile"
/** What Unit setup named it before Batmobile; followed the same way. */
internal const val DASH_BLUETOOTH_OLD_NAME = "CarPlay"
internal const val DASH_BLUETOOTH_FACTORY_NAME = "A007"
internal const val NAMES_FOLLOW_BLUETOOTH_KEY = "names_follow_bluetooth"
private const val DASH_LINKED_KEY = "dash_linked"
internal const val LEGACY_CARPLAY_ACCESSORY_NAME = "xcertplay"
private const val MFI_CERTIFICATE_SSID_SUFFIX_LENGTH = 4
private const val MFI_CERTIFICATE_PASSPHRASE_LENGTH = 8
private const val HEX_DIGITS = "0123456789abcdef"
private const val WIFI_P2P_PREFS = "xcertplay_wifi_p2p"
private const val WIFI_P2P_PASSPHRASE_KEY = "passphrase"
private const val WIFI_P2P_SSID_PREFIX_KEY = "ssid_prefix"
private const val WIFI_P2P_PASSPHRASE_LENGTH = 20
private const val PASSPHRASE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

/**
 * Right after a LocalOnlyHotspot or another group is stopped, createGroup is rejected with BUSY while
 * the radio releases it. That rejection is retried a few times on growing delays within the startup
 * deadline; any other rejection fails at once, as before.
 */
internal object P2pCreateRetry {
    const val MAX_BUSY_RETRIES = 4
    private const val BUSY_RETRY_STEP_MILLIS = 500L

    fun shouldRetry(reason: Int, busyRetries: Int): Boolean =
        reason == WifiP2pManager.BUSY && busyRetries < MAX_BUSY_RETRIES

    /** 0.5 s, 1 s, 1.5 s, 2 s: enough for a hotspot or leftover group to release the radio. */
    fun busyDelayMillis(retry: Int): Long = BUSY_RETRY_STEP_MILLIS * retry
}
