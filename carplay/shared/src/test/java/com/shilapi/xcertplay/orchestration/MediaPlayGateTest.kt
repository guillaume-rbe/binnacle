package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.iap2.message.Iap2MediaRemoteCommand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlayGateTest {
    @Test
    fun playOnlyWhileCarPlayIsUpAndTheScreenIsOn() {
        assertTrue(MediaPlayGate.allows(Iap2MediaRemoteCommand.PLAY, carPlayUp = true, screenOn = true))
        assertFalse(MediaPlayGate.allows(Iap2MediaRemoteCommand.PLAY, carPlayUp = false, screenOn = true))
        assertFalse(MediaPlayGate.allows(Iap2MediaRemoteCommand.PLAY, carPlayUp = true, screenOn = false))
        assertFalse(MediaPlayGate.allows(Iap2MediaRemoteCommand.PLAY, carPlayUp = false, screenOn = false))
    }

    @Test
    fun otherKeysAlwaysGoThrough() {
        for (command in listOf(Iap2MediaRemoteCommand.PAUSE, Iap2MediaRemoteCommand.NEXT, Iap2MediaRemoteCommand.PREVIOUS)) {
            assertTrue(MediaPlayGate.allows(command, carPlayUp = false, screenOn = false))
        }
    }
}
