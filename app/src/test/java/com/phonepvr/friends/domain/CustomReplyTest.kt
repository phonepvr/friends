package com.phonepvr.friends.domain

import com.phonepvr.friends.domain.quickreply.CustomReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomReplyTest {

    private val writing = CustomReply.Writing(callId = "call-1", number = "+15550100", text = "")

    @Test
    fun start_opensAnEmptyDraftForThatCall() {
        assertEquals(writing, CustomReply.start(callId = "call-1", number = "+15550100"))
    }

    @Test
    fun start_withHiddenNumber_keepsNoNumber() {
        assertEquals(null, CustomReply.start(callId = "call-1", number = " ").number)
    }

    @Test
    fun blankDraft_cannotBeSent() {
        assertFalse(writing.copy(text = "  ").canSend)
        assertTrue(writing.copy(text = "Driving, 10 min").canSend)
    }

    @Test
    fun callStopsRinging_keepsTheTextForMessages() {
        val draft = writing.copy(text = "Driving, 10 min")
        assertEquals(
            CustomReply.CallEnded(number = "+15550100", text = "Driving, 10 min"),
            draft.afterCallStoppedRinging(),
        )
    }

    @Test
    fun callStopsRinging_withNothingTyped_justCloses() {
        assertEquals(CustomReply.Closed, writing.copy(text = " ").afterCallStoppedRinging())
    }

    @Test
    fun callEnded_offersMessagesOnlyWithANumber() {
        assertTrue(CustomReply.CallEnded(number = "+15550100", text = "Hi").canOpenMessages)
        assertFalse(CustomReply.CallEnded(number = null, text = "Hi").canOpenMessages)
    }

    @Test
    fun onlyClosed_letsTheCallScreenFinish() {
        assertTrue(writing.holdsScreenOpen)
        assertTrue(CustomReply.CallEnded(number = null, text = "Hi").holdsScreenOpen)
        assertFalse(CustomReply.Closed.holdsScreenOpen)
    }
}
