package com.phonepvr.friends.ui.incall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phonepvr.friends.BuildConfig
import com.phonepvr.friends.data.blocking.BlockedNumberManager
import com.phonepvr.friends.data.db.dao.PersonDao
import com.phonepvr.friends.data.dialer.CallPlacer
import com.phonepvr.friends.data.dialer.SimMemory
import com.phonepvr.friends.data.db.dao.PhoneNumberDao
import com.phonepvr.friends.data.db.dao.TimelineDao
import com.phonepvr.friends.data.incall.AudioSnapshot
import com.phonepvr.friends.data.incall.CallAudioRoute
import com.phonepvr.friends.data.incall.CallSession
import com.phonepvr.friends.data.incall.CallSimpleState
import com.phonepvr.friends.data.incall.CallSnapshot
import com.phonepvr.friends.data.incall.CallWaiting
import com.phonepvr.friends.data.incall.CallerIdentityResolver
import com.phonepvr.friends.data.incall.ProximityScreenLock
import com.phonepvr.friends.data.incall.Ringer
import com.phonepvr.friends.data.settings.DEFAULT_QUICK_REPLIES
import com.phonepvr.friends.data.settings.SettingsRepository
import com.phonepvr.friends.domain.cadence.CadenceCalculator
import com.phonepvr.friends.domain.cadence.CadenceStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.phonepvr.friends.domain.quickreply.CustomReply
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** The matched bonded contact for the active call, if any. */
data class MatchedBondedPerson(
    val personId: Long,
    val displayName: String,
    val photoRelativePath: String?,
    val cadenceTargetDays: Int?,
    val daysSinceLastContact: Int?,
    val cadenceStatus: CadenceStatus,
)

data class InCallUiState(
    val snapshot: CallSnapshot? = null,
    val audio: AudioSnapshot = AudioSnapshot(
        isMuted = false,
        route = CallAudioRoute.EARPIECE,
        availableRoutes = setOf(CallAudioRoute.EARPIECE),
    ),
    val bondedPerson: MatchedBondedPerson? = null,
    /** Address-book name for the caller (any saved contact, not just bonds). */
    val callerName: String? = null,
    /** System contact photo URI for the caller, when available. */
    val callerPhotoUri: String? = null,
    /** The non-primary call, when there's a second call on hold (for swap UI). */
    val heldSnapshot: CallSnapshot? = null,
    /** Best-effort display name for the held call. */
    val heldName: String? = null,
    /** Call waiting: the call in progress while [snapshot] rings. */
    val callWaiting: CallWaiting? = null,
    /** Address-book name (or number) for [callWaiting]'s call in progress. */
    val ongoingName: String? = null,
    val callEnded: Boolean = false,
    /**
     * Whether to offer "Block & reject" on the incoming screen: we can block
     * numbers (default dialer, phone form factor) AND the caller's number
     * isn't withheld. False hides the action rather than letting it fail.
     */
    val canBlockCaller: Boolean = false,
    /** User-editable replies offered on long-press of Reject. */
    val quickReplyMessages: List<String> = DEFAULT_QUICK_REPLIES,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InCallViewModel @Inject constructor(
    private val callSession: CallSession,
    private val phoneNumberDao: PhoneNumberDao,
    private val personDao: PersonDao,
    private val timelineDao: TimelineDao,
    private val callerIdentityResolver: CallerIdentityResolver,
    private val blockedNumberManager: BlockedNumberManager,
    private val settingsRepository: SettingsRepository,
    private val ringer: Ringer,
    proximityScreenLock: ProximityScreenLock,
    private val callPlacer: CallPlacer,
    private val simMemory: SimMemory,
) : ViewModel() {

    /**
     * Test builds only (null in releases): the line at the top of the call screen
     * that names the build and says whether the screen goes dark at the ear, and if
     * not, why. See [proximityTestLine].
     */
    val testBuildLine: StateFlow<String?> = if (BuildConfig.DEBUG) {
        combine(
            proximityScreenLock.status,
            callSession.snapshot,
            callSession.audio,
            settingsRepository.settings.map { it.proximityScreenOff },
            callSession.callWaiting,
        ) { status, call, audio, enabled, waiting ->
            proximityTestLine(status, call, audio.route, enabled, waiting?.ongoing)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    } else {
        MutableStateFlow(null)
    }

    // Default-dialer role + device capability can't change mid-call, so
    // resolve the "can we block at all?" question once instead of on every
    // snapshot/audio emission through the combine below.
    private val canBlockNumbers: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        blockedNumberManager.canBlock()
    }

    // Address-book identity (name + photo) for the caller, resolved off the
    // main thread whenever the number changes. Covers any saved contact, so
    // the name shows even when Telecom's callerDisplayName is null (common
    // for outgoing calls and on many devices once connected).
    private val callerIdentity: Flow<CallerIdentityResolver.Identity> =
        callSession.snapshot
            .map { it?.number.orEmpty() }
            .distinctUntilChanged()
            .map { number ->
                if (number.isBlank()) {
                    CallerIdentityResolver.Identity.EMPTY
                } else {
                    callerIdentityResolver.resolve(number)
                }
            }

    // Resolve the call's number to a tracked PersonEntity. Suffix-match on
    // the last 9 digits so different country-code prefixes still hit.
    // Re-runs only when the call number changes — not on every audio
    // update or recomposition.
    private val matchedPersonId: Flow<Long?> = callSession.snapshot
        .map { it?.number?.takeIf { n -> n.isNotBlank() } }
        .distinctUntilChanged()
        .map { rawNumber ->
            if (rawNumber.isNullOrBlank()) return@map null
            val digits = rawNumber.filter { it.isDigit() }
            if (digits.length < 4) return@map null
            phoneNumberDao.findOneByNumberSuffix(digits.takeLast(9))?.personId
        }

    private val matchedPerson = matchedPersonId.flatMapLatest { id ->
        if (id == null) flowOf(null) else personDao.observeById(id)
    }

    private val lastContactAtMs: Flow<Long?> = matchedPersonId.flatMapLatest { id ->
        if (id == null) {
            flowOf(null)
        } else {
            flow {
                emit(null)
                emit(timelineDao.latestContactAt(id))
            }
        }
    }

    // Call waiting: name the call in progress ("On call with …") from the
    // address book, like the main caller. Resolved only when its number changes.
    private val waitingWithName: Flow<Pair<CallWaiting?, String?>> =
        callSession.callWaiting
            .map { it?.ongoing?.number.orEmpty() }
            .distinctUntilChanged()
            .map { number ->
                if (number.isBlank()) null else callerIdentityResolver.resolve(number).displayName
            }
            .combine(callSession.callWaiting) { name, waiting ->
                waiting to (name ?: waiting?.ongoing?.callerDisplayName
                    ?: waiting?.ongoing?.number?.takeIf { it.isNotBlank() })
            }

    private data class OtherCalls(
        val held: CallSnapshot?,
        val waiting: CallWaiting?,
        val ongoingName: String?,
    )

    private val otherCalls: Flow<OtherCalls> =
        combine(callSession.heldSnapshot, waitingWithName) { held, (waiting, name) ->
            OtherCalls(held, waiting, name)
        }

    // Pre-merge bonded inputs + persisted UI prefs so the main combine
    // stays at ≤5 typed args.
    private data class Aux(
        val person: com.phonepvr.friends.data.db.entity.PersonEntity?,
        val lastContactMs: Long?,
        val quickReplies: List<String>,
    )

    private val aux: Flow<Aux> = combine(
        matchedPerson,
        lastContactAtMs,
        settingsRepository.settings.map { it.quickReplyMessages },
    ) { p, lc, q -> Aux(p, lc, q) }

    val state: StateFlow<InCallUiState> = combine(
        callSession.snapshot,
        callSession.audio,
        aux,
        callerIdentity,
        otherCalls,
    ) { snapshot, audio, bonded, identity, others ->
        val held = others.held
        val bondedPerson = bonded.person?.takeIf { !it.isArchived }?.let { p ->
            val lastContactDate = bonded.lastContactMs?.let { ms ->
                Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
            }
            val cadence = CadenceCalculator.status(
                lastContact = lastContactDate,
                cadenceTargetDays = p.cadenceTargetDays,
                today = LocalDate.now(),
            )
            MatchedBondedPerson(
                personId = p.id,
                displayName = p.displayName,
                photoRelativePath = p.photoRelativePath,
                cadenceTargetDays = p.cadenceTargetDays,
                daysSinceLastContact = bonded.lastContactMs?.let { ms ->
                    TimeUnit.MILLISECONDS
                        .toDays(System.currentTimeMillis() - ms)
                        .toInt()
                        .coerceAtLeast(0)
                },
                cadenceStatus = cadence,
            )
        }
        InCallUiState(
            snapshot = snapshot,
            audio = audio,
            bondedPerson = bondedPerson,
            callerName = identity.displayName,
            callerPhotoUri = identity.photoUri,
            heldSnapshot = held,
            heldName = held?.callerDisplayName ?: held?.number?.takeIf { it.isNotBlank() },
            callWaiting = others.waiting,
            ongoingName = others.ongoingName,
            callEnded = snapshot == null ||
                snapshot.state == CallSimpleState.DISCONNECTED,
            canBlockCaller = canBlockNumbers && snapshot?.number?.isNotBlank() == true,
            quickReplyMessages = bonded.quickReplies,
        )
    }.runningReduce { previous, current ->
        // Once the call ends, the call.snapshot goes null → both the
        // identity flow and the matched-person lookup emit nulls →
        // callerName / bondedPerson become null and the Header flashes
        // "Unknown" for the 800 ms before the activity finishes. Hold
        // the last known caller info through the ended state so that
        // transition stays cosmetic.
        if (current.callEnded) {
            current.copy(
                // The number too, for callers not in contacts: an unsent
                // "Write your own…" reply keeps this screen up well past the
                // 800 ms, and "Unknown" would hide who the text is for.
                callerName = current.callerName
                    ?: previous.callerName
                    ?: previous.snapshot?.callerDisplayName
                    ?: previous.snapshot?.number?.takeIf { it.isNotBlank() },
                callerPhotoUri = current.callerPhotoUri ?: previous.callerPhotoUri,
                bondedPerson = current.bondedPerson ?: previous.bondedPerson,
            )
        } else {
            current
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = InCallUiState(),
    )

    /**
     * Mirrors the user's "hide from screenshots" preference so [InCallActivity]
     * can apply WindowManager FLAG_SECURE to the in-call window in lockstep
     * with the rest of the app. The in-call screen is a separate Activity /
     * window from MainActivity, so it has to honour the setting itself —
     * otherwise the one screen that names who you're talking to would stay
     * screenshot- / recording- / cast-able even when the user asked to hide
     * the app.
     */
    val hideFromScreenshots: StateFlow<Boolean> = settingsRepository.settings
        .map { it.hideFromScreenshots }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun accept() = callSession.accept()
    fun endOngoingAndAnswer() = callSession.endOngoingAndAnswer()
    fun reject() = callSession.reject()
    fun rejectWith(message: String) {
        callSession.rejectWithMessage(message)
    }

    private val _customReply = MutableStateFlow<CustomReply>(CustomReply.Closed)

    /** "Write your own…" from the decline sheet; see [CustomReply]. */
    val customReply: StateFlow<CustomReply> = _customReply.asStateFlow()
    private var customReplyWatch: Job? = null

    /**
     * Opens a blank reply for the ringing call. The ringtone stops so the
     * user can think, but the call keeps ringing: rejecting it is what
     * sends the text, so it has to still be there when they tap Send.
     */
    fun startCustomReply() {
        val snap = state.value.snapshot ?: return
        if (snap.state != CallSimpleState.RINGING) return
        ringer.silence()
        _customReply.value = CustomReply.start(callId = snap.callId, number = snap.number)
        customReplyWatch?.cancel()
        customReplyWatch = viewModelScope.launch {
            state.collect { s ->
                val writing = _customReply.value as? CustomReply.Writing ?: return@collect
                val ringingSnap = s.snapshot
                val stillRinging = ringingSnap != null &&
                    ringingSnap.callId == writing.callId &&
                    ringingSnap.state == CallSimpleState.RINGING
                if (!stillRinging) _customReply.value = writing.afterCallStoppedRinging()
            }
        }
    }

    fun updateCustomReply(text: String) {
        val writing = _customReply.value as? CustomReply.Writing ?: return
        _customReply.value = writing.copy(text = text)
    }

    fun sendCustomReply() {
        val writing = _customReply.value as? CustomReply.Writing ?: return
        if (!writing.canSend) return
        val sent = callSession.rejectWithMessage(writing.text.trim(), callId = writing.callId)
        _customReply.value = if (sent) CustomReply.Closed else writing.afterCallStoppedRinging()
        if (sent) customReplyWatch?.cancel()
    }

    /** Back out of the reply. A call that is still ringing stays ringing (silently). */
    fun closeCustomReply() {
        customReplyWatch?.cancel()
        _customReply.value = CustomReply.Closed
    }
    fun end() = callSession.end()

    /** SIMs to offer when a call waits for one (CallSnapshot.needsSimChoice). */
    fun simAccounts(): List<CallPlacer.SimAccount> = callPlacer.callCapableAccounts()

    fun selectSim(account: android.telecom.PhoneAccountHandle, rememberForNumber: Boolean) {
        val number = state.value.snapshot?.number.orEmpty()
        if (rememberForNumber && number.isNotBlank()) simMemory.remember(number, account)
        callSession.selectSim(account)
    }

    /**
     * Silences the ringtone for the current incoming call, without rejecting
     * it. No-op when there isn't a ringing call. Wired to volume keys and
     * the screen turning off (power button) by [InCallActivity].
     *
     * Note: TelecomManager.silenceRinger() is intentionally NOT used here —
     * it only silences the system-generated ringtone, and as the default
     * dialer Bondwidth plays its own via [Ringer]. We have to stop our
     * own MediaPlayer + vibration source.
     */
    fun silenceRinger() {
        val snap = state.value.snapshot ?: return
        if (snap.state != CallSimpleState.RINGING) return
        ringer.silence()
    }

    /**
     * Block the caller's number, then reject the call. Block first so the
     * insert is guaranteed to land before the call disconnects and tears the
     * activity (and this scope) down; the extra few ms of ringing is
     * imperceptible. Falls back to a plain reject when the number is withheld.
     */
    fun blockAndReject() {
        val number = state.value.snapshot?.number?.takeIf { it.isNotBlank() }
        if (number == null) {
            callSession.reject()
            return
        }
        viewModelScope.launch {
            blockedNumberManager.block(number)
            callSession.reject()
        }
    }

    fun toggleMute() {
        callSession.setMuted(!state.value.audio.isMuted)
    }

    fun setAudioRoute(route: CallAudioRoute) {
        callSession.setRoute(route)
    }

    /**
     * Toggle the primary call between active and on-hold. When a second
     * call is parked on hold, the platform handles the cross-fade itself —
     * this just flips the primary's state.
     */
    fun toggleHold() {
        if (state.value.snapshot?.state == CallSimpleState.HOLDING) {
            callSession.unhold()
        } else {
            callSession.hold()
        }
    }

    /** Swap which call is active when two calls are present. */
    fun swap() = callSession.swap()

    /** Merge the active and held calls into a conference. */
    fun merge() = callSession.merge()

    /** Tap-and-release on an in-call dialpad key sends one DTMF tone. */
    fun pressDtmf(digit: Char) {
        callSession.playDtmf(digit)
        callSession.stopDtmf()
    }
}
