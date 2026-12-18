package com.shilapi.xcertplay.telecom

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** Telecom's view of one CarPlay call; the call itself runs on the iPhone. */
internal class CarPlayConnection(
    /** The iPhone's call id; a call dialled on the car gets it once the iPhone reports the call. */
    var callUuid: String,
    private val control: () -> CarPlayTelecom.CallControl?,
    /** An incoming call (Telecom's incoming connection): it never goes into dialling. */
    incoming: Boolean = false,
) : Connection() {
    private var ended = false
    /** The call is incoming or rang on the car: it never goes (back) to dialling. */
    private var rang = incoming
    /** The car answered: a late ringing report from the phone mustn't take Telecom back to ringing. */
    private var answered = false

    /** The car hung up; a car-dialled call the iPhone only reports later is dropped again then. */
    @Volatile
    var endRequested = false
        private set

    init {
        // VoIP audio mode: Telecom uses communication mode, which the CarPlay call audio expects.
        audioModeIsVoip = true
        connectionCapabilities = CAPABILITY_MUTE
    }

    fun update(state: CarPlayCallState) {
        if (ended) return
        setAddress(
            Uri.fromParts(PhoneAccount.SCHEME_TEL, state.remoteId.ifEmpty { state.displayName }, null),
            TelecomManager.PRESENTATION_ALLOWED,
        )
        if (state.displayName.isNotEmpty()) {
            setCallerDisplayName(state.displayName, TelecomManager.PRESENTATION_ALLOWED)
        }
        when (state.status) {
            // Only before the car answers or the call goes further: setRinging() again would take
            // Telecom's answered call back to ringing, and ringing -> active sets off the screen-off.
            CarPlayCallState.STATUS_RINGING -> if (!answered && this.state <= STATE_RINGING) {
                rang = true
                setRinging()
            }
            // An answered call is briefly "connecting" on the iPhone. Telecom must not see it as
            // dialling: this firmware's Telecom (Unisoc InCallScreenOffControllerEx) turns the
            // screen off 5 s after a call goes active from dialling, ringing or held, but not
            // from answered (owner's car, 19 Dec: the screen went dark 5 s into an answered call).
            CarPlayCallState.STATUS_SENDING, CarPlayCallState.STATUS_CONNECTING -> if (!rang) setDialing()
            CarPlayCallState.STATUS_ACTIVE -> {
                val wasActive = this.state == STATE_ACTIVE
                setActive()
                if (!wasActive) CallScreenWake.callWentActive()
            }
            CarPlayCallState.STATUS_HELD -> setOnHold()
        }
    }

    /** The call is still up on the car (not ended). */
    val isUp: Boolean get() = !ended

    /** The call ended on the phone side. */
    fun endFromPhone() {
        if (ended) return
        ended = true
        setDisconnected(DisconnectCause(DisconnectCause.REMOTE))
        destroy()
    }

    override fun onAnswer() {
        answered = true
        CarPlayTelecom.logLine("carplay calls: answer from car")
        if (!CarPlayTelecom.keyReaches(callUuid, answer = true)) {
            CarPlayTelecom.logLine("carplay calls: call already connected; answer not sent (it would hang up)")
            return
        }
        control()?.accept(callUuid)
    }

    override fun onAnswer(videoState: Int) = onAnswer()

    override fun onReject() = endFromCar("reject")

    override fun onDisconnect() = endFromCar("hang up")

    override fun onAbort() = endFromCar("abort")

    override fun onPlayDtmfTone(c: Char) {
        CarPlayTelecom.logLine("carplay calls: keypad key from car")   // never the digit: PINs
        control()?.sendDtmf(callUuid, c)
    }

    /**
     * The call stays up on the car until the phone reports it ended, so a hang-up the phone
     * ignores doesn't leave the call running on the head unit's speaker. If the phone hasn't
     * ended it after [END_WAIT_MILLIS], Telecom's side is ended anyway.
     */
    private fun endFromCar(reason: String) {
        CarPlayTelecom.logLine("carplay calls: $reason from car")
        endRequested = true
        if (CarPlayTelecom.keyReaches(callUuid, answer = false)) {
            control()?.end(callUuid)
        } else {
            CarPlayTelecom.logLine("carplay calls: held call; hang-up not sent (it would end the other call)")
        }
        handler.postDelayed({
            if (ended) return@postDelayed
            CarPlayTelecom.logLine("carplay calls: phone kept the call after $reason; ending it on the car")
            ended = true
            setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
            destroy()
            CarPlayTelecom.forget(this)
            CarPlayTelecom.forgetPending(this)
        }, END_WAIT_MILLIS)
    }

    private companion object {
        const val END_WAIT_MILLIS = 5_000L
        val handler = Handler(Looper.getMainLooper())
    }
}

/** Bound by Telecom for calls of the CarPlay phone account ([CarPlayTelecom]). */
class CarPlayConnectionService : ConnectionService() {
    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest,
    ): Connection = CarPlayTelecom.createConnection(request.extras?.getString(CarPlayTelecom.EXTRA_CALL_UUID), outgoing = false)

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest,
    ): Connection = CarPlayTelecom.createConnection(
        request.extras?.getString(CarPlayTelecom.EXTRA_CALL_UUID),
        outgoing = true,
        // a call dialled on the car (no CarPlay call behind it yet) carries only the number
        dialledNumber = request.address?.takeIf { it.scheme == PhoneAccount.SCHEME_TEL }?.schemeSpecificPart,
    )

    // Telecom refused the call (for example another call in the way): the call goes on on the
    // iPhone, so its audio falls back to the plain Bluetooth link instead of waiting for Telecom.
    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest,
    ) = CarPlayTelecom.creationFailed(request.extras?.getString(CarPlayTelecom.EXTRA_CALL_UUID), outgoing = false)

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest,
    ) = CarPlayTelecom.creationFailed(request.extras?.getString(CarPlayTelecom.EXTRA_CALL_UUID), outgoing = true)
}
