package com.shilapi.xcertplay.telecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock

/**
 * Turns the screen back on when this firmware's Telecom turns it off for a CarPlay call.
 *
 * On a unit without a proximity sensor, Unisoc's Telecom (`InCallScreenOffControllerEx`, carrier
 * config `screen_off_in_active_call_state_bool`) calls `PowerManager.goToSleep` 5 s after a call
 * goes active from dialling, ringing or held, whatever the audio route. No wake lock blocks
 * that, and on a head unit nothing wakes the screen again until the car sleeps and wakes (owner's
 * car, 9 and 19 Dec). [CarPlayConnection] avoids it for calls answered on the car; a call dialled
 * (on the car or the iPhone), answered on the iPhone or taken off hold still goes through it.
 *
 * So: when the screen goes off within [WINDOW_MILLIS] of a mirrored call going active, with a
 * mirrored call still up, one short screen wake lock with ACQUIRE_CAUSES_WAKEUP turns it on again.
 * A partial wake lock over that window makes sure the unit is awake to hear the screen-off. A
 * screen-off at any other time (the car sleeping, the screen timing out) is left alone.
 */
internal object CallScreenWake {
    /** Telecom's own delay is 5 s; the screen-off broadcast follows within about half a second. */
    private const val WINDOW_MILLIS = 8_000L
    /** Telecom's screen-off comes 5 s after its state change: an earlier screen-off is something else (the car sleeping). */
    private const val EARLIEST_MILLIS = 4_000L
    private const val HOLD_MILLIS = 1_000L

    @Volatile
    private var appContext: Context? = null
    private var receiver: BroadcastReceiver? = null
    /** elapsedRealtime of each recent change that can set off the screen-off (two can overlap). */
    private val changes = ArrayList<Long>()

    @Synchronized
    fun attach(context: Context) {
        if (receiver != null) return
        val app = context.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = onScreenOff()
        }
        try {
            app.registerReceiver(r, IntentFilter(Intent.ACTION_SCREEN_OFF))
            appContext = app
            receiver = r
        } catch (error: RuntimeException) {
            CarPlayTelecom.logLine("carplay calls: screen watch not started: ${error.message}")
        }
    }

    @Synchronized
    fun detach() {
        val r = receiver ?: return
        try {
            appContext?.unregisterReceiver(r)
        } catch (_: RuntimeException) {
        }
        receiver = null
        appContext = null
        changes.clear()
    }

    /**
     * A mirrored call just went active in Telecom (or a waiting call ended beside another): the
     * firmware's screen-off, if this change sets it off, comes 5 s from now.
     */
    @Synchronized
    fun callWentActive() {
        val now = SystemClock.elapsedRealtime()
        changes.removeAll { now - it > WINDOW_MILLIS }
        changes += now
        try {
            appContext?.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xcertplay:call-screen-watch")
                ?.acquire(WINDOW_MILLIS)
        } catch (error: RuntimeException) {
            CarPlayTelecom.logLine("carplay calls: no wake lock for the screen watch: ${error.message}")
        }
    }

    private fun onScreenOff() {
        val now = SystemClock.elapsedRealtime()
        val since = synchronized(this) {
            val match = changes.firstOrNull { now - it in EARLIEST_MILLIS..WINDOW_MILLIS } ?: return
            changes.remove(match)
            now - match
        }
        if (!CarPlayTelecom.hasCall()) return
        val power = appContext?.getSystemService(PowerManager::class.java) ?: return
        try {
            @Suppress("DEPRECATION")
            power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "xcertplay:call-screen",
            ).acquire(HOLD_MILLIS)
            CarPlayTelecom.logLine("carplay calls: screen turned off ${since / 1000.0} s after the call went active; turned it back on")
        } catch (error: RuntimeException) {
            CarPlayTelecom.logLine("carplay calls: could not turn the screen back on: ${error.message}")
        }
    }
}
