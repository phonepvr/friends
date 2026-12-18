package com.phonepvr.friends.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import com.phonepvr.friends.data.dialer.CallPlacer
import com.phonepvr.friends.data.dialer.SimMemory
import com.phonepvr.friends.data.incall.CallSession
import com.phonepvr.friends.data.incall.CallSimpleState
import com.phonepvr.friends.data.incall.CallSnapshot
import com.phonepvr.friends.data.incall.CallVibrator
import com.phonepvr.friends.data.incall.CallerIdentityResolver
import com.phonepvr.friends.data.incall.ProximityPolicy
import com.phonepvr.friends.data.incall.ProximityScreenLock
import com.phonepvr.friends.data.incall.RingAlert
import com.phonepvr.friends.data.incall.Ringer
import com.phonepvr.friends.data.settings.AppSettings
import com.phonepvr.friends.data.settings.SettingsRepository
import com.phonepvr.friends.domain.incall.CallBuzz
import com.phonepvr.friends.ui.incall.InCallActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Bondwidth's in-call service implementation. Bound by the platform's
 * Telecom framework whenever Bondwidth holds ROLE_DIALER and a call is
 * present (incoming, outgoing, or ongoing). Funnels every Call lifecycle
 * event into [CallSession], which the in-call Activity collects to
 * render the Compose UI, and posts the ongoing-call notification so the
 * call is reachable from anywhere.
 *
 * Runs as a foreground service with type=phoneCall while at least one
 * call exists. That's what makes the incoming-call full-screen intent
 * reliably fire on idle / locked devices and on aggressive OEMs (Xiaomi
 * HyperOS, Samsung One UI) that otherwise drop call notifications.
 *
 * Multi-call lifecycle: CallSession is the source of truth for the list
 * of live calls. This service is only responsible for forwarding Telecom
 * events (onCallAdded / onCallRemoved / Call.Callback per entry) and for
 * the foreground-service bookkeeping (start on first call, stop when the
 * last call is gone).
 */
@AndroidEntryPoint
class BondwidthInCallService : InCallService() {

    @Inject lateinit var callSession: CallSession
    @Inject lateinit var callNotifier: CallNotifier
    @Inject lateinit var missedCallNotifier: MissedCallNotifier
    @Inject lateinit var callerIdentityResolver: CallerIdentityResolver
    @Inject lateinit var ringer: Ringer
    @Inject lateinit var proximityScreenLock: ProximityScreenLock
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var simMemory: SimMemory
    @Inject lateinit var callPlacer: CallPlacer
    @Inject lateinit var callVibrator: CallVibrator

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var inForeground = false

    // Latest settings, kept current so a buzz can be played the moment it
    // happens (see CallSession.buzzListener) without waiting on DataStore.
    @Volatile
    private var settings = AppSettings()

    override fun onCreate() {
        super.onCreate()
        // Screen off while the phone is at the ear (issue #45). Driven from the
        // service, not the in-call Activity, so it also works when the call UI is
        // minimised and the phone is raised to the ear from another screen.
        scope.launch {
            combine(
                callSession.snapshot,
                callSession.callWaiting.map { it?.ongoing },
                callSession.audio,
                settingsRepository.settings.map { it.proximityScreenOff }.distinctUntilChanged(),
            ) { call, ongoing, audio, enabled ->
                ProximityPolicy.decide(call, audio.route, enabled, ongoing)
            }
                .distinctUntilChanged()
                .collect { proximityScreenLock.update(it) }
        }
        scope.launch { settingsRepository.settings.collect { settings = it } }
        callSession.buzzListener = { buzz ->
            val enabled = when (buzz) {
                CallBuzz.CONNECTED -> settings.vibrateOnAnswer
                CallBuzz.ENDED -> settings.vibrateOnEnd
            }
            if (enabled) callVibrator.play(buzz)
        }
    }

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            useRememberedSim(call)
            callSession.publishSnapshot()
            refreshNotification()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            callSession.publishSnapshot()
            refreshNotification()
        }

        // The Merge affordance hinges on conferenceable peers, which the
        // platform recomputes as calls move between active / held. Refresh
        // so the button appears and disappears in lockstep.
        override fun onConferenceableCallsChanged(
            call: Call,
            conferenceableCalls: List<Call>,
        ) {
            callSession.publishSnapshot()
            refreshNotification()
        }

        // Fires when a conference gains or loses legs — keep the participant
        // count and the held/primary split current.
        override fun onChildrenChanged(call: Call, children: List<Call>) {
            callSession.publishSnapshot()
            refreshNotification()
        }

        // Fires when a call joins or leaves a conference. The parent
        // relationship isn't part of Call.Details, so onDetailsChanged
        // won't catch it — re-derive so the child stops showing as a
        // separate top-level call once it's a conference leg.
        override fun onParentChanged(call: Call, parent: Call?) {
            callSession.publishSnapshot()
            refreshNotification()
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        callSession.attachService(this)
        callSession.attachCall(call)
        call.registerCallback(callCallback)
        useRememberedSim(call)
        ensureForeground()
        refreshNotification()
        // FOREGROUND_SERVICE_TYPE_PHONE_CALL exempts us from the Android 14+
        // background-activity-launch restrictions, so launching the in-call
        // UI directly works for both outgoing AND incoming-ring states.
        // The notification's full-screen intent stays as a backup path for
        // OEMs that still drop the direct launch.
        launchInCallUi()
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        maybeNotifyMissedCall(call)
        call.unregisterCallback(callCallback)
        callSession.detachCall(call)
        if (!callSession.hasActiveCall()) {
            ringer.stop()
            if (inForeground) {
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                inForeground = false
            }
            callNotifier.cancel()
        } else {
            refreshNotification()
        }
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        super.onCallAudioStateChanged(audioState)
        callSession.publishAudio(audioState)
        // Re-post so the notification's audio button reflects the new route.
        refreshNotification()
    }

    override fun onBringToForeground(showDialpad: Boolean) {
        super.onBringToForeground(showDialpad)
        if (callSession.hasActiveCall()) launchInCallUi()
    }

    /**
     * The platform's hook for "the user wants the ringer silenced". Because we
     * declare IN_CALL_SERVICE_RINGING (we own ringtone playback), the system
     * handles the volume- and power-button presses during a ringing call
     * itself and routes them here instead of to our Activity — so THIS, not
     * Activity.onKeyDown, is what actually has to stop our ringtone. Covers
     * both buttons (and "silence from another device") in one place.
     */
    override fun onSilenceRinger() {
        super.onSilenceRinger()
        ringer.silence()
    }

    override fun onDestroy() {
        super.onDestroy()
        proximityScreenLock.update(ProximityPolicy.Action.RELEASE_WHEN_CLEAR)
        ringer.stop()
        callSession.detachService(this)
        callSession.buzzListener = null
        callNotifier.cancel()
        scope.cancel()
    }

    /**
     * Promotes the service to foreground with a best-effort initial
     * notification, synchronously. The caller name will likely still be
     * just the raw number at this point — [refreshNotification] re-posts
     * with the resolved name a beat later. Synchronous is the point: the
     * platform requires startForeground within ~5s of a call arriving, and
     * the async caller lookup can't be in that critical path.
     */
    private fun ensureForeground() {
        if (inForeground) return
        val snapshot = callSession.snapshot.value ?: return
        val initialName = snapshot.callerDisplayName
            ?: snapshot.number.takeIf { it.isNotBlank() }
            ?: "Call"
        val notification = callNotifier.build(snapshot, initialName, callSession.audio.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                CallNotifier.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL,
            )
        } else {
            startForeground(CallNotifier.NOTIFICATION_ID, notification)
        }
        inForeground = true
    }

    private fun refreshNotification() {
        val snapshot = callSession.snapshot.value
        if (snapshot == null || snapshot.state == CallSimpleState.DISCONNECTED) {
            return
        }
        // Drive the ringtone / call-waiting beep from the state machine.
        // Re-entering either while already playing is a no-op, so it's safe
        // to call on every state-change re-post.
        when (callSession.ringAlert.value) {
            RingAlert.RINGTONE -> ringer.start(snapshot.number)
            RingAlert.CALL_WAITING_TONE -> ringer.startCallWaitingTone()
            RingAlert.NONE -> ringer.stop()
        }

        // Call waiting: the main notification keeps showing the call in
        // progress, and the ringing call gets its own heads-up.
        val waiting = callSession.callWaiting.value
        val mainCall = waiting?.ongoing ?: snapshot
        if (waiting == null) callNotifier.cancelWaiting()

        // Resolve the caller's name off the main thread, then re-post.
        scope.launch {
            val audio = callSession.audio.value
            callNotifier.post(callNotifier.build(mainCall, nameFor(mainCall), audio))
            if (waiting != null) {
                val heads = callNotifier.build(snapshot, nameFor(snapshot), audio)
                // The lookup took a moment: don't re-post a heads-up for a
                // waiting call that was answered or declined meanwhile.
                if (callSession.callWaiting.value != null) {
                    callNotifier.postWaiting(heads)
                } else {
                    callNotifier.cancelWaiting()
                }
            }
        }
    }

    private suspend fun nameFor(call: CallSnapshot): String =
        callerIdentityResolver.resolve(call.number).displayName
            ?: call.callerDisplayName
            ?: call.number.ifBlank { "Unknown" }

    /**
     * A call another app started on a dual-SIM phone set to "ask every time"
     * waits for a SIM. If one is remembered for the number, use it; otherwise the
     * call screen asks (see CallSnapshot.needsSimChoice).
     */
    private fun useRememberedSim(call: Call) {
        @Suppress("DEPRECATION")
        if (call.state != Call.STATE_SELECT_PHONE_ACCOUNT) return
        val number = call.details?.handle?.schemeSpecificPart ?: return
        val available = callPlacer.callCapableAccounts().map { it.handle }
        val sim = simMemory.simFor(number, available) ?: return
        runCatching { call.phoneAccountSelected(sim, false) }
    }

    private fun launchInCallUi() {
        val intent = Intent(this, InCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    /**
     * Posts a missed-call notification when an incoming call rang and was
     * never answered. DisconnectCause.MISSED is only ever set for an
     * unanswered incoming call — never for outgoing calls or ones the user
     * rejected (those are REJECTED / LOCAL) — so it's a sufficient signal on
     * its own, and it sidesteps Call.Details.getCallDirection() being API 29+.
     * Read here in onCallRemoved while the Call's details are still valid.
     */
    private fun maybeNotifyMissedCall(call: Call) {
        val details = call.details ?: return
        if (details.disconnectCause?.code != DisconnectCause.MISSED) return
        val number = details.handle
            ?.takeIf { it.scheme == "tel" }
            ?.schemeSpecificPart
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        scope.launch {
            val name = number?.let { runCatching { callerIdentityResolver.resolve(it) } }
                ?.getOrNull()
                ?.displayName
            missedCallNotifier.notifyMissedCall(number, name)
        }
    }
}
