package com.phonepvr.friends.domain

import com.phonepvr.friends.domain.quickreply.QuickReplyCheck
import com.phonepvr.friends.domain.quickreply.applyQuickReplyEdit
import com.phonepvr.friends.domain.quickreply.checkQuickReply
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickReplyCheckTest {

    private val replies = listOf("Can't talk now", "In a meeting")

    @Test
    fun newReply_isOkAndTrimmed() {
        assertEquals(QuickReplyCheck.Ok("On my way"), checkQuickReply("  On my way \n", replies))
    }

    @Test
    fun blankReply_isEmpty() {
        assertEquals(QuickReplyCheck.Empty, checkQuickReply("   ", replies))
    }

    @Test
    fun addingAnExistingReply_isDuplicate() {
        assertEquals(QuickReplyCheck.Duplicate, checkQuickReply(" In a meeting ", replies))
    }

    @Test
    fun editingToAnotherReplysText_isDuplicate() {
        assertEquals(
            QuickReplyCheck.Duplicate,
            checkQuickReply("In a meeting", replies, editingIndex = 0),
        )
    }

    @Test
    fun editingWithoutChanges_isUnchanged() {
        assertEquals(
            QuickReplyCheck.Unchanged,
            checkQuickReply(" In a meeting", replies, editingIndex = 1),
        )
    }

    @Test
    fun editingToNewText_isOk() {
        assertEquals(
            QuickReplyCheck.Ok("In a meeting, call you at 5"),
            checkQuickReply("In a meeting, call you at 5", replies, editingIndex = 1),
        )
    }

    @Test
    fun applyEdit_replacesInPlaceKeepingOrder() {
        assertEquals(
            listOf("Can't talk now", "Driving"),
            applyQuickReplyEdit(replies, index = 1, draft = "Driving"),
        )
    }

    @Test
    fun applyEdit_rejectsDuplicatesBlanksAndBadIndexes() {
        assertEquals(null, applyQuickReplyEdit(replies, index = 1, draft = "Can't talk now"))
        assertEquals(null, applyQuickReplyEdit(replies, index = 1, draft = " "))
        assertEquals(null, applyQuickReplyEdit(replies, index = 5, draft = "Driving"))
    }
}
