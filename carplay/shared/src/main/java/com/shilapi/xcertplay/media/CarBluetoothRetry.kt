package com.shilapi.xcertplay.media

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Asks the dash's Bluetooth to reconnect to the car while CarPlay music is held for the car's
 * audio ([CarAudioGate]). After the car sleeps it turns the dash's Bluetooth off; on the wake,
 * Android tries the car once and, if neither phone audio nor music connects, never again
 * (5 Dec: music went silently to the dash until the owner switched the car's input).
 *
 * So while music is held, every [TRY_EVERY_MS] for at most [TRIES] tries (about 2 min; it stops
 * early once music goes to Bluetooth, music stops or the session ends), it asks for the phone
 * audio (HFP) and music (A2DP) links to the one paired car audio device: the same connect Android
 * itself makes at each wake. Nothing else: no pairing, priority change, or Bluetooth restart, and
 * nothing reaches the car beyond the ordinary Bluetooth connect request (owner OK 5 Dec).
 * BluetoothHeadset/BluetoothA2dp.connect are hidden API (greylist on the dash's Android 10, guarded
 * by BLUETOOTH_ADMIN), so they are called by reflection; check_carplay.sh pins this file to those
 * two lookups.
 */
internal object CarBluetoothRetry {
    private const val TRY_EVERY_MS = 10_000L
    private const val TRIES = 12

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var log: (String) -> Unit = {}
    private var running = false
    private var tries = 0
    private var headset: BluetoothHeadset? = null
    private var a2dp: BluetoothA2dp? = null

    /** Music is held for the car's audio: start asking for the car link (no-op if already asking). */
    fun start(context: Context, log: (String) -> Unit) {
        val app = context.applicationContext
        main.post {
            if (running) return@post
            appContext = app
            this.log = { android.util.Log.i("xcertplay-usb", it); log(it) }
            running = true
            tries = 0
            openProxies(app)
            main.postDelayed(attempt, TRY_EVERY_MS)   // Android's own wake connect gets the first go
        }
    }

    /** The car link is back, or music is no longer held. */
    fun stop() {
        main.post { finish(null) }
    }

    private val attempt: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val app = appContext ?: return finish(null)
            if (CarLinkVolume.musicGoesToBluetooth(app)) return finish(null)   // CarAudioGate logs the release
            tries++                                   // counted with Bluetooth off too, so it always ends
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null && adapter.state == BluetoothAdapter.STATE_ON) {
                val car = CarAudioGate.pairedCar() ?: return finish("no single paired car; not asking")
                log("asking Bluetooth to connect to the car (try $tries of $TRIES)")
                connect(headset, car)
                connect(a2dp, car)
            }
            if (tries >= TRIES) return finish("car Bluetooth audio still not connected; stopped asking")
            main.postDelayed(this, TRY_EVERY_MS)
        }
    }

    private fun finish(why: String?) {
        main.removeCallbacks(attempt)
        if (!running) return
        running = false
        why?.let(log)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        headset?.let { adapter?.closeProfileProxy(BluetoothProfile.HEADSET, it) }
        a2dp?.let { adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) }
        headset = null
        a2dp = null
    }

    private fun openProxies(app: Context) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (!running) {
                    adapter.closeProfileProxy(profile, proxy)
                    return
                }
                when (proxy) {
                    is BluetoothHeadset -> headset = proxy
                    is BluetoothA2dp -> a2dp = proxy
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile == BluetoothProfile.HEADSET) headset = null
                if (profile == BluetoothProfile.A2DP) a2dp = null
            }
        }
        runCatching {
            adapter.getProfileProxy(app, listener, BluetoothProfile.HEADSET)
            adapter.getProfileProxy(app, listener, BluetoothProfile.A2DP)
        }
    }

    @Suppress("MissingPermission")
    private fun connect(proxy: BluetoothProfile?, car: BluetoothDevice) {
        proxy ?: return
        try {
            if (proxy.getConnectionState(car) != BluetoothProfile.STATE_DISCONNECTED) return
            proxy.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(proxy, car)
        } catch (error: ReflectiveOperationException) {
            log("Bluetooth connect not available: ${error.javaClass.simpleName}")
        } catch (error: RuntimeException) {
            log("Bluetooth connect failed: ${error.javaClass.simpleName}")
        }
    }
}
