package com.phonepvr.friends.domain.incall

import com.phonepvr.friends.domain.incall.CallBuzz.CONNECTED
import com.phonepvr.friends.domain.incall.CallBuzz.ENDED
import com.phonepvr.friends.domain.incall.CallPhase.ACTIVE
import com.phonepvr.friends.domain.incall.CallPhase.ENDED as GONE
import com.phonepvr.friends.domain.incall.CallPhase.HOLDING
import com.phonepvr.friends.domain.incall.CallPhase.PRE_CONNECT
import com.phonepvr.friends.domain.incall.CallPhase.RINGING
import org.junit.Assert.assertEquals
import org.junit.Test

class CallBuzzTrackerTest {

    private val tracker = CallBuzzTracker()

    private fun out(phase: CallPhase, id: String = "a") =
        CallObservation(id = id, phase = phase, outgoing = true)

    private fun inc(phase: CallPhase, id: String = "a") =
        CallObservation(id = id, phase = phase, outgoing = false)

    private fun observe(vararg calls: CallObservation) = tracker.observe(calls.toList())

    @Test
    fun `outgoing call buzzes once when the other side picks up`() {
        assertEquals(emptySet<CallBuzz>(), observe(out(PRE_CONNECT)))
        assertEquals(setOf(CONNECTED), observe(out(ACTIVE)))
        // Republished snapshots of the same ACTIVE call stay quiet.
        assertEquals(emptySet<CallBuzz>(), observe(out(ACTIVE)))
    }

    @Test
    fun `coming off hold does not buzz again`() {
        observe(out(PRE_CONNECT))
        observe(out(ACTIVE))
        assertEquals(emptySet<CallBuzz>(), observe(out(HOLDING)))
        assertEquals(emptySet<CallBuzz>(), observe(out(ACTIVE)))
    }

    @Test
    fun `a call first seen already active does not buzz as connected`() {
        // e.g. a conference created by merging, or the service attaching late.
        assertEquals(emptySet<CallBuzz>(), observe(out(ACTIVE)))
    }

    @Test
    fun `answering an incoming call does not buzz`() {
        observe(inc(RINGING))
        assertEquals(emptySet<CallBuzz>(), observe(inc(ACTIVE)))
    }

    @Test
    fun `other side hanging up a connected call buzzes ended`() {
        observe(out(PRE_CONNECT))
        observe(out(ACTIVE))
        assertEquals(setOf(ENDED), observe(out(GONE)))
        // The removal that follows does not buzz a second time.
        assertEquals(emptySet<CallBuzz>(), observe())
    }

    @Test
    fun `connected incoming call ended by the other side buzzes ended`() {
        observe(inc(RINGING))
        observe(inc(ACTIVE))
        assertEquals(setOf(ENDED), observe(inc(GONE)))
    }

    @Test
    fun `outgoing call that never connects buzzes ended`() {
        observe(out(PRE_CONNECT))
        assertEquals(setOf(ENDED), observe(out(GONE)))
    }

    @Test
    fun `call removed without a disconnected snapshot still buzzes ended`() {
        observe(out(PRE_CONNECT))
        observe(out(ACTIVE))
        assertEquals(setOf(ENDED), observe())
    }

    @Test
    fun `hanging up from the app does not buzz`() {
        observe(out(PRE_CONNECT))
        observe(out(ACTIVE))
        tracker.markEndedLocally("a")
        assertEquals(emptySet<CallBuzz>(), observe(out(GONE)))
    }

    @Test
    fun `cancelling an outgoing call from the app does not buzz`() {
        observe(out(PRE_CONNECT))
        tracker.markEndedLocally("a")
        assertEquals(emptySet<CallBuzz>(), observe(out(GONE)))
    }

    @Test
    fun `declined or missed incoming call does not buzz`() {
        observe(inc(RINGING))
        assertEquals(emptySet<CallBuzz>(), observe(inc(GONE)))
        observe(inc(RINGING, id = "b"))
        assertEquals(emptySet<CallBuzz>(), observe())
    }

    @Test
    fun `several calls ending together buzz once`() {
        observe(out(PRE_CONNECT, "a"), out(PRE_CONNECT, "b"))
        observe(out(ACTIVE, "a"), out(ACTIVE, "b"))
        assertEquals(setOf(ENDED), observe(out(GONE, "a"), out(GONE, "b")))
    }

    @Test
    fun `second call connecting while the first ends gives both buzzes`() {
        observe(out(ACTIVE, "a"), out(PRE_CONNECT, "b"))
        assertEquals(setOf(CONNECTED, ENDED), observe(out(GONE, "a"), out(ACTIVE, "b")))
    }

    @Test
    fun `a forgotten call id seen again starts fresh`() {
        observe(out(PRE_CONNECT))
        observe(out(GONE))
        observe()
        observe(out(PRE_CONNECT))
        assertEquals(setOf(CONNECTED), observe(out(ACTIVE)))
    }
}
