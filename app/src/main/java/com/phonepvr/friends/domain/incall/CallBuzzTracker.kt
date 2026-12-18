package com.phonepvr.friends.domain.incall

/** The two short vibrations that tell you about a call without looking (issue #85). */
enum class CallBuzz {
    /** The person you called picked up. */
    CONNECTED,

    /** The call ended without you ending it: they hung up, or it didn't connect. */
    ENDED,
}

/** Where a call is in its life, reduced to what [CallBuzzTracker] needs. */
enum class CallPhase { RINGING, PRE_CONNECT, ACTIVE, HOLDING, ENDED }

data class CallObservation(
    val id: String,
    val phase: CallPhase,
    val outgoing: Boolean,
)

/**
 * Decides when to buzz "connected" and "call ended", from the stream of call
 * lists the in-call service publishes.
 *
 * Rules (agreed in issue #85):
 *  - CONNECTED: an outgoing call's first move from dialling to active. Not on
 *    unhold, swap or merge, and not for an incoming call you answered yourself.
 *  - ENDED: a call that was outgoing or was connected at some point ends,
 *    unless it was ended from this app ([markEndedLocally]): you know already.
 *    A declined or missed incoming call never buzzes.
 *  - At most one buzz of each kind per update, so a conference ending (all its
 *    legs at once) is felt as one buzz.
 *
 * It keeps tracking whether or not the settings are on, so turning a setting
 * on mid-call can't produce a stale buzz; the caller checks the settings when
 * it plays a buzz.
 */
class CallBuzzTracker {

    private class Tracked(
        var phase: CallPhase,
        var outgoing: Boolean,
        var everActive: Boolean,
        var endedLocally: Boolean = false,
        var endHandled: Boolean = false,
    )

    private val tracked = mutableMapOf<String, Tracked>()

    /** Remembers that the app itself is ending call [id], so its end stays quiet. */
    @Synchronized
    fun markEndedLocally(id: String) {
        tracked[id]?.endedLocally = true
    }

    /** Feeds the current list of calls; returns the buzzes this update causes. */
    @Synchronized
    fun observe(calls: List<CallObservation>): Set<CallBuzz> {
        val buzzes = mutableSetOf<CallBuzz>()
        val seen = calls.mapTo(mutableSetOf()) { it.id }

        for (call in calls) {
            val t = tracked[call.id]
            if (t == null) {
                tracked[call.id] = Tracked(
                    phase = call.phase,
                    outgoing = call.outgoing,
                    everActive = call.phase == CallPhase.ACTIVE,
                    endHandled = call.phase == CallPhase.ENDED,
                )
                continue
            }
            if (call.phase == CallPhase.ACTIVE && !t.everActive) {
                if (t.outgoing && t.phase == CallPhase.PRE_CONNECT) buzzes += CallBuzz.CONNECTED
                t.everActive = true
            }
            if (call.phase == CallPhase.ENDED) end(t, buzzes)
            t.phase = call.phase
        }

        // A call removed without a final ENDED snapshot has still ended.
        val gone = tracked.keys - seen
        for (id in gone) {
            end(tracked.getValue(id), buzzes)
            tracked.remove(id)
        }
        return buzzes
    }

    private fun end(t: Tracked, buzzes: MutableSet<CallBuzz>) {
        if (t.endHandled) return
        t.endHandled = true
        if (!t.endedLocally && (t.outgoing || t.everActive)) buzzes += CallBuzz.ENDED
    }
}
