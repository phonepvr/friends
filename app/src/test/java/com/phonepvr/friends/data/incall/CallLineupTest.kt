package com.phonepvr.friends.data.incall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallLineupTest {

    private fun call(
        id: String,
        state: CallSimpleState,
        direction: CallDirection = CallDirection.OUTGOING,
        hasParent: Boolean = false,
    ) = CallSnapshot(
        callId = id,
        state = state,
        direction = direction,
        number = "555000$id",
        callerDisplayName = null,
        connectTimeMillis = null,
        isVideo = false,
        hasParent = hasParent,
    )

    private val activeA = call("1", CallSimpleState.ACTIVE)
    private val ringingB = call("2", CallSimpleState.RINGING, CallDirection.INCOMING)

    @Test
    fun noCalls_nothingToShow() {
        val lineup = CallLineup.of(emptyList())
        assertNull(lineup.primary)
        assertNull(lineup.held)
        assertNull(lineup.ongoing)
        assertEquals(RingAlert.NONE, lineup.alert)
    }

    @Test
    fun singleIncomingCall_ringsWithTheRingtone() {
        val lineup = CallLineup.of(listOf(ringingB))
        assertEquals(ringingB, lineup.primary)
        assertNull(lineup.ongoing)
        assertEquals(RingAlert.RINGTONE, lineup.alert)
    }

    @Test
    fun secondCallArrivingDuringACall_takesOverTheScreen() {
        // The bug: the active call used to stay on screen and hide the new one.
        val lineup = CallLineup.of(listOf(activeA, ringingB))
        assertEquals(ringingB, lineup.primary)
        assertEquals(activeA, lineup.ongoing)
        assertNull(lineup.held)
    }

    @Test
    fun secondCallArrivingDuringACall_beepsInsteadOfRinging() {
        assertEquals(RingAlert.CALL_WAITING_TONE, CallLineup.of(listOf(activeA, ringingB)).alert)
    }

    @Test
    fun secondCallWhileTheFirstIsOnHold_stillWaits() {
        val heldA = call("1", CallSimpleState.HOLDING)
        val lineup = CallLineup.of(listOf(heldA, ringingB))
        assertEquals(ringingB, lineup.primary)
        assertEquals(heldA, lineup.ongoing)
        assertEquals(RingAlert.CALL_WAITING_TONE, lineup.alert)
    }

    @Test
    fun callWaitingWithOneActiveAndOneHeld_namesTheActiveCallAsOngoing() {
        val heldC = call("3", CallSimpleState.HOLDING)
        val lineup = CallLineup.of(listOf(heldC, activeA, ringingB))
        assertEquals(ringingB, lineup.primary)
        assertEquals(activeA, lineup.ongoing)
    }

    @Test
    fun answeredSecondCall_putsTheFirstInTheHeldBanner() {
        val activeB = ringingB.copy(state = CallSimpleState.ACTIVE)
        val heldA = activeA.copy(state = CallSimpleState.HOLDING)
        val lineup = CallLineup.of(listOf(heldA, activeB))
        assertEquals(activeB, lineup.primary)
        assertEquals(heldA, lineup.held)
        assertNull(lineup.ongoing)
        assertEquals(RingAlert.NONE, lineup.alert)
    }

    @Test
    fun firstCallEndsWhileSecondRings_fullRingtoneTakesOver() {
        val endedA = activeA.copy(state = CallSimpleState.DISCONNECTED)
        val lineup = CallLineup.of(listOf(endedA, ringingB))
        assertEquals(ringingB, lineup.primary)
        assertNull(lineup.ongoing)
        assertEquals(RingAlert.RINGTONE, lineup.alert)
    }

    @Test
    fun outgoingCallStillDialling_staysAheadOfNothingElse() {
        val dialling = call("1", CallSimpleState.DIALING)
        val lineup = CallLineup.of(listOf(dialling))
        assertEquals(dialling, lineup.primary)
        assertEquals(RingAlert.NONE, lineup.alert)
    }

    @Test
    fun conferenceLegs_areRepresentedByTheConference() {
        val conference = activeA.copy(isConference = true, childCount = 2)
        val leg = call("9", CallSimpleState.ACTIVE, hasParent = true)
        val lineup = CallLineup.of(listOf(leg, conference))
        assertEquals(conference, lineup.primary)
    }

    @Test
    fun callWaitingDuringAConference_waitsOnTheConference() {
        val conference = activeA.copy(isConference = true, childCount = 2)
        val leg = call("9", CallSimpleState.ACTIVE, hasParent = true)
        val lineup = CallLineup.of(listOf(leg, conference, ringingB))
        assertEquals(ringingB, lineup.primary)
        assertEquals(conference, lineup.ongoing)
    }

    @Test
    fun callWaiting_offersHoldAndAnswerWhenTheCallInProgressCanBeHeld() {
        val holdable = activeA.copy(canHold = true)
        assertTrue(CallLineup.of(listOf(holdable, ringingB)).waiting!!.canHoldAndAnswer)
    }

    @Test
    fun callWaiting_noHoldAndAnswerWhenTheCallInProgressCannotBeHeld() {
        assertFalse(CallLineup.of(listOf(activeA, ringingB)).waiting!!.canHoldAndAnswer)
    }

    @Test
    fun callWaiting_answerIsEnoughWhenTheOnlyOtherCallIsAlreadyOnHold() {
        val heldA = call("1", CallSimpleState.HOLDING)
        assertTrue(CallLineup.of(listOf(heldA, ringingB)).waiting!!.canHoldAndAnswer)
    }

    @Test
    fun callWaiting_noHoldAndAnswerWhenAnotherCallIsAlreadyOnHold() {
        // Android allows one held call: holding A as well isn't possible.
        val holdableA = activeA.copy(canHold = true)
        val heldC = call("3", CallSimpleState.HOLDING)
        assertFalse(CallLineup.of(listOf(heldC, holdableA, ringingB)).waiting!!.canHoldAndAnswer)
    }

    @Test
    fun noCallWaiting_noWaitingDetails() {
        assertNull(CallLineup.of(listOf(ringingB)).waiting)
        assertNull(CallLineup.of(listOf(activeA)).waiting)
    }
}
