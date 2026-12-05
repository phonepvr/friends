package com.phonepvr.friends.data.incall

/** How Bondwidth should alert the user to a ringing call. */
enum class RingAlert {
    /** Nothing is ringing. */
    NONE,

    /** An incoming call with no other call in progress: ringtone + vibration. */
    RINGTONE,

    /**
     * Call waiting: a second call rings while the user is talking on another.
     * A short beep in the earpiece, like the stock dialer, so the ringtone
     * doesn't blast into the ongoing conversation. Bondwidth has to play it
     * itself: declaring IN_CALL_SERVICE_RINGING also stops the platform's
     * call-waiting tone.
     */
    CALL_WAITING_TONE,
}

/** Call waiting: a call rings while the user is on [ongoing]. */
data class CallWaiting(
    /** The call the user is talking on (or has on hold) while another rings. */
    val ongoing: CallSnapshot,
    /**
     * Whether "Hold & answer" can be offered: [ongoing] can be put on hold (or
     * already is), and no other call is on hold, since Android allows only
     * one held call. Otherwise only "End & answer" works.
     */
    val canHoldAndAnswer: Boolean,
)

/**
 * Which of the live calls the in-call screen shows, and what sits beside it.
 * Pure so it can be unit-tested; [CallSession] feeds it the snapshots of
 * every tracked call.
 *
 * Follows the stock dialer. Normally the call you're talking on is shown, and
 * a second call on hold sits in the held banner. But when a new call rings
 * while another is in progress (call waiting), the ringing call takes over the
 * screen so the user can answer or decline it, and the call in progress is
 * described by [waiting]. Before, the active call always won and the waiting call
 * was invisible: no screen, no sound, no notification.
 */
data class CallLineup(
    /** The call the in-call screen and notification are about. */
    val primary: CallSnapshot?,
    /** The other call, when there are two and it is on hold. */
    val held: CallSnapshot?,
    /** Call waiting only: the call the user is on while [primary] rings. */
    val waiting: CallWaiting?,
) {
    val ongoing: CallSnapshot? get() = waiting?.ongoing

    val alert: RingAlert
        get() = when {
            primary?.state != CallSimpleState.RINGING ||
                primary.direction != CallDirection.INCOMING -> RingAlert.NONE
            ongoing != null -> RingAlert.CALL_WAITING_TONE
            else -> RingAlert.RINGTONE
        }

    companion object {
        fun of(calls: List<CallSnapshot>): CallLineup {
            // Legs inside a conference are represented by the conference
            // itself. If everything has a parent (shouldn't happen — the
            // conference is top-level), fall back to the full list so we
            // never blank the screen mid-call.
            val topLevel = calls.filter { !it.hasParent }.ifEmpty { calls }
            if (topLevel.isEmpty()) return CallLineup(null, null, null)

            val waiting = topLevel.firstOrNull {
                it.state == CallSimpleState.RINGING && it.direction == CallDirection.INCOMING
            }
            val inProgress = topLevel
                .filter { it !== waiting && it.isInProgress() }
                .sortedBy { priority(it.state) }
                .firstOrNull()
            if (waiting != null && inProgress != null) {
                val anotherHeld = topLevel.any {
                    it !== inProgress && it.state == CallSimpleState.HOLDING
                }
                val holdable = inProgress.canHold || inProgress.state == CallSimpleState.HOLDING
                return CallLineup(
                    primary = waiting,
                    held = null,
                    waiting = CallWaiting(inProgress, canHoldAndAnswer = holdable && !anotherHeld),
                )
            }

            val sorted = topLevel.sortedBy { priority(it.state) }
            return CallLineup(
                primary = sorted.first(),
                held = sorted.drop(1).firstOrNull { it.state == CallSimpleState.HOLDING },
                waiting = null,
            )
        }

        private fun CallSnapshot.isInProgress(): Boolean = when (state) {
            CallSimpleState.DIALING,
            CallSimpleState.CONNECTING,
            CallSimpleState.ACTIVE,
            CallSimpleState.HOLDING,
            -> true
            else -> false
        }

        private fun priority(state: CallSimpleState): Int = when (state) {
            CallSimpleState.ACTIVE -> 0
            CallSimpleState.DIALING, CallSimpleState.CONNECTING, CallSimpleState.NEW -> 1
            CallSimpleState.RINGING -> 2
            CallSimpleState.HOLDING -> 3
            CallSimpleState.DISCONNECTED -> 4
        }
    }
}
