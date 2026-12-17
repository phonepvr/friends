package com.phonepvr.friends.ui.people

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.phonepvr.friends.ui.components.Haptic
import com.phonepvr.friends.ui.components.rememberHaptics
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonepvr.friends.domain.cadence.CadenceState
import com.phonepvr.friends.domain.cadence.CadenceStatus
import com.phonepvr.friends.domain.quotes.Quote
import com.phonepvr.friends.ui.components.FabClearance
import com.phonepvr.friends.ui.components.PersonAvatar
import com.phonepvr.friends.ui.tooltips.CoachMarkBanner
import com.phonepvr.friends.ui.tooltips.Tooltips

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleListScreen(
    onOpenPerson: (Long) -> Unit,
    onImportContacts: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBackup: () -> Unit,
    bottomBar: @Composable () -> Unit,
    viewModel: PeopleListViewModel = hiltViewModel(),
) {
    val people by viewModel.people.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val showBackupNudge by viewModel.showBackupNudge.collectAsStateWithLifecycle()
    val todayQuote by viewModel.todayQuote.collectAsStateWithLifecycle()
    val dismissedTooltips by viewModel.dismissedTooltips.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    var confirmRemove by remember { mutableStateOf(false) }
    val snackbarState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()

    // Back leaves selection mode before it leaves the tab.
    BackHandler(enabled = selection.active) { viewModel.clearSelection() }

    if (confirmRemove && selection.active) {
        val count = selection.count
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(if (count == 1) "Remove 1 bond?" else "Remove $count bonds?") },
            text = {
                Text(
                    "Their history in Bondwidth (logged calls, notes and check-ins) " +
                        "is deleted. Your contacts are not changed.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    haptics.perform(Haptic.Reject)
                    viewModel.removeSelected { removed ->
                        scope.launch {
                            snackbarState.showSnackbar(
                                if (removed == 1) "1 bond removed" else "$removed bonds removed",
                            )
                        }
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        topBar = {
            if (selection.active) {
                TopAppBar(
                    title = { Text("${selection.count} selected") },
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel selection")
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::selectAllShown) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(onClick = { confirmRemove = true }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Remove selected bonds",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("Bondwidth") },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    },
                )
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbarState) },
        floatingActionButton = {
            // The single way to add a bond is to pick from your contacts —
            // there's no free-form manual entry, so the bond always maps to a
            // real contact (smoother, and keeps names/photos in sync).
            if (!selection.active) {
                FloatingActionButton(onClick = onImportContacts) {
                    Icon(Icons.Filled.Add, contentDescription = "Add a bond from contacts")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            if (showBackupNudge) {
                BackupNudgeBanner(
                    onOpenBackup = onOpenBackup,
                    onDismiss = viewModel::dismissBackupNudge,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onSearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                label = { Text("Search") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
            )
            BondsGrid(
                people = people,
                todayQuote = todayQuote,
                dismissedTooltips = dismissedTooltips,
                selectedIds = selection.ids,
                onShuffleQuote = viewModel::shuffleQuote,
                onDismissTooltip = viewModel::dismissTooltip,
                // In selection mode a tap adds or drops the bond.
                onClickPerson = { id ->
                    if (selection.active) viewModel.toggleSelection(id) else onOpenPerson(id)
                },
                onLongPressPerson = { id ->
                    haptics.perform(Haptic.LongPress)
                    viewModel.toggleSelection(id)
                },
            )
        }
    }
}

/** The Bonds grid: today's quote, the widget tip, then one card per bond. */
@Composable
internal fun BondsGrid(
    people: List<PersonListItem>,
    todayQuote: Quote?,
    dismissedTooltips: Set<String>,
    selectedIds: Set<Long>,
    onShuffleQuote: () -> Unit,
    onDismissTooltip: (String) -> Unit,
    onClickPerson: (Long) -> Unit,
    onLongPressPerson: (Long) -> Unit,
) {
    // Adaptive column count: 2 on phones, more on wider tablets /
    // foldables / landscape, derived from the current window width.
    // Re-flows on rotation via LocalConfiguration. Never below 2 so
    // small screens are unchanged.
    val gridColumns = maxOf(2, LocalConfiguration.current.screenWidthDp / 180)
    LazyVerticalGrid(
        columns = GridCells.Fixed(gridColumns),
        modifier = Modifier.fillMaxSize(),
        // Extra room at the bottom so the last card scrolls clear of the
        // add-bond button.
        contentPadding = PaddingValues(
            start = 12.dp,
            top = 8.dp,
            end = 12.dp,
            bottom = FabClearance,
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        todayQuote?.let { quote ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                QuoteCard(quote = quote, onShuffle = onShuffleQuote)
            }
        }
        if (Tooltips.WIDGET !in dismissedTooltips) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                CoachMarkBanner(
                    tipId = Tooltips.WIDGET,
                    text = "Long-press your home screen to drop a Bondwidth widget — " +
                        "upcoming events and check-ins at a glance.",
                    dismissed = dismissedTooltips,
                    onDismiss = onDismissTooltip,
                )
            }
        }
        if (people.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState()
            }
        } else {
            items(people, key = { it.person.person.id }) { item ->
                val id = item.person.person.id
                PersonCard(
                    item = item,
                    selected = id in selectedIds,
                    onClick = { onClickPerson(id) },
                    onLongPress = { onLongPressPerson(id) },
                )
            }
        }
    }
}

@Composable
private fun QuoteCard(quote: Quote, onShuffle: () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = quote.text, style = MaterialTheme.typography.bodyLarge)
                quote.attribution?.let { attribution ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "— $attribution",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onShuffle) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Shuffle quote",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonCard(
    item: PersonListItem,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CardDefaults.elevatedShape)
                } else {
                    Modifier
                },
            )
            .semantics { this.selected = selected }
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = "Select",
                onLongClick = onLongPress,
            ),
        colors = if (selected) {
            CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.elevatedCardColors()
        },
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PersonAvatar(
                    photoRelativePath = item.person.person.photoRelativePath,
                    displayName = item.person.person.displayName,
                    diameter = 56.dp,
                )
                Text(
                    text = item.person.person.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                CadenceSubtitle(item.cadence)
                if (item.contactUnlinked) {
                    Text(
                        text = "Contact unlinked",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun CadenceSubtitle(cadence: CadenceStatus) {
    val (text, color) = when (cadence.state) {
        CadenceState.OVERDUE ->
            ("Overdue by ${-(cadence.daysUntilDue ?: 0)}d" to MaterialTheme.colorScheme.error)
        CadenceState.DUE_SOON ->
            ("Due in ${cadence.daysUntilDue ?: 0}d" to MaterialTheme.colorScheme.tertiary)
        CadenceState.ON_TRACK ->
            ("On track · ${cadence.daysSinceLastContact ?: 0}d ago" to
                MaterialTheme.colorScheme.primary)
        CadenceState.NEVER_CONTACTED ->
            ("Not yet" to MaterialTheme.colorScheme.primary)
        CadenceState.NOT_TRACKED ->
            ("No cadence" to MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun BackupNudgeBanner(
    onOpenBackup: () -> Unit,
    onDismiss: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onOpenBackup)
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Time to back up", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "It's been a while since your last backup.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenBackup) { Text("Back up") }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss")
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Your circle is empty.", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Tap + to pick the people from your contacts you'd like to " +
                "stay in touch with.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
