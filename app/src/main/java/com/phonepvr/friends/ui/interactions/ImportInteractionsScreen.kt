package com.phonepvr.friends.ui.interactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonepvr.friends.domain.interactions.InteractionImportSummary

/**
 * Review step before interactions from a file are added: says how many would
 * be added, to how many bonds, and what would be skipped. Adding is the only
 * thing it can do; nothing already in Bondwidth is changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportInteractionsScreen(
    onDone: () -> Unit,
    viewModel: ImportInteractionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import interactions") },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            when (val s = state) {
                ImportInteractionsState.Loading -> CenterStatus("Reading file…", spinner = true)
                ImportInteractionsState.Importing -> CenterStatus("Adding interactions…", spinner = true)
                is ImportInteractionsState.Error -> CenterStatus(s.message, spinner = false)
                is ImportInteractionsState.Preview -> Review(
                    source = s.source,
                    summary = s.summary,
                    onImport = viewModel::confirmImport,
                    onCancel = onDone,
                )
                is ImportInteractionsState.Done -> Finished(summary = s.summary, onDone = onDone)
            }
        }
    }
}

@Composable
private fun Review(
    source: String?,
    summary: InteractionImportSummary,
    onImport: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = if (summary.total == 1) {
                "1 interaction in this file"
            } else {
                "${summary.total} interactions in this file"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        source?.let {
            Text(
                text = "From: $it",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SummaryCard(summary, addedLabel = "To add")
        Text(
            text = "They are added to your bonds' timelines. Nothing already in Bondwidth is " +
                "changed or removed, and no new bonds are created. Importing the same file " +
                "again adds nothing twice.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onImport,
            enabled = summary.added > 0,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when (summary.added) {
                    0 -> "Nothing new to add"
                    1 -> "Add 1 interaction"
                    else -> "Add ${summary.added} interactions"
                },
            )
        }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel")
        }
    }
}

@Composable
private fun Finished(summary: InteractionImportSummary, onDone: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Import complete", style = MaterialTheme.typography.titleMedium)
        SummaryCard(summary, addedLabel = "Added")
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Done") }
    }
}

@Composable
private fun SummaryCard(summary: InteractionImportSummary, addedLabel: String) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CountLine(addedLabel, summary.added, suffix = bondsSuffix(summary.people))
            CountLine("Already imported", summary.duplicates)
            CountLine("No matching bond (skipped)", summary.unmatched)
            if (summary.invalid > 0) CountLine("Invalid (skipped)", summary.invalid)
        }
    }
}

private fun bondsSuffix(people: Int): String? = when (people) {
    0 -> null
    1 -> "for 1 bond"
    else -> "for $people bonds"
}

@Composable
private fun CountLine(label: String, value: Int, suffix: String? = null) {
    Text(
        text = "$label: $value" + (suffix?.let { " $it" } ?: ""),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun CenterStatus(message: String, spinner: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (spinner) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
