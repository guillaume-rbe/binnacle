package com.shilapi.xcertplay.simulation

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import com.shilapi.xcertplay.media.BluetoothCallRoute
import com.shilapi.xcertplay.orchestration.HeadUnitCallState
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A phone call on the owner's A007 (Android 10, calling account off, "Tell the head unit about
 * calls" off), played through the shipped code: only Android's Bluetooth is simulated. The first
 * case is the dash as it is today; the others are the dash with the Bluetooth overlay and the car
 * connected as hands-free.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CallToCarTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val log = mutableListOf<String>()
    private lateinit var calls: HeadUnitCallState

    private fun phone(inCall: Boolean) = calls.onModesChanged(
        mapOf("appStates" to listOf(mapOf("appStateID" to 2L, "entity" to if (inCall) 1L else 0L))),
    )

    private fun car(handsFree: Boolean) {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(adapter).setProfileConnectionState(
            BluetoothProfile.HEADSET,
            if (handsFree) BluetoothProfile.STATE_CONNECTED else BluetoothProfile.STATE_DISCONNECTED,
        )
    }

    private fun link(state: Int) {
        app.sendBroadcast(Intent(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED).putExtra(BluetoothProfile.EXTRA_STATE, state))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun callOnSentToCanApp() = shadowOf(app as android.app.Application).broadcastIntents
        .any { it.getStringExtra("status") == "PHONE_CALL_ON" }

    @Suppress("DEPRECATION")
    private fun scoOn() = audio.isBluetoothScoOn

    @Before
    fun dash() {
        shadowOf(audio).setIsBluetoothScoAvailableOffCall(true)
        calls = HeadUnitCallState(app, tellCallOn = false) { log += it }
    }

    @After
    fun hangUp() {
        calls.end()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun todayWithoutTheOverlayTheCallStaysOnTheDash() {
        car(handsFree = false)
        phone(inCall = true)
        assertFalse(BluetoothCallRoute.active)
        assertFalse(scoOn())
        assertFalse(callOnSentToCanApp())
    }

    @Test
    fun withTheCarConnectedTheCallAndItsMicrophoneGoToTheCar() {
        car(handsFree = true)
        phone(inCall = true)
        assertTrue("SCO asked for", scoOn())
        assertFalse("not before the link is really up", BluetoothCallRoute.active)
        link(BluetoothHeadset.STATE_AUDIO_CONNECTING)
        link(BluetoothHeadset.STATE_AUDIO_CONNECTED)
        // MicrophoneUplink skips the dash's own echo suppressor, gain and AGC on exactly this flag
        assertTrue(BluetoothCallRoute.active)
        assertTrue(log.toString(), "call to car: audio over Bluetooth hands-free" in log)
        assertFalse("the call mode that mutes the car is never sent", callOnSentToCanApp())

        phone(inCall = false)
        assertFalse(BluetoothCallRoute.active)
        assertFalse(scoOn())
    }

    @Test
    fun aSecondCallWorksLikeTheFirst() {
        car(handsFree = true)
        repeat(2) {
            phone(inCall = true)
            link(BluetoothHeadset.STATE_AUDIO_CONNECTED)
            assertTrue(BluetoothCallRoute.active)
            phone(inCall = false)
            link(BluetoothHeadset.STATE_AUDIO_DISCONNECTED)
            assertFalse(BluetoothCallRoute.active)
        }
    }

    @Test
    fun aCarThatNeverOpensItsLinkGivesTheCallBackToTheDash() {
        car(handsFree = true)
        phone(inCall = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        assertFalse(BluetoothCallRoute.active)
        assertFalse(scoOn())
        assertEquals(1, log.count { "did not connect" in it })
        assertFalse(callOnSentToCanApp())
    }

    @Test
    fun aLinkLostMidCallGivesTheCallBackToTheDash() {
        car(handsFree = true)
        phone(inCall = true)
        link(BluetoothHeadset.STATE_AUDIO_CONNECTED)
        link(BluetoothHeadset.STATE_AUDIO_DISCONNECTED)
        assertFalse(BluetoothCallRoute.active)
        assertFalse(scoOn())
        assertFalse(callOnSentToCanApp())
    }
}
