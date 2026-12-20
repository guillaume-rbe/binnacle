package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.iap2.message.Iap2MediaRemoteCommand

/**
 * Which media keys from the head unit may reach the iPhone over iAP2's HID media remote.
 *
 * Play goes through only while a CarPlay (AirPlay) session is up and the screen is on. Without
 * that, the iPhone has nowhere to send the sound but its own speaker. On 11 Dec 2026 the car went
 * to sleep a minute after the owner walked away. xcertplay had reconnected to the iPhone over
 * Bluetooth only, and a play key that reached the dash then started music in his pocket.
 * Pause, next and previous are passed on as before.
 *
 * Checked when the key comes in and again just before it is sent. Keys sent inside the AirPlay
 * session (`CarPlayController.sendMedia`) don't come through here: they need CarPlay up anyway,
 * and come only from a CarPlay view that is shown and has focus.
 */
internal object MediaPlayGate {
    fun allows(command: Iap2MediaRemoteCommand, carPlayUp: Boolean, screenOn: Boolean): Boolean =
        command != Iap2MediaRemoteCommand.PLAY || (carPlayUp && screenOn)
}
