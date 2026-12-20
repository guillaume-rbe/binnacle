package com.shilapi.xcertplay.media

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.SystemClock

/**
 * Keeps CarPlay music off the head unit's own speaker while the car's Bluetooth audio is still
 * connecting. When the car wakes, the dash and CarPlay are often back a few seconds before the car
 * has connected to the dash as a Bluetooth audio device; music that starts in that gap plays from
 * the dash speaker and then jumps to the car (owner, 5 Nov).
 *
 * So when music starts while it doesn't go to Bluetooth, and the dash is paired with one car audio
 * device (Bluetooth class audio/video, as the Tesla is), music is dropped until the car link is
 * there. It used to give up after 20 s and play on the dash, but in a car the dash speaker can't be
 * heard: on 5 Dec the car's link didn't come back after a sleep and the music went silently to the
 * dash. Now it holds until the link is back (meanwhile [CarBluetoothRetry] asks Bluetooth to
 * reconnect), music stops, or the session ends, with a reminder in the log every [REMIND_MS]. A
 * dash with no paired car audio device, or more than one, never holds; calls and Siri are never held.
 */
internal object CarAudioGate {
    private const val REMIND_MS = 60_000L
    private const val CHECK_EVERY_MS = 250L

    @Volatile private var held = false
    @Volatile private var heldSince = 0L
    @Volatile private var reminded = 0L
    @Volatile private var lastCheck = 0L
    @Volatile private var lastHolding = false
    private var appContext: Context? = null
    /** The session's file log (from the music start), so hold and release lines are kept with it. */
    @Volatile private var fileLog: (String) -> Unit = {}
    private val lock = Any()

    /** Music is starting (a new media stream): hold it if the car's audio isn't connected yet. */
    fun onMusicStart(context: Context, log: (String) -> Unit) {
        val app = context.applicationContext
        synchronized(lock) {
            appContext = app
            fileLog = log
            if (CarLinkVolume.musicGoesToBluetooth(app) || !carPaired()) {
                release()
                return
            }
            heldSince = SystemClock.elapsedRealtime()
            reminded = heldSince
            lastCheck = 0L
            lastHolding = true
            held = true
            log("music held until the car's Bluetooth audio connects")
            CarBluetoothRetry.start(app, log)
        }
    }

    /** The music renderer or the session closed: nothing is held any more. */
    fun reset() {
        synchronized(lock) { release() }
    }

    /** True while music should be dropped. Cheap enough for every audio buffer. */
    fun holding(logcat: (String) -> Unit): Boolean {
        if (!held) return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastCheck < CHECK_EVERY_MS) return lastHolding
        synchronized(lock) {
            if (!held) return false
            lastCheck = now
            val app = appContext ?: return false
            val log: (String) -> Unit = { logcat(it); fileLog(it) }
            val why = when {
                CarLinkVolume.musicGoesToBluetooth(app) ->
                    "car Bluetooth audio connected after ${(now - heldSince) / 1000} s; music released"
                !carPaired() -> "no longer paired with one car; playing on this unit"
                else -> null
            }
            if (why != null) {
                log(why)
                release()
                return false
            }
            if (now - reminded >= REMIND_MS) {
                reminded = now
                log("music still held: car Bluetooth audio not connected for ${(now - heldSince) / 1000} s")
            }
            lastHolding = true
            return true
        }
    }

    private fun release() {
        if (held) CarBluetoothRetry.stop()
        held = false
        lastHolding = false
    }

    /** Last answer read with Bluetooth on (for this process): the paired list reads empty while it is off. */
    @Volatile private var carSeen = false

    /**
     * Paired with one car? With Bluetooth off (the car asleep, or Bluetooth still coming back at a
     * wake) the paired list reads empty, which says nothing, so the last answer read with it on counts.
     */
    private fun carPaired(): Boolean {
        if (bluetoothOn()) carSeen = pairedCar() != null
        return carSeen
    }

    private fun bluetoothOn(): Boolean =
        runCatching { BluetoothAdapter.getDefaultAdapter()?.state == BluetoothAdapter.STATE_ON }.getOrDefault(false)

    /** The one paired car audio device, or null with none or several. Shared with [CarBluetoothRetry]. */
    @Suppress("MissingPermission")
    fun pairedCar(): BluetoothDevice? = runCatching {
        BluetoothAdapter.getDefaultAdapter()?.bondedDevices.orEmpty()
            .filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
            .singleOrNull()
    }.getOrNull()
}
