package com.phonepvr.friends.data.incall

import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import com.phonepvr.friends.domain.incall.CallBuzz
import com.phonepvr.friends.domain.incall.CallBuzzTracker
import com.phonepvr.friends.domain.incall.CallObservation
import com.phonepvr.friends.domain.incall.CallPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class CallSimpleState {
    NEW,
    RINGING,
    DIALING,
    CONNECTING,
    ACTIVE,
    HOLDING,
    DISCONNECTED,
}

enum class CallDirection { INCOMING, OUTGOING }

enum class CallAudioRoute { EARPIECE, SPEAKER, BLUETOOTH, WIRED_HEADSET }

data class CallSnapshot(
    val callId: String,
    val state: CallSimpleState,
    val direction: CallDirection,
    val number: String,
    val callerDisplayName: String?,
    /** Wall-clock ms when the call first reached ACTIVE — drives the timer. */
    val connectTimeMillis: Long?,
    val isVideo: Boolean,
    /** True iff the platform reports CAPABILITY_HOLD for this Call. */
    val canHold: Boolean = false,
    /**
     * True when this call can be merged into a conference — either it has
     * conferenceable peers, or it's a conference that supports merging its
     * legs together (CAPABILITY_MERGE_CONFERENCE).
     */
    val canMerge: Boolean = false,
    /** True iff this Call is itself a conference (PROPERTY_CONFERENCE). */
    val isConference: Boolean = false,
    /** Number of legs in this conference, 0 for a normal call. */
    val childCount: Int = 0,
    /** True when this call is a leg inside a conference (has a parent). */
    val hasParent: Boolean = false,
    /**
     * An outgoing call another app started on a dual-SIM phone set to "ask every
     * time": Android waits for the phone app to say which SIM to use
     * (Call.STATE_SELECT_PHONE_ACCOUNT, shown as [CallSimpleState.NEW]).
     */
    val needsSimChoice: Boolean = false,
)

data class AudioSnapshot(
    val isMuted: Boolean,
    val route: CallAudioRoute,
    val availableRoutes: Set<CallAudioRoute>,
)

/**
 * Process singleton that bridges the [android.telecom.InCallService] and
 * the Compose in-call UI. The service writes here when calls are added /
 * change state / receive an audio update; the Activity reads via StateFlow
 * and calls back here to drive mute / speaker / accept / reject / end /
 * hold / swap.
 *
 * Multi-call awareness: holds a list of live [android.telecom.Call]s, each
 * paired with its derived [CallSnapshot]. [CallLineup] decides which one the
 * UI foregrounds: usually the ACTIVE one, but a second call ringing during
 * another (call waiting) takes over so it can be answered. The "held"
 * snapshot is the other call when there are two and one is on hold, so the
 * in-call UI can render the swap surface.
 */
@Singleton
class CallSession @Inject constructor() {

    private data class TrackedCall(
        val call: Call,
        val snapshot: CallSnapshot,
    )

    @Volatile
    private var calls: List<TrackedCall> = emptyList()

    @Volatile
    private var service: InCallService? = null

    private val _snapshot = MutableStateFlow<CallSnapshot?>(null)
    val snapshot: StateFlow<CallSnapshot?> = _snapshot.asStateFlow()

    private val _heldSnapshot = MutableStateFlow<CallSnapshot?>(null)
    /** The non-primary call, when there are two and one is HOLDING. */
    val heldSnapshot: StateFlow<CallSnapshot?> = _heldSnapshot.asStateFlow()

    private val _callWaiting = MutableStateFlow<CallWaiting?>(null)
    /**
     * Call waiting: the call the user is talking on while [snapshot] rings.
     * Null otherwise. See [CallLineup.waiting].
     */
    val callWaiting: StateFlow<CallWaiting?> = _callWaiting.asStateFlow()

    private val _ringAlert = MutableStateFlow(RingAlert.NONE)
    /** Ringtone, call-waiting beep, or nothing. See [CallLineup.alert]. */
    val ringAlert: StateFlow<RingAlert> = _ringAlert.asStateFlow()

    /**
     * "End & answer": the waiting call to answer once the call being ended
     * has gone. Answering before the old call is gone would make Telecom hold
     * it instead, so — like the stock dialer — we wait for the disconnect.
     */
    @Volatile
    private var answerAfterEnding: Pair<Call, Call>? = null

    private val _audio = MutableStateFlow(
        AudioSnapshot(
            isMuted = false,
            route = CallAudioRoute.EARPIECE,
            availableRoutes = setOf(CallAudioRoute.EARPIECE),
        ),
    )
    val audio: StateFlow<AudioSnapshot> = _audio.asStateFlow()

    private val buzzTracker = CallBuzzTracker()

    /**
     * Told about "connected" and "call ended" moments for the optional
     * vibrations (issue #85), whatever the settings say: the listener checks
     * them. Called synchronously from the state update rather than through a
     * flow, because the last call's end arrives just before Telecom unbinds
     * the service, and a coroutine resumed later could miss it.
     */
    @Volatile
    var buzzListener: ((CallBuzz) -> Unit)? = null

    // --- Wiring from the InCallService ---

    fun attachService(svc: InCallService) {
        service = svc
    }

    fun detachService(svc: InCallService) {
        if (service === svc) service = null
    }

    @Synchronized
    fun attachCall(call: Call) {
        if (calls.none { it.call === call }) {
            calls = calls + TrackedCall(call, call.toSnapshot())
        }
        recomputeSnapshots()
    }

    @Synchronized
    fun detachCall(call: Call) {
        calls = calls.filter { it.call !== call }
        recomputeSnapshots()
    }

    @Synchronized
    fun publishSnapshot() {
        // Re-derive every tracked call's snapshot from its live Call object.
        calls = calls.map { tc -> TrackedCall(tc.call, tc.call.toSnapshot()) }
        recomputeSnapshots()
    }

    fun publishAudio(state: CallAudioState) {
        _audio.value = state.toSnapshot()
    }

    private fun recomputeSnapshots() {
        val lineup = CallLineup.of(calls.map { it.snapshot })
        _snapshot.value = lineup.primary
        _heldSnapshot.value = lineup.held
        _callWaiting.value = lineup.waiting
        _ringAlert.value = lineup.alert
        buzzTracker.observe(calls.map { it.snapshot.toObservation(buzzId(it.call)) })
            .forEach { buzz -> buzzListener?.invoke(buzz) }
        answerOncePreviousCallEnds()
    }

    /**
     * Records that the app itself is ending [call], so its end doesn't buzz:
     * you pressed the button, you know. A conference takes its legs with it.
     */
    private fun markEndedLocally(call: Call) {
        (listOf(call) + call.children).forEach { buzzTracker.markEndedLocally(buzzId(it)) }
    }

    // Keyed on the Call object alone: unlike CallSnapshot.callId it can't
    // change mid-call (if the handle were updated), which would read as the
    // call ending and buzz by mistake.
    private fun buzzId(call: Call): String = System.identityHashCode(call).toString()

    // --- UI actions ---

    /**
     * Answers the ringing call. During call waiting this is "Hold & answer":
     * Telecom puts the call in progress on hold itself when another is
     * answered.
     */
    fun accept() {
        ringingCall()?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
    }

    /**
     * The incoming notification's single Answer button. It does what the call
     * screen would offer: "Hold & answer" when the call in progress can be
     * held, otherwise "End & answer" — never leave two calls fighting over
     * the line.
     */
    fun answerFromNotification() {
        val waiting = _callWaiting.value
        if (waiting != null && !waiting.canHoldAndAnswer) endOngoingAndAnswer() else accept()
    }

    /**
     * Call waiting's "End & answer": hangs up the call in progress, then
     * answers the waiting one as soon as the first has disconnected.
     */
    @Synchronized
    fun endOngoingAndAnswer() {
        val ongoingId = _callWaiting.value?.ongoing?.callId ?: return accept()
        val ongoing = calls.firstOrNull { it.snapshot.callId == ongoingId }?.call ?: return accept()
        val waiting = ringingCall() ?: return
        answerAfterEnding = ongoing to waiting
        markEndedLocally(ongoing)
        ongoing.disconnect()
    }

    private fun answerOncePreviousCallEnds() {
        val (ending, waiting) = answerAfterEnding ?: return
        val endingTracked = calls.firstOrNull { it.call === ending }
        val endingGone = endingTracked == null ||
            endingTracked.snapshot.state == CallSimpleState.DISCONNECTED
        if (!endingGone) return
        answerAfterEnding = null
        // The waiting caller may have hung up meanwhile.
        val stillRinging = calls.any {
            it.call === waiting && it.snapshot.state == CallSimpleState.RINGING
        }
        if (stillRinging) waiting.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
    }

    fun reject() {
        val call = ringingCall() ?: return
        markEndedLocally(call)
        call.reject(false, null)
    }

    /**
     * Rejects the call and asks Telecom to send [message] back as an SMS
     * (the "can't talk right now" quick replies). The telephony layer
     * delivers the text; Bondwidth itself never touches the network.
     *
     * Returns false when there was no ringing call to reject (it ended, or
     * the call [callId] is no longer ringing), so nothing was sent.
     */
    fun rejectWithMessage(message: String, callId: String? = null): Boolean {
        // With a callId, only that call: a reply typed for one caller must
        // never go to a different call that happens to be ringing now.
        val call = if (callId == null) {
            ringingCall()
        } else {
            calls.firstOrNull {
                it.snapshot.callId == callId && it.snapshot.state == CallSimpleState.RINGING
            }?.call
        } ?: return false
        markEndedLocally(call)
        call.reject(true, message)
        return true
    }

    fun end() {
        val call = primaryCall() ?: return
        markEndedLocally(call)
        call.disconnect()
    }

    /** Answers Android's "which SIM?" for the call waiting on it ([CallSnapshot.needsSimChoice]). */
    fun selectSim(account: android.telecom.PhoneAccountHandle) {
        @Suppress("DEPRECATION")
        calls.firstOrNull { it.call.state == Call.STATE_SELECT_PHONE_ACCOUNT }
            ?.call
            ?.phoneAccountSelected(account, false)
    }

    /** Puts the primary call on hold. */
    fun hold() {
        callInState(CallSimpleState.ACTIVE)?.hold()
    }

    /** Resumes a held primary call. */
    fun unhold() {
        callInState(CallSimpleState.HOLDING)?.unhold()
    }

    /**
     * Swaps which call is active when two calls are present — the
     * Telecom-standard "switch between calls" gesture. Holds whichever is
     * ACTIVE and resumes whichever is HOLDING; if only one call exists this
     * collapses to plain hold or unhold.
     */
    fun swap() {
        val active = callInState(CallSimpleState.ACTIVE)
        val held = callInState(CallSimpleState.HOLDING)
        active?.hold()
        held?.unhold()
    }

    /**
     * Merges the two live calls into a conference. Mirrors Fossify Phone's
     * CallManager.merge(): prefer the direct conference() path when the
     * primary call lists conferenceable peers, otherwise fall back to
     * mergeConference() on a call that already advertises
     * CAPABILITY_MERGE_CONFERENCE. No-op when neither is available — the UI
     * only surfaces Merge when [CallSnapshot.canMerge] is set, but the
     * capability can lapse between the tap and this call so we re-check.
     */
    fun merge() {
        val primary = primaryCall() ?: return
        val conferenceable = primary.conferenceableCalls
        if (conferenceable.isNotEmpty()) {
            primary.conference(conferenceable.first())
        } else if (primary.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) {
            primary.mergeConference()
        }
    }

    /** Plays a DTMF tone for the in-call dialpad (IVR menus). */
    fun playDtmf(digit: Char) {
        primaryCall()?.playDtmfTone(digit)
    }

    /** Stops the currently-playing DTMF tone. */
    fun stopDtmf() {
        primaryCall()?.stopDtmfTone()
    }

    fun setMuted(muted: Boolean) {
        service?.setMuted(muted)
    }

    fun setRoute(route: CallAudioRoute) {
        service?.setAudioRoute(
            when (route) {
                CallAudioRoute.EARPIECE -> CallAudioState.ROUTE_EARPIECE
                CallAudioRoute.SPEAKER -> CallAudioState.ROUTE_SPEAKER
                CallAudioRoute.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
                CallAudioRoute.WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
            },
        )
    }

    /**
     * Advances to the next available audio output, in a stable order. Used by
     * the notification's single audio button (where a full picker doesn't
     * fit): earpiece -> speaker -> bluetooth -> wired -> back to earpiece,
     * skipping whatever isn't connected.
     */
    fun cycleAudioRoute() {
        val current = _audio.value
        val order = listOf(
            CallAudioRoute.EARPIECE,
            CallAudioRoute.SPEAKER,
            CallAudioRoute.BLUETOOTH,
            CallAudioRoute.WIRED_HEADSET,
        ).filter { it in current.availableRoutes }
        if (order.size < 2) return
        val idx = order.indexOf(current.route).coerceAtLeast(0)
        setRoute(order[(idx + 1) % order.size])
    }

    fun hasActiveCall(): Boolean = calls.isNotEmpty()

    /** Snapshot of every tracked call — primary first, held second. */
    private fun primaryCall(): Call? {
        val primaryId = _snapshot.value?.callId ?: return null
        return calls.firstOrNull { it.snapshot.callId == primaryId }?.call
    }

    /** The ringing call on screen; falls back to any ringing call. */
    private fun ringingCall(): Call? =
        primaryCall()?.takeIf { _snapshot.value?.state == CallSimpleState.RINGING }
            ?: callInState(CallSimpleState.RINGING)

    private fun callInState(state: CallSimpleState): Call? =
        calls.firstOrNull { it.snapshot.state == state }?.call
}

private fun Call.toSnapshot(): CallSnapshot {
    val details = details
    @Suppress("DEPRECATION")
    val rawState = this.state
    val state = rawState.toSimpleState()
    val direction = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> when (details.callDirection) {
            Call.Details.DIRECTION_INCOMING -> CallDirection.INCOMING
            Call.Details.DIRECTION_OUTGOING -> CallDirection.OUTGOING
            else -> if (state == CallSimpleState.RINGING) {
                CallDirection.INCOMING
            } else {
                CallDirection.OUTGOING
            }
        }
        // Pre-API-29: callDirection isn't available; ringing = incoming.
        state == CallSimpleState.RINGING -> CallDirection.INCOMING
        else -> CallDirection.OUTGOING
    }
    val number = details.handle?.schemeSpecificPart.orEmpty()
    val callerDisplayName = details.callerDisplayName?.takeIf { it.isNotBlank() }
    val connectTime = details.connectTimeMillis.takeIf { it > 0 }
    // The stock dialer's test: video is being sent or received. Other bits an OEM
    // may set don't make a voice call count as video (which would keep the screen
    // lit at the ear).
    val isVideo = android.telecom.VideoProfile.isVideo(details.videoState)
    // Held / un-hold uses CAPABILITY_HOLD; CAPABILITY_SUPPORT_HOLD is the
    // "can hold be offered" flag — both wanted before the Hold UI shows.
    val canHold = details.can(Call.Details.CAPABILITY_HOLD) &&
        details.can(Call.Details.CAPABILITY_SUPPORT_HOLD)
    // Merge is offered when this call has conferenceable peers, or when it's
    // already a conference that can merge its legs (CAPABILITY_MERGE_CONFERENCE).
    val canMerge = conferenceableCalls.isNotEmpty() ||
        details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)
    val isConference = details.hasProperty(Call.Details.PROPERTY_CONFERENCE)
    val childCount = children.size
    val hasParent = parent != null
    // No public Call ID getter on Call.Details; the number + the Call's
    // identity hash are unique enough for the UI's Compose key.
    val callId = "${number.ifEmpty { "anon" }}-${System.identityHashCode(this)}"
    return CallSnapshot(
        callId = callId,
        state = state,
        direction = direction,
        number = number,
        callerDisplayName = callerDisplayName,
        connectTimeMillis = connectTime,
        isVideo = isVideo,
        canHold = canHold,
        canMerge = canMerge,
        isConference = isConference,
        childCount = childCount,
        hasParent = hasParent,
        needsSimChoice = rawState == Call.STATE_SELECT_PHONE_ACCOUNT,
    )
}

private fun CallSnapshot.toObservation(id: String) = CallObservation(
    id = id,
    phase = when (state) {
        CallSimpleState.NEW,
        CallSimpleState.DIALING,
        CallSimpleState.CONNECTING,
        -> CallPhase.PRE_CONNECT
        CallSimpleState.RINGING -> CallPhase.RINGING
        CallSimpleState.ACTIVE -> CallPhase.ACTIVE
        CallSimpleState.HOLDING -> CallPhase.HOLDING
        CallSimpleState.DISCONNECTED -> CallPhase.ENDED
    },
    outgoing = direction == CallDirection.OUTGOING,
)

private fun Int.toSimpleState(): CallSimpleState = when (this) {
    Call.STATE_NEW -> CallSimpleState.NEW
    Call.STATE_RINGING -> CallSimpleState.RINGING
    Call.STATE_DIALING -> CallSimpleState.DIALING
    Call.STATE_CONNECTING -> CallSimpleState.CONNECTING
    Call.STATE_ACTIVE -> CallSimpleState.ACTIVE
    Call.STATE_HOLDING -> CallSimpleState.HOLDING
    Call.STATE_DISCONNECTED -> CallSimpleState.DISCONNECTED
    else -> CallSimpleState.NEW
}

private fun CallAudioState.toSnapshot(): AudioSnapshot {
    val route = when (route) {
        CallAudioState.ROUTE_EARPIECE -> CallAudioRoute.EARPIECE
        CallAudioState.ROUTE_SPEAKER -> CallAudioRoute.SPEAKER
        CallAudioState.ROUTE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
        CallAudioState.ROUTE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
        else -> CallAudioRoute.EARPIECE
    }
    val available = mutableSetOf<CallAudioRoute>()
    val mask = supportedRouteMask
    if (mask and CallAudioState.ROUTE_EARPIECE != 0) available += CallAudioRoute.EARPIECE
    if (mask and CallAudioState.ROUTE_SPEAKER != 0) available += CallAudioRoute.SPEAKER
    if (mask and CallAudioState.ROUTE_BLUETOOTH != 0) available += CallAudioRoute.BLUETOOTH
    if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) available += CallAudioRoute.WIRED_HEADSET
    if (available.isEmpty()) available += CallAudioRoute.EARPIECE
    return AudioSnapshot(
        isMuted = isMuted,
        route = route,
        availableRoutes = available,
    )
}
