package com.phonepvr.friends.ui.quickreplies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonepvr.friends.domain.quickreply.QuickReplyCheck
import com.phonepvr.friends.domain.quickreply.checkQuickReply

private const val DUPLICATE_MESSAGE = "You already have this reply"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRepliesScreen(
    onBack: () -> Unit,
    viewModel: QuickRepliesViewModel = hiltViewModel(),
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    // Index of the reply open in the edit dialog, or null when it's closed.
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    val addCheck = checkQuickReply(draft, messages)

    editingIndex?.let { index ->
        val original = messages.getOrNull(index)
        if (original == null) {
            // The reply went away underneath the dialog (e.g. Reset).
            editingIndex = null
        } else {
            EditReplyDialog(
                original = original,
                check = { checkQuickReply(it, messages, editingIndex = index) },
                onSave = { text ->
                    viewModel.edit(index, text)
                    editingIndex = null
                },
                onDismiss = { editingIndex = null },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Quick replies") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Shown on a long-press of Reject during an incoming call, so " +
                        "you can decline and send a brief text in one tap.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add a reply", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("e.g. In a meeting, call you in 30") },
                        minLines = 2,
                        isError = addCheck == QuickReplyCheck.Duplicate,
                        supportingText = if (addCheck == QuickReplyCheck.Duplicate) {
                            { Text(DUPLICATE_MESSAGE) }
                        } else {
                            null
                        },
                    )
                    Button(
                        onClick = {
                            viewModel.add(draft)
                            draft = ""
                        },
                        enabled = addCheck is QuickReplyCheck.Ok,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Add") }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Your replies", style = MaterialTheme.typography.titleSmall)
                    OutlinedButton(onClick = viewModel::resetToDefaults) {
                        Text("Reset to defaults")
                    }
                }
            }

            if (messages.isEmpty()) {
                item {
                    Text(
                        text = "No saved replies. Holding Decline still lets you " +
                            "write one during the call.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                // Keyed by position, not text: a backup from before duplicates
                // were refused could hold the same reply twice, and duplicate
                // keys crash a LazyColumn.
                itemsIndexed(messages, key = { index, _ -> index }) { index, msg ->
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClickLabel = "Edit reply") { editingIndex = index },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                Text(msg, style = MaterialTheme.typography.bodyLarge)
                            }
                            Spacer(Modifier.height(0.dp))
                            IconButton(onClick = { viewModel.remove(index) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditReplyDialog(
    original: String,
    check: (String) -> QuickReplyCheck,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Opens focused with the cursor at the end, ready to type.
    var field by remember(original) {
        mutableStateOf(TextFieldValue(original, selection = TextRange(original.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val result = check(field.text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit reply") },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
                minLines = 2,
                isError = result == QuickReplyCheck.Duplicate,
                supportingText = if (result == QuickReplyCheck.Duplicate) {
                    { Text(DUPLICATE_MESSAGE) }
                } else {
                    null
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    // Unchanged text just closes; there is nothing to write.
                    if (result is QuickReplyCheck.Ok) onSave(result.text) else onDismiss()
                },
                enabled = result is QuickReplyCheck.Ok || result == QuickReplyCheck.Unchanged,
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
