package com.phonepvr.friends.domain.quickreply

/**
 * A reply typed during an incoming call ("Write your own…" in the decline
 * sheet). Never saved to the quick-reply list: it's a one-off.
 *
 * Telecom can only send the text by rejecting a call that is still
 * ringing. Typing takes long enough for the caller to hang up or the
 * carrier to divert to voicemail, so the draft outlives the call: when the
 * call stops ringing first, the text is kept ([CallEnded]) and the user can
 * hand it to their SMS app instead of losing it.
 */
sealed interface CustomReply {

    /** While true the call screen stays up even though the call has ended. */
    val holdsScreenOpen: Boolean get() = this != Closed

    data object Closed : CustomReply

    /**
     * Typing a reply to the call [callId]. [number] is null when the caller
     * withheld it.
     */
    data class Writing(val callId: String, val number: String?, val text: String) : CustomReply {
        val canSend: Boolean get() = text.isNotBlank()

        /** The call ended, was answered elsewhere, or went to voicemail. */
        fun afterCallStoppedRinging(): CustomReply =
            if (text.isBlank()) Closed else CallEnded(number = number, text = text.trim())
    }

    /** The call stopped ringing before the reply went out. */
    data class CallEnded(val number: String?, val text: String) : CustomReply {
        /** A withheld number has nowhere to send a text to. */
        val canOpenMessages: Boolean get() = number != null
    }

    companion object {
        fun start(callId: String, number: String): Writing =
            Writing(callId = callId, number = number.takeIf { it.isNotBlank() }, text = "")
    }
}
