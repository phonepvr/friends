package com.phonepvr.friends.domain.quickreply

/**
 * Whether a typed quick reply can be saved. Shared by Add and Edit on the
 * Quick replies screen so both refuse the same things the same way: the
 * list is shown keyed by text, and two identical replies would also show up
 * twice in the decline sheet, so duplicates are refused rather than kept.
 */
sealed interface QuickReplyCheck {
    /** Saveable; [text] is the trimmed reply to store. */
    data class Ok(val text: String) : QuickReplyCheck

    /** Blank after trimming. Removing a reply is the trash icon's job. */
    data object Empty : QuickReplyCheck

    /** Same text as another reply in the list. */
    data object Duplicate : QuickReplyCheck

    /** Editing, and the text is what the reply already says. */
    data object Unchanged : QuickReplyCheck
}

/**
 * Checks [draft] against [existing]. Pass [editingIndex] when editing a
 * reply, so the reply being edited doesn't count as its own duplicate.
 */
fun checkQuickReply(
    draft: String,
    existing: List<String>,
    editingIndex: Int? = null,
): QuickReplyCheck {
    val text = draft.trim()
    if (text.isEmpty()) return QuickReplyCheck.Empty
    if (editingIndex != null && existing.getOrNull(editingIndex)?.trim() == text) {
        return QuickReplyCheck.Unchanged
    }
    val clash = existing.withIndex().any { (i, reply) -> i != editingIndex && reply.trim() == text }
    return if (clash) QuickReplyCheck.Duplicate else QuickReplyCheck.Ok(text)
}

/**
 * The list with the reply at [index] replaced by [draft], in place so the
 * decline sheet keeps its order. Null when there is nothing to save:
 * a bad index, or a draft [checkQuickReply] doesn't accept.
 */
fun applyQuickReplyEdit(existing: List<String>, index: Int, draft: String): List<String>? {
    if (index !in existing.indices) return null
    val check = checkQuickReply(draft, existing, editingIndex = index)
    if (check !is QuickReplyCheck.Ok) return null
    return existing.toMutableList().apply { set(index, check.text) }
}
