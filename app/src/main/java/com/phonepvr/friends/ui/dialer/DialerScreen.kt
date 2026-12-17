package com.phonepvr.friends.ui.dialer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextOverflow
import com.phonepvr.friends.data.db.entity.FavouriteContactEntity
import com.phonepvr.friends.data.dialer.CallPlacer
import com.phonepvr.friends.domain.model.CallType
import com.phonepvr.friends.ui.components.CallTypeBadge
import com.phonepvr.friends.ui.components.FabClearance
import com.phonepvr.friends.ui.components.Haptic
import com.phonepvr.friends.ui.components.PersonAvatar
import com.phonepvr.friends.ui.components.rememberHaptics
import com.phonepvr.friends.ui.permissions.CallLogAccessPolicy
import com.phonepvr.friends.ui.permissions.CallLogAccessRoute
import com.phonepvr.friends.ui.permissions.PermissionRationaleSheet
import com.phonepvr.friends.ui.permissions.RestrictedDialerSettingsDialog
import com.phonepvr.friends.ui.permissions.rememberCallLogAccess
import com.phonepvr.friends.ui.permissions.rememberPhoneAppRoleRequest
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialerScreen(
    onOpenContact: (Long) -> Unit,
    onOpenDialpad: () -> Unit,
    onOpenHistory: (number: String) -> Unit,
    onSaveNumber: (number: String) -> Unit,
    bottomBar: @Composable () -> Unit,
    viewModel: DialerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val showPhoneAppBanner by viewModel.showPhoneAppBanner.collectAsStateWithLifecycle()
    val isPhoneApp by viewModel.phoneApp.collectAsStateWithLifecycle()

    // The user may change the phone app in system Settings and come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPhoneAppRole() }

    var hasCallLog by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALL_LOG,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasContacts by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasCallPhone by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CALL_PHONE,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    // Becoming the phone app (banner, Settings) grants these without a prompt we
    // see, and they can change in system Settings: re-read them on every return.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        fun granted(permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        hasCallLog = granted(Manifest.permission.READ_CALL_LOG)
        hasContacts = granted(Manifest.permission.READ_CONTACTS)
        hasCallPhone = granted(Manifest.permission.CALL_PHONE)
    }
    var showRationale by remember { mutableStateOf(false) }
    var pendingCallNumber by remember { mutableStateOf<String?>(null) }

    // Shows the SIM chooser first on a multi-SIM device with no default;
    // single-SIM users dial straight through.
    val simLauncher = rememberSimCallLauncher(
        accounts = viewModel::callCapableAccounts,
        needsChoice = viewModel::needsSimChoice,
        call = { number, account ->
            val result = viewModel.place(number, account)
            if (result == CallPlacer.PlaceResult.NO_PERMISSION) {
                scope.launch { snackbarState.showSnackbar("Grant Call permission to dial.") }
            }
        },
    )

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        hasCallLog = grants[Manifest.permission.READ_CALL_LOG] == true || hasCallLog
        hasContacts = grants[Manifest.permission.READ_CONTACTS] == true || hasContacts
        hasCallPhone = grants[Manifest.permission.CALL_PHONE] == true || hasCallPhone
        viewModel.onPermissionState(hasCallLog, hasContacts)
        pendingCallNumber?.let { number ->
            pendingCallNumber = null
            if (hasCallPhone) simLauncher.launch(number)
        }
    }

    LaunchedEffect(hasCallLog, hasContacts) {
        viewModel.onPermissionState(hasCallLog, hasContacts)
    }

    if (showRationale) {
        // Call log only while Bondwidth is the phone app (Google Play's Call Log
        // policy); otherwise the recents area offers the role instead.
        val phoneApp = viewModel.refreshPhoneAppRole()
        PermissionRationaleSheet(
            title = "A few phone permissions",
            body = if (phoneApp) {
                "Bondwidth needs: read access to your call log (to show " +
                    "recents), read access to your contacts (to label the " +
                    "numbers), and permission to place calls when you tap one. " +
                    "All on-device."
            } else {
                "Bondwidth needs: read access to your contacts (to label the " +
                    "numbers) and permission to place calls when you tap one. " +
                    "All on-device."
            },
            manualFallback = "If you decline, this tab still opens but " +
                "stays empty until you grant access in system settings.",
            grantLabel = "Grant access",
            manualLabel = "Not now",
            onGrant = {
                showRationale = false
                permissionLauncher.launch(
                    CallLogAccessPolicy.requestable(
                        listOf(
                            Manifest.permission.READ_CALL_LOG,
                            Manifest.permission.READ_CONTACTS,
                            Manifest.permission.CALL_PHONE,
                        ),
                        isPhoneApp = phoneApp,
                    ).toTypedArray(),
                )
            },
            onManualFallback = { showRationale = false },
            onDismiss = { showRationale = false },
        )
    }

    var lastDialedNumber by remember { mutableStateOf<String?>(null) }
    val placeCall: (String) -> Unit = { number ->
        lastDialedNumber = number
        if (hasCallPhone) {
            simLauncher.launch(number)
        } else {
            pendingCallNumber = number
            showRationale = true
        }
    }

    var sheetEntry by remember { mutableStateOf<RecentEntry?>(null) }
    var editingFavourites by remember { mutableStateOf(false) }
    var numberPicker by remember { mutableStateOf<CallTarget.Pick?>(null) }
    var confirmDeleteEntry by remember { mutableStateOf<RecentEntry?>(null) }

    // The banner's "Make it the phone app" (Block runs its own request in NumberActions).
    var showRestrictedDialog by remember { mutableStateOf(false) }
    val requestPhoneApp = rememberPhoneAppRoleRequest(
        makeRequestIntent = viewModel::makePhoneAppRoleIntent,
        isPhoneApp = viewModel::refreshPhoneAppRole,
        onRefused = { showRestrictedDialog = true },
    )

    // Deleting a call writes to the log: get WRITE_CALL_LOG through the
    // phone-app gate, then delete the confirmed call.
    val withWriteCallLog = rememberCallLogAccess(Manifest.permission.WRITE_CALL_LOG)

    numberPicker?.let { pick ->
        NumberPickerSheet(
            pick = pick,
            onPick = { number ->
                numberPicker = null
                placeCall(number)
            },
            onDismiss = { numberPicker = null },
        )
    }

    if (showRestrictedDialog) {
        RestrictedDialerSettingsDialog(
            onDismiss = { showRestrictedDialog = false },
            onOpenAppInfo = {
                runCatching { context.startActivity(viewModel.makeAppInfoIntent()) }
            },
            onOpenDefaultApps = {
                runCatching { context.startActivity(viewModel.makeDefaultAppsSettingsIntent()) }
            },
        )
    }

    if (editingFavourites) {
        if (state.favourites.isEmpty()) {
            // Last favourite removed: nothing left to edit.
            LaunchedEffect(Unit) { editingFavourites = false }
        } else {
            EditFavouritesSheet(
                favourites = state.favourites,
                photoByLookupKey = state.favouritePhotoByLookupKey,
                onReorder = viewModel::reorderFavourites,
                onRemove = viewModel::removeFavourite,
                onDismiss = { editingFavourites = false },
            )
        }
    }

    // Long-press on a call or a search result: the same sheet the dialpad's
    // contact matches use.
    NumberActions(
        entry = sheetEntry,
        onDismiss = { sheetEntry = null },
        onCall = placeCall,
        onOpenContact = onOpenContact,
        onSaveNumber = onSaveNumber,
        snackbarState = snackbarState,
        onDelete = { entry -> confirmDeleteEntry = entry },
    )

    confirmDeleteEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmDeleteEntry = null },
            title = { Text("Delete this call?") },
            text = {
                Text(
                    "Remove this call with ${entry.displayName ?: entry.number} from " +
                        "your call log. This can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = entry.id
                    confirmDeleteEntry = null
                    withWriteCallLog { viewModel.deleteCall(id) }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteEntry = null }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Calls") }) },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbarState) { Snackbar(it) } },
        floatingActionButton = {
            // Scale-in animation on mount makes the FAB feel less abrupt.
            AnimatedVisibility(
                visible = true,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                FloatingActionButton(onClick = onOpenDialpad) {
                    Icon(Icons.Filled.Dialpad, contentDescription = "Open dialpad")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            // A failed call attempt surfaces a persistent, dismissible banner.
            // (The old behaviour flashed a snackbar that auto-dismissed before
            // it could be read.) Retry re-dials the last attempted number.
            state.placeError?.let { msg ->
                DialerErrorBanner(
                    message = msg,
                    onRetry = lastDialedNumber?.let { number -> { placeCall(number) } },
                    onDismiss = { viewModel.dismissPlaceError() },
                )
            }
            if (showPhoneAppBanner) {
                PhoneAppBanner(
                    onMakePhoneApp = requestPhoneApp,
                    onDismiss = viewModel::dismissPhoneAppBanner,
                )
            }
            // In-tab contact search: visible whenever contacts are readable,
            // so users can call by name without opening the dialpad. While the
            // query is non-empty, search results replace the recents list.
            if (hasContacts) {
                DialerSearchBar(
                    query = state.query,
                    onQueryChange = viewModel::onQueryChange,
                )
            }
            if (hasCallLog && state.query.isBlank()) {
                RecentsFilterRow(selected = state.filter, onSelect = viewModel::onFilterChange)
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            // Crossfade between the permission gate and the recents list —
            // smoother than a hard swap after the user grants access.
            Crossfade(
                targetState = hasCallLog,
                label = "calls-permission",
            ) { granted ->
                if (!granted) {
                    // Only the phone app may ask for call-log access, so outside
                    // the role the way in is becoming the phone app.
                    when (
                        CallLogAccessPolicy.route(
                            granted = false,
                            isPhoneApp = isPhoneApp,
                            canBecomePhoneApp = viewModel.canBecomePhoneApp,
                        )
                    ) {
                        CallLogAccessRoute.ASK_TO_BECOME_PHONE_APP -> EmptyArea(
                            message = "Make Bondwidth your phone app to see your recents here.",
                            actionLabel = "Make it the phone app",
                            onAction = requestPhoneApp,
                        )
                        CallLogAccessRoute.UNAVAILABLE -> EmptyArea(
                            message = "Recents need Bondwidth to be the phone app, " +
                                "which this device doesn't support.",
                        )
                        else -> EmptyArea(
                            message = "Bondwidth needs the call-log permission to show your recents.",
                            actionLabel = "Grant access",
                            onAction = { showRationale = true },
                        )
                    }
                } else if (state.query.isNotBlank()) {
                    ContactSearchResults(
                        results = state.contactResults,
                        onCallResult = { result ->
                            // Route through the same resolver recents use: it
                            // loads the contact's real numbers by id and either
                            // dials directly or surfaces the picker. Reuses the
                            // synthesized RecentEntry so there's one code path.
                            scope.launch {
                                val target = viewModel.resolveCallTarget(
                                    result.toRecentEntry(),
                                )
                                when (target) {
                                    is CallTarget.Direct -> placeCall(target.number)
                                    is CallTarget.Pick -> numberPicker = target
                                }
                            }
                        },
                        onOpenContact = onOpenContact,
                        onLongPress = { result ->
                            // The existing sheet (Call / Message / WhatsApp /
                            // Signal / Copy / View / Block) works as-is.
                            haptics.perform(Haptic.LongPress)
                            sheetEntry = result.toRecentEntry()
                        },
                    )
                } else {
                    RecentsContent(
                        state = state,
                        onCallEntry = { entry ->
                            // Resolve which number to dial; multi-number
                            // contacts with no default tagged surface a picker.
                            scope.launch {
                                val target = viewModel.resolveCallTarget(entry)
                                when (target) {
                                    is CallTarget.Direct -> placeCall(target.number)
                                    is CallTarget.Pick -> numberPicker = target
                                }
                            }
                        },
                        onOpenHistory = onOpenHistory,
                        onOpenContact = onOpenContact,
                        onAddToContacts = onSaveNumber,
                        onCallFavourite = { fav -> placeCall(fav.primaryNumber) },
                        onEditFavourites = {
                            haptics.perform(Haptic.LongPress)
                            editingFavourites = true
                        },
                        onLongPress = { entry ->
                            haptics.perform(Haptic.LongPress)
                            sheetEntry = entry
                        },
                    )
                }
            }
            }
        }
    }
}

/**
 * A search result reuses the recents row's machinery (long-press sheet +
 * call resolver) by presenting itself as a synthetic RecentEntry. Only the
 * identity fields matter here; the call-type/timestamp/duration are unused
 * for these paths.
 */
private fun ContactSearchResult.toRecentEntry(): RecentEntry = RecentEntry(
    number = primaryNumber.orEmpty(),
    displayName = displayName,
    contactId = contactId,
    isTracked = isTracked,
    photoRelativePath = photoRelativePath,
    photoUri = photoUri,
    type = CallType.OUTGOING,
    timestampMillis = 0L,
    durationSeconds = 0L,
)

@Composable
internal fun RecentsContent(
    state: DialerUiState,
    onCallEntry: (RecentEntry) -> Unit,
    onOpenHistory: (String) -> Unit,
    onOpenContact: (Long) -> Unit,
    onAddToContacts: (String) -> Unit,
    onCallFavourite: (FavouriteContactEntity) -> Unit,
    onEditFavourites: () -> Unit,
    onLongPress: (RecentEntry) -> Unit,
) {
    if (!state.recentsLoaded && state.favourites.isEmpty()) {
        EmptyArea(message = "Loading…")
        return
    }
    // Favourites belong to the unfiltered view; a filter shows just those calls.
    val showFavourites = state.filter == RecentsFilter.ALL && state.favourites.isNotEmpty()
    if (state.recents.isEmpty() && !showFavourites) {
        EmptyArea(message = state.filter.emptyMessage)
        return
    }
    // Room below the last call so it scrolls clear of the dialpad button.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = FabClearance),
    ) {
        if (showFavourites) {
            item(key = "__favourites_strip", contentType = "favourites") {
                FavouritesStrip(
                    favourites = state.favourites,
                    photoByLookupKey = state.favouritePhotoByLookupKey,
                    onCallFavourite = onCallFavourite,
                    onEdit = onEditFavourites,
                )
            }
        }
        itemsIndexed(
            items = state.recents,
            key = { index, entry -> RecentsList.key(entry, index) },
            contentType = { _, _ -> "recent" },
        ) { _, entry ->
            RecentRow(
                entry = entry,
                onCall = { onCallEntry(entry) },
                onOpenHistory = { onOpenHistory(entry.number) },
                onOpenContact = entry.contactId
                    ?.let { id -> { onOpenContact(id) } }
                    ?: { onOpenHistory(entry.number) },
                onAddToContacts = { onAddToContacts(entry.number) },
                onLongPress = { onLongPress(entry) },
            )
        }
    }
}

@Composable
private fun DialerSearchBar(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        placeholder = { Text("Search contacts by name or number") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                }
            }
        } else {
            null
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactSearchResults(
    results: List<ContactSearchResult>,
    onCallResult: (ContactSearchResult) -> Unit,
    onOpenContact: (Long) -> Unit,
    onLongPress: (ContactSearchResult) -> Unit,
) {
    if (results.isEmpty()) {
        EmptyArea(message = "No matching contacts.")
        return
    }
    // Room below the last result so its call button scrolls clear of the
    // dialpad button instead of sitting underneath it.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = FabClearance),
    ) {
        items(items = results, key = { it.contactId }, contentType = { "search" }) { r ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { onOpenContact(r.contactId) },
                        onLongClick = { onLongPress(r) },
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PersonAvatar(
                    photoRelativePath = r.photoRelativePath,
                    displayName = r.displayName,
                    photoUri = r.photoUri,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = r.displayName, style = MaterialTheme.typography.bodyLarge)
                    r.primaryNumber?.takeIf { it.isNotBlank() }?.let { number ->
                        Text(
                            text = number,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { onCallResult(r) }) {
                    Icon(Icons.Filled.Call, contentDescription = "Call ${r.displayName}")
                }
            }
        }
    }
}

@Composable
private fun FavouritesStrip(
    favourites: List<FavouriteContactEntity>,
    photoByLookupKey: Map<String, String>,
    onCallFavourite: (FavouriteContactEntity) -> Unit,
    onEdit: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Favourites",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            // Reorder / remove. Long-pressing a favourite opens the same sheet.
            TextButton(onClick = onEdit) { Text("Edit") }
        }
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(
                items = favourites,
                key = { it.lookupKey },
                contentType = { "fav" },
            ) { fav ->
                FavouriteTile(
                    fav = fav,
                    photoUri = photoByLookupKey[fav.lookupKey],
                    onClick = { onCallFavourite(fav) },
                    onLongClick = onEdit,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavouriteTile(
    fav: FavouriteContactEntity,
    photoUri: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = "Edit favourites",
                onLongClick = onLongClick,
            )
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PersonAvatar(
            photoRelativePath = fav.photoRelativePath,
            displayName = fav.displayName,
            diameter = 56.dp,
            photoUri = photoUri,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = fav.displayName,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    entry: RecentEntry,
    onCall: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenContact: () -> Unit,
    onAddToContacts: () -> Unit,
    onLongPress: () -> Unit,
) {
    val hasNumber = entry.number.isNotBlank()
    // Four touch zones — avatar opens the contact card, the middle column
    // opens the call history (long-press = action sheet), the "+" saves an
    // unknown number, and the call button dials with multi-number picker
    // when the contact has more than one and no default is tagged.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.clickable(onClick = onOpenContact),
        ) {
            PersonAvatar(
                photoRelativePath = entry.photoRelativePath,
                displayName = entry.displayName ?: entry.number,
                photoUri = entry.photoUri,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                // A hidden caller has no number to look up, call or act on.
                .combinedClickable(
                    enabled = hasNumber,
                    onClick = onOpenHistory,
                    onLongClick = onLongPress,
                )
                .padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CallTypeBadge(type = entry.type, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = entry.displayName ?: entry.number.ifBlank { PRIVATE_NUMBER },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (entry.type == CallType.MISSED) FontWeight.SemiBold
                    else FontWeight.Normal,
                )
                if (entry.isTracked) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            Text(
                text = secondaryLine(entry),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Unknown numbers get a quick "+" → system's create-new / save-to-existing
        // chooser; known numbers don't need it.
        if (entry.contactId == null && hasNumber) {
            IconButton(onClick = onAddToContacts) {
                Icon(
                    Icons.Filled.PersonAdd,
                    contentDescription = "Add to contacts",
                )
            }
        }
        if (hasNumber) {
            IconButton(onClick = onCall) {
                Icon(Icons.Filled.Call, contentDescription = "Call back")
            }
        }
    }
}

/** What Recents shows for a caller who hid their number. */
private const val PRIVATE_NUMBER = "Private number"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NumberPickerSheet(
    pick: CallTarget.Pick,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                text = "Call ${pick.displayName}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = "Pick a number — tag one as default on the contact " +
                    "to skip this step next time.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            pick.phones.forEach { phone ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(phone.number) }
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Call, contentDescription = null)
                    Spacer(Modifier.width(20.dp))
                    Text(
                        text = phone.number,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }
}

// Cached so we don't allocate a DateFormat per Recents row per recomposition.
// DateFormat instances aren't thread-safe, but Compose recomposition runs on
// the main thread so a single shared instance is fine here.
private val timestampFormat: DateFormat by lazy {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
}

private fun formatTimestamp(millis: Long): String = timestampFormat.format(Date(millis))

/**
 * Second line of a recents row: the dialled number plus the time when we
 * resolved a contact name (so the number is always visible), or just the
 * time for an unknown number that's already shown as the title.
 */
private fun secondaryLine(entry: RecentEntry): String {
    val time = formatTimestamp(entry.timestampMillis).let {
        if (entry.type == CallType.BLOCKED) "Blocked · $it" else it
    }
    return if (entry.displayName != null && entry.number.isNotBlank()) {
        "${entry.number} · $time"
    } else {
        time
    }
}

/**
 * Persistent, dismissible error banner for a failed call attempt. Replaces a
 * self-dismissing snackbar so a placement failure stays visible until the user
 * acts. [onRetry] is null when there's no number to re-dial (no Retry shown).
 */
@Composable
private fun DialerErrorBanner(
    message: String,
    onRetry: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Text("Retry")
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Dismiss error",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyArea(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}
