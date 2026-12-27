package com.shilapi.xcertplay.network

import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiP2pPassphraseTest {
    @Test fun randomPassphraseIsLongAndValid() {
        val passphrase = randomWifiP2pPassphrase(SecureRandom())
        assertEquals(20, passphrase.length)
        assertTrue(isValidWifiP2pPassphrase(passphrase))
    }

    @Test fun passphrasesDiffer() {
        val random = SecureRandom()
        assertNotEquals(randomWifiP2pPassphrase(random), randomWifiP2pPassphrase(random))
    }

    @Test fun oldDerivedPassphraseIsNotKept() {
        // the old 8-hex-digit passphrase from a previous build is replaced, not reused
        val old = mfiCertificateWifiP2pCredentials(byteArrayOf(1, 2, 3)).passphrase
        assertEquals(8, old.length)
        assertFalse(isValidWifiP2pPassphrase(old))
    }

    @Test fun ssidStillComesFromTheCertificate() {
        val a = mfiCertificateWifiP2pCredentials(byteArrayOf(1, 2, 3)).ssid
        assertEquals(a, mfiCertificateWifiP2pCredentials(byteArrayOf(1, 2, 3)).ssid)
        assertTrue(a.startsWith("DIRECT-xcertplay"))
    }

    @Test fun newInstallGetsBinnacleName() {
        assertEquals("DIRECT-Binnacle-", wifiP2pSsidPrefix(null) { false })
        val ssid = mfiCertificateWifiP2pCredentials(byteArrayOf(1, 2, 3), WIFI_P2P_SSID_PREFIX).ssid
        assertTrue(ssid.matches(Regex("DIRECT-Binnacle-[0-9a-f]{4}")))
        assertEquals(
            mfiCertificateWifiP2pCredentials(byteArrayOf(1, 2, 3)).ssid.takeLast(4),
            ssid.takeLast(4),
        )
    }

    @Test fun existingInstallKeepsXcertplayName() {
        assertEquals("DIRECT-xcertplay", wifiP2pSsidPrefix(null) { true })
    }

    @Test fun savedChoiceNeverChanges() {
        assertEquals("DIRECT-xcertplay", wifiP2pSsidPrefix("DIRECT-xcertplay") { false })
        assertEquals("DIRECT-Binnacle-", wifiP2pSsidPrefix("DIRECT-Binnacle-") { true })
        assertEquals("DIRECT-Binnacle-", wifiP2pSsidPrefix("something else") { false })
    }

    @Test fun namesAreValidWifiDirectGroupNames() {
        for (prefix in listOf(WIFI_P2P_SSID_PREFIX, LEGACY_WIFI_P2P_SSID_PREFIX)) {
            val ssid = mfiCertificateWifiP2pCredentials(byteArrayOf(9), prefix).ssid
            assertTrue(ssid, ssid.matches(Regex("DIRECT-[A-Za-z0-9]{2}.*")))
            assertTrue(ssid, ssid.toByteArray().size <= 32)
        }
    }

    @Test fun carPlayNameFollowsTheWifiChoice() {
        assertEquals("Batmobile", accessoryNameFor(binnacleNames = true))
        assertEquals("xcertplay", accessoryNameFor(binnacleNames = false))
    }

    @Test fun earlierBuildCheckSkippedOnceSaved() {
        // the saved choice wins without asking the package manager again
        assertEquals("DIRECT-Binnacle-", wifiP2pSsidPrefix("DIRECT-Binnacle-") { error("not asked") })
    }

    @Test
    fun namesFollowTheDashBluetoothName() {
        // an existing install moves to the Binnacle names once the dash's Bluetooth is "CarPlay"
        assertEquals("DIRECT-Binnacle-" to true, namesFollowingBluetooth("DIRECT-xcertplay", false, "CarPlay"))
        assertEquals("DIRECT-Binnacle-" to true, namesFollowingBluetooth("DIRECT-xcertplay", false, "Batmobile"))
        // and back once it is "A007" again
        assertEquals("DIRECT-xcertplay" to false, namesFollowingBluetooth("DIRECT-Binnacle-", true, "A007"))
        // a new install (Binnacle names, not from following) keeps them with the factory name
        assertEquals(null, namesFollowingBluetooth("DIRECT-Binnacle-", false, "A007"))
        // already following: nothing to save
        assertEquals(null, namesFollowingBluetooth("DIRECT-Binnacle-", true, "CarPlay"))
        // already Binnacle (a new install): left alone, so going back to "A007" keeps them too
        assertEquals(null, namesFollowingBluetooth("DIRECT-Binnacle-", false, "CarPlay"))
        // Bluetooth off, or a name the owner chose: no change
        assertEquals(null, namesFollowingBluetooth("DIRECT-xcertplay", false, null))
        assertEquals(null, namesFollowingBluetooth("DIRECT-xcertplay", true, "My dash"))
    }
}
