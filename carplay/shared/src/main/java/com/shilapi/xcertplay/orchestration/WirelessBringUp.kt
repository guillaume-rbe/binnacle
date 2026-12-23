package com.shilapi.xcertplay.orchestration

/**
 * The two waits of a wireless bring-up that must not cost the hotspot (fork guillaume-rbe). A failed
 * bring-up tears the hotspot down and builds it again after a pause, so problems that pass by
 * themselves within seconds are waited out here instead, with the hotspot still up.
 */
internal object WirelessBringUp {
    /** The car's sleep turns Android Bluetooth off; at a wake it is back within seconds. */
    const val BLUETOOTH_WAIT_MILLIS = 15_000L
    private const val BLUETOOTH_STEP_MILLIS = 250L
    /** The iPhone often misses the first Bluetooth call and answers the next one. */
    const val CALL_ROUNDS = 2
    const val CALL_PAUSE_MILLIS = 1_000L

    /** True once Bluetooth is on; false if it stays off for [BLUETOOTH_WAIT_MILLIS] or on [cancelled]. */
    fun awaitBluetooth(
        isOn: () -> Boolean,
        cancelled: () -> Boolean,
        now: () -> Long,
        sleep: (Long) -> Unit,
    ): Boolean {
        val deadline = now() + BLUETOOTH_WAIT_MILLIS
        while (!isOn()) {
            if (cancelled() || now() >= deadline) return false
            sleep(BLUETOOTH_STEP_MILLIS)
        }
        return true
    }

    /** [call]'s result, trying [CALL_ROUNDS] times; the last failure is thrown, at once if [cancelled]. */
    fun <T> callIphone(cancelled: () -> Boolean, sleep: (Long) -> Unit, call: () -> T): T {
        repeat(CALL_ROUNDS - 1) {
            try {
                return call()
            } catch (error: Exception) {
                if (error is InterruptedException || cancelled()) throw error
            }
            sleep(CALL_PAUSE_MILLIS)
        }
        return call()
    }
}
