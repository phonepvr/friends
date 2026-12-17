package com.phonepvr.friends.ui.incall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.phonepvr.friends.domain.quickreply.CustomReply

/**
 * "Write your own…" from the decline sheet. While [reply] is
 * [CustomReply.Writing] the call is still ringing (silently) and Send
 * rejects it with the text. If the call stops ringing first the sheet turns
 * into [CustomReply.CallEnded], which keeps the text and offers the SMS app.
 * Shown from [InCallActivity] rather than the incoming controls, because
 * those leave the screen the moment the call ends.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomReplySheet(
    reply: CustomReply,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onOpenMessages: (number: String, text: String) -> Unit,
    onClose: () -> Unit,
) {
    if (reply == CustomReply.Closed) return
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (reply) {
                is CustomReply.Writing -> Writing(reply, onTextChange, onSend)
                is CustomReply.CallEnded -> CallEnded(reply, onOpenMessages, onClose)
                CustomReply.Closed -> Unit
            }
        }
    }
}

@Composable
private fun Writing(
    reply: CustomReply.Writing,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Text("Reply and decline", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = reply.text,
        onValueChange = onTextChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus),
        placeholder = { Text("Your message") },
        minLines = 2,
    )
    Button(
        onClick = onSend,
        enabled = reply.canSend,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Send and decline") }
}

@Composable
private fun CallEnded(
    reply: CustomReply.CallEnded,
    onOpenMessages: (number: String, text: String) -> Unit,
    onClose: () -> Unit,
) {
    Text("Call ended", style = MaterialTheme.typography.titleMedium)
    Text(
        text = if (reply.canOpenMessages) {
            "Your message wasn't sent. Open it in Messages to send it as a text."
        } else {
            "Your message wasn't sent. The caller's number is hidden, so there's " +
                "nowhere to text it."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text("“${reply.text}”", style = MaterialTheme.typography.bodyLarge)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onClose) { Text("Close") }
        val number = reply.number
        if (number != null) {
            Button(onClick = { onOpenMessages(number, reply.text) }) {
                Text("Open in Messages")
            }
        }
    }
}
