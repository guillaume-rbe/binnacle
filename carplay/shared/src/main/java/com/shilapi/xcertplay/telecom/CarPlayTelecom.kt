package com.shilapi.xcertplay.telecom

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.shilapi.xcertplay.media.BluetoothCallRoute

/**
 * Mirrors CarPlay phone calls into Android Telecom as calls of our own phone account, so a car
 * connected to this head unit's Bluetooth as a hands-free device sees a real call: caller name and
 * number on its screen, and its answer, hang-up and keypad buttons come back to us
 * ([CarPlayConnection]) and go on to the iPhone as CarPlay telephony keys ([CallControl]).
 *
 * The account must be enabled once (Settings > Calling accounts, or
 * `adb shell telecom set-phone-account-enabled <component> carplay 0`); until then nothing is
 * mirrored and calls fall back to a plain Bluetooth audio link. A call is mirrored only when a car
 * is connected as hands-free as it starts: with nowhere to route it but the speaker, the car gets
 * nothing from it (9 Dec). This unit's Telecom also turns the screen off 5 s after a call goes
 * active, whatever the route ([CallScreenWake], 19 Dec).
 */
internal object CarPlayTelecom {
    interface CallControl {
        fun accept(callUuid: String)
        fun end(callUuid: String)
        fun sendDtmf(callUuid: String, tone: Char)
        /** Ask the iPhone to call [number] (dialled on the car); false if there is no link. */
        fun dial(number: String): Boolean
    }

    const val ACCOUNT_ID = "carplay"
    internal const val EXTRA_CALL_UUID = "com.shilapi.xcertplay.CALL_UUID"

    private const val STATE_SETTLE_MILLIS = 300L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var control: CallControl? = null
    private var log: (String) -> Unit = {}
    private val calls = HashMap<String, CarPlayCallState>()
    private val connections = HashMap<String, CarPlayConnection>()
    private val requested = HashSet<String>()
    /** Calls Telecom couldn't take; their audio falls back to the plain link. */
    private val refused = HashSet<String>()
    /** Refused calls that started with no hands-free car connected (see [onCallState]). */
    private val withoutCar = HashSet<String>()
    /** A call dialled on the car, waiting for the iPhone's first call state to adopt it. */
    private var pendingDial: CarPlayConnection? = null
    private const val PENDING_KEY = "car-dialled"
    private const val DIAL_WAIT_MILLIS = 15_000L
    private val dialTimeout = Runnable { dialTimedOut() }

    @Synchronized
    fun attach(context: Context, control: CallControl, log: (String) -> Unit) {
        appContext = context.applicationContext
        this.control = control
        this.log = log
        CallScreenWake.attach(context)
        try {
            telecom()?.registerPhoneAccount(
                PhoneAccount.builder(handle(context), "CarPlay")
                    .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
                    .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_TEL))
                    // Communication (VoIP) mode from the start: a dialling call otherwise gets the
                    // modem call mode first, and on a Unisoc unit (2 Nov) the audio HAL then left
                    // the car's Bluetooth audio path off, so the car got no sound.
                    .setExtras(Bundle().apply { putBoolean(PhoneAccount.EXTRA_ALWAYS_USE_VOIP_AUDIO_MODE, true) })
                    .build(),
            )
            log("carplay calls: phone account registered, enabled=${enabled()}")
        } catch (error: RuntimeException) {
            log("carplay calls: phone account not registered: ${error.message}")
        }
    }

    /** The calls the phone has reported and not yet ended. */
    @Synchronized
    fun callIds(): Set<String> = calls.keys.toSet()

    /**
     * The phone said it had no call while [ids] were shown, and still hasn't ended them: end those
     * as if their end update had come. A call reported or dialled since is left alone. True if any.
     */
    @Synchronized
    fun endStuck(ids: Set<String>): Boolean {
        val stuck = calls.values.filter { it.callUuid in ids }
        stuck.forEach { onCallState(it.copy(status = CarPlayCallState.STATUS_DISCONNECTED)) }
        return stuck.isNotEmpty()
    }

    /**
     * The call keys carry no call UUID (the iPhone ignores iAP2 call control during CarPlay): they
     * act on the phone's current call. False when a key meant for [callUuid] would hit another call
     * instead (audit T3): answering a call already connected would hang it up, and ending a held
     * call would drop the active or ringing one. An unknown call (car-dialled, not reported yet)
     * keeps the old behaviour.
     */
    @Synchronized
    internal fun keyReaches(callUuid: String, answer: Boolean): Boolean {
        val target = calls[callUuid] ?: return true
        if (answer) return target.status != CarPlayCallState.STATUS_ACTIVE
        if (target.status != CarPlayCallState.STATUS_HELD) return true
        return calls.values.none {
            it.callUuid != callUuid &&
                (it.status == CarPlayCallState.STATUS_ACTIVE || it.status == CarPlayCallState.STATUS_RINGING)
        }
    }

    /** The session ended: no call can still be running. */
    @Synchronized
    fun endAll() {
        pendingDial?.endFromPhone()
        pendingDial = null
        handler.removeCallbacks(dialTimeout)
        connections.values.toList().forEach { it.endFromPhone() }
        connections.clear()
        calls.clear()
        requested.clear()
        refused.clear()
        withoutCar.clear()
    }

    @Synchronized
    fun detach(control: CallControl) {
        if (this.control !== control) return
        endAll()
        this.control = null
        CallScreenWake.detach()
    }

    /**
     * Answer Telecom's ringing call, for a call the iPhone already answered: Telecom then takes it
     * ringing -> answered -> active, which this firmware doesn't turn the screen off for
     * ([CallScreenWake]). Needs ANSWER_PHONE_CALLS (the same permission group as CALL_PHONE);
     * false without it, or while another call is up: our calls can't be held in Telecom, so
     * answering a waiting call there would hang up the other one.
     */
    internal fun answerRinging(ringing: CarPlayConnection): Boolean {
        val context = appContext ?: return false
        if (context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return false
        synchronized(this) {
            if (pendingDial != null || connections.values.any { it !== ringing && it.isUp }) return false
        }
        // a call of the unit's own (its SIM) holds call mode; ours use communication mode. Not
        // covered: a SIM call ringing at the same moment (Telecom answers its own pick of the
        // ringing calls, and without READ_PHONE_STATE we can't see whose). The dash's own in-call
        // screen is off with CarPlay calls, so SIM calls there are unanswerable anyway.
        if (context.getSystemService(AudioManager::class.java)?.mode == AudioManager.MODE_IN_CALL) return false
        return try {
            @Suppress("DEPRECATION")
            telecom()?.acceptRingingCall()
            log("carplay calls: answered on the iPhone; answering it in Telecom too")
            true
        } catch (error: RuntimeException) {
            log("carplay calls: could not answer in Telecom: ${error.message}")
            false
        }
    }

    /** A mirrored call is up in Telecom (active, held or otherwise not ended). */
    @Synchronized
    fun hasCall(): Boolean = connections.values.any { it.isUp }

    /** The calling account is enabled: calls that start with a hands-free car connected are mirrored into Telecom. */
    @Synchronized
    fun enabled(): Boolean = try {
        val context = appContext ?: return false
        telecom()?.getPhoneAccount(handle(context))?.isEnabled == true
    } catch (error: RuntimeException) {
        false
    }

    /** True when a call is (being) mirrored into Telecom, which then owns the call's audio link. */
    @Synchronized
    fun ownsCallAudio(): Boolean = calls.keys.any { it !in refused } && enabled()

    /** True while the phone reports any call, mirrored into Telecom or not. */
    @Synchronized
    fun phoneHasCall(): Boolean = calls.isNotEmpty() && enabled()

    @Synchronized
    fun onCallState(state: CarPlayCallState) {
        val context = appContext ?: return
        if (state.ended) {
            calls.remove(state.callUuid)
            requested.remove(state.callUuid)
            refused.remove(state.callUuid)
            withoutCar.remove(state.callUuid)
            connections.remove(state.callUuid)?.endFromPhone()
            return
        }
        calls[state.callUuid] = state
        connections[state.callUuid]?.let {
            it.update(state)
            return
        }
        // the iPhone's first state of a call dialled on the car: that call already has its connection
        val dialled = pendingDial
        if (dialled != null && state.direction == CarPlayCallState.DIRECTION_OUTGOING && state.callUuid !in requested) {
            pendingDial = null
            handler.removeCallbacks(dialTimeout)
            dialled.callUuid = state.callUuid
            connections[state.callUuid] = dialled
            requested += state.callUuid
            dialled.update(if (state.remoteId.isEmpty()) state.copy(status = CarPlayCallState.STATUS_CONNECTING) else state)
            log("carplay calls: car-dialled call placed by the iPhone")
            if (dialled.endRequested) {
                // the car hung up before the iPhone reported the call: that first drop had no call
                // to act on, so drop it again now that there is one
                log("carplay calls: car had already hung up; ending it on the phone")
                control?.end(state.callUuid)
            }
            return
        }
        if (state.callUuid in requested || state.callUuid in refused || !enabled()) return
        // Without a car on this unit's hands-free link a Telecom call gives the car nothing (no call
        // screen, no audio link), only this firmware's screen-off 5 s after the call goes active
        // (InCallScreenOffControllerEx, [CallScreenWake]; owner's car, 9 Dec: the Tesla was on the
        // iPhone's own Bluetooth). Refused for the whole call, like a call Telecom turned
        // down, and so is any call that comes in while one like it is still on: a car that connects
        // meanwhile doesn't get a late Telecom call opening a link the other call isn't on. (Such a
        // call stays on the head unit's own audio: the route only starts as a call begins.)
        if (withoutCar.isNotEmpty() || !BluetoothCallRoute.handsFreeCarConnected()) {
            withoutCar += state.callUuid
            refuse(state.callUuid, "call not mirrored: no car connected for calls (or no Bluetooth access)")
            return
        }
        if (state.direction == CarPlayCallState.DIRECTION_OUTGOING &&
            context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED
        ) {
            refuse(state.callUuid, "outgoing call not mirrored, no call permission")
            return
        }
        // The first update of a call placed on the phone has no number yet, and the car keeps
        // the first one it is given; wait a moment for it (it follows within about a second).
        if (state.remoteId.isEmpty() && state.status == CarPlayCallState.STATUS_SENDING) return
        requested += state.callUuid
        val extras = Bundle().apply { putString(EXTRA_CALL_UUID, state.callUuid) }
        try {
            if (state.direction == CarPlayCallState.DIRECTION_OUTGOING) {
                telecom()?.placeCall(
                    address(state),
                    Bundle().apply {
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle(context))
                        putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, extras)
                    },
                )
            } else {
                telecom()?.addNewIncomingCall(
                    handle(context),
                    extras.apply { putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, address(state)) },
                )
            }
            log("carplay calls: added ${directionName(state)} call status=${state.status}")
        } catch (error: RuntimeException) {
            requested -= state.callUuid
            refuse(state.callUuid, "could not add call: ${error.message}")
        }
    }

    /** Telecom couldn't create the connection for a call we added. */
    @Synchronized
    internal fun creationFailed(callUuid: String?, outgoing: Boolean) {
        val uuid = callUuid ?: calls.values.singleOrNull {
            it.callUuid !in connections && it.callUuid in requested &&
                (it.direction == CarPlayCallState.DIRECTION_OUTGOING) == outgoing
        }?.callUuid
        if (uuid == null || uuid !in calls || uuid in connections) return
        refuse(uuid, "Telecom refused the ${if (outgoing) "outgoing" else "incoming"} call")
    }

    /** Listener for Telecom giving up a call's audio (the route then opens the link itself). */
    @Volatile
    var onAudioOwnershipLost: (() -> Unit)? = null

    private fun refuse(callUuid: String, reason: String) {
        refused += callUuid
        log("carplay calls: $reason")
        // Outside this object's lock: the route takes its own lock and then reads ownership.
        onAudioOwnershipLost?.let { handler.post(it) }
    }

    /** Telecom asked for the connection of a call we added. */
    @Synchronized
    internal fun createConnection(callUuid: String?, outgoing: Boolean, dialledNumber: String? = null): Connection {
        // Extras should carry the call UUID; only without one, take the single call of that
        // direction we asked Telecom for and that has no connection yet. Any other UUID-less
        // outgoing request was dialled on the car. A UUID that is gone ended before Telecom asked.
        val state = if (callUuid != null) {
            calls[callUuid]
        } else {
            calls.values.singleOrNull {
                it.callUuid !in connections && it.callUuid in requested &&
                    (it.direction == CarPlayCallState.DIRECTION_OUTGOING) == outgoing
            }
        }
        if (state == null && callUuid == null && !dialledNumber.isNullOrBlank()) return dialFromCar(dialledNumber)
        if (state == null) {
            log("carplay calls: call $callUuid already ended")
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.REMOTE))
        }
        return CarPlayConnection(state.callUuid, ::controlFor, incoming = !outgoing).also {
            // Telecom puts a new outgoing call into DIALING after this returns, overriding an
            // ACTIVE set here (2 Nov: the car then kept it as dialling and its keypad stayed
            // off). Start it dialling and apply the real state once Telecom has it.
            val outgoing = state.direction == CarPlayCallState.DIRECTION_OUTGOING
            it.update(if (outgoing) state.copy(status = CarPlayCallState.STATUS_CONNECTING) else state)
            connections[state.callUuid] = it
            if (outgoing) handler.postDelayed({ refresh(state.callUuid) }, STATE_SETTLE_MILLIS)
        }
    }

    /** A number dialled on the car (Telecom's outgoing call for our account): the iPhone places it. */
    private fun dialFromCar(number: String): Connection {
        if (pendingDial != null || control?.dial(number) != true) {
            log("carplay calls: car-dialled call refused (no CarPlay link, or one already dialling)")
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.ERROR))
        }
        return CarPlayConnection(PENDING_KEY, ::controlFor).also {
            it.setAddress(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null), TelecomManager.PRESENTATION_ALLOWED)
            it.setDialing()
            pendingDial = it
            handler.postDelayed(dialTimeout, DIAL_WAIT_MILLIS)
            log("carplay calls: call dialled on the car, asking the iPhone")
        }
    }

    @Synchronized
    private fun dialTimedOut() {
        val dialled = pendingDial ?: return
        pendingDial = null
        log("carplay calls: the iPhone didn't place the car-dialled call")
        dialled.endFromPhone()
    }

    @Synchronized
    internal fun forgetPending(connection: CarPlayConnection) {
        if (pendingDial === connection) {
            pendingDial = null
            handler.removeCallbacks(dialTimeout)
        }
    }

    @Synchronized
    private fun refresh(callUuid: String) {
        val state = calls[callUuid] ?: return
        connections[callUuid]?.update(state)
    }

    /**
     * The car ended its side of a call the phone kept. The phone's call is no longer mirrored, so
     * Telecom no longer owns its audio: it falls back to the plain link like a refused call.
     */
    @Synchronized
    internal fun forget(connection: CarPlayConnection) {
        if (connections[connection.callUuid] !== connection) return
        connections.remove(connection.callUuid)
        if (connection.callUuid in calls) refuse(connection.callUuid, "call no longer mirrored on the car")
    }

    @Synchronized
    private fun controlFor(): CallControl? = control

    internal fun logLine(message: String) = log(message)

    private fun address(state: CarPlayCallState): Uri =
        Uri.fromParts(PhoneAccount.SCHEME_TEL, state.remoteId.ifEmpty { state.displayName }, null)

    private fun directionName(state: CarPlayCallState) =
        if (state.direction == CarPlayCallState.DIRECTION_OUTGOING) "outgoing" else "incoming"

    private fun telecom(): TelecomManager? = appContext?.getSystemService(TelecomManager::class.java)

    fun handle(context: Context) = PhoneAccountHandle(
        ComponentName(context, CarPlayConnectionService::class.java),
        ACCOUNT_ID,
    )
}
