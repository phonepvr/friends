package com.phonepvr.friends.ui.dialer

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phonepvr.friends.data.calllog.CallLogWriter
import com.phonepvr.friends.data.contacts.BondIndex
import com.phonepvr.friends.data.contacts.ContactPhone
import com.phonepvr.friends.data.contacts.ContactSearch
import com.phonepvr.friends.data.contacts.DeviceContact
import com.phonepvr.friends.data.contacts.SystemContactsRepository
import com.phonepvr.friends.data.db.dao.PersonDao
import com.phonepvr.friends.data.db.entity.FavouriteContactEntity
import com.phonepvr.friends.data.dialer.CallPlacer
import com.phonepvr.friends.data.dialer.RecentsRepository
import com.phonepvr.friends.data.dialer.T9
import com.phonepvr.friends.data.repository.FavouritesRepository
import com.phonepvr.friends.data.settings.SettingsRepository
import com.phonepvr.friends.domain.model.CallType
import com.phonepvr.friends.role.DialerRoleManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class RecentEntry(
    val number: String,
    val displayName: String?,
    val contactId: Long?,
    val isTracked: Boolean,
    val photoRelativePath: String?,
    /** System contact photo URI, shown when there's no local bonded copy. */
    val photoUri: String?,
    val type: CallType,
    val timestampMillis: Long,
    val durationSeconds: Long,
    /** Provider call-log _ID for deletion; 0 for synthetic (search-result) entries. */
    val id: Long = 0L,
)

/**
 * A contact surfaced by the in-tab search. Carries enough to call directly
 * (primary or all numbers) and to reuse the existing long-press sheet via a
 * synthetic RecentEntry.
 */
data class ContactSearchResult(
    val contactId: Long,
    val lookupKey: String,
    val displayName: String,
    val primaryNumber: String?,
    val allNumbers: List<String>,
    val isTracked: Boolean,
    val photoRelativePath: String?,
    val photoUri: String?,
)

data class DialerUiState(
    val recents: List<RecentEntry> = emptyList(),
    val recentsLoaded: Boolean = false,
    val favourites: List<FavouriteContactEntity> = emptyList(),
    /** Live system photo URI per favourite lookupKey, for the strip avatars. */
    val favouritePhotoByLookupKey: Map<String, String> = emptyMap(),
    val placeError: String? = null,
    /** Current contact-search query (empty = no search). */
    val query: String = "",
    /** Contact-search results, populated whenever [query] is non-empty. */
    val contactResults: List<ContactSearchResult> = emptyList(),
    /** Selected chip at the top of the tab; [recents] is already filtered by it. */
    val filter: RecentsFilter = RecentsFilter.ALL,
)

/**
 * Decides which number a "call back" tap should dial when the row maps
 * to a saved contact. Direct = call this number now; Pick = the user
 * has more than one number with no default tagged, so show a picker.
 */
sealed interface CallTarget {
    data class Direct(val number: String) : CallTarget
    data class Pick(val displayName: String, val phones: List<ContactPhone>) : CallTarget
}

/** Two address-book indexes built together in one pass over the contacts list. */
private data class ContactsIndex(
    val byPhoneSuffix: Map<String, DeviceContact>,
    val photoByLookupKey: Map<String, String>,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DialerViewModel @Inject constructor(
    private val systemContactsRepository: SystemContactsRepository,
    recentsRepository: RecentsRepository,
    personDao: PersonDao,
    private val favouritesRepository: FavouritesRepository,
    private val callPlacer: CallPlacer,
    private val callLogWriter: CallLogWriter,
    private val dialerRoleManager: DialerRoleManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    // Whether Bondwidth is the phone app. A call started from here shows the phone
    // app's call screen, and only the phone app may block numbers, so the tab says
    // so when it isn't. Re-read on every resume: the user may change it in Settings.
    private val isPhoneApp = MutableStateFlow(dialerRoleManager.isDefaultDialer())

    /** Whether Bondwidth is the phone app; call-log access is only asked for while it is. */
    val phoneApp: StateFlow<Boolean> = isPhoneApp

    // No banner where Android has no phone-app role (e.g. a tablet that can't call).
    val canBecomePhoneApp = dialerRoleManager.isRoleAvailable()

    /** True when Bondwidth isn't the phone app and the user hasn't dismissed the banner. */
    val showPhoneAppBanner: StateFlow<Boolean> = combine(
        isPhoneApp,
        settingsRepository.settings.map { PHONE_APP_BANNER_ID in it.dismissedTooltipIds },
    ) { phoneApp, dismissed -> canBecomePhoneApp && !phoneApp && !dismissed }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Re-reads the phone-app role; returns whether Bondwidth holds it now. */
    fun refreshPhoneAppRole(): Boolean {
        val phoneApp = dialerRoleManager.isDefaultDialer()
        isPhoneApp.value = phoneApp
        return phoneApp
    }

    fun dismissPhoneAppBanner() {
        viewModelScope.launch { settingsRepository.dismissTooltip(PHONE_APP_BANNER_ID) }
    }

    fun makePhoneAppRoleIntent(): Intent? = dialerRoleManager.makeAcquireRoleIntent()

    fun makeAppInfoIntent(): Intent = dialerRoleManager.makeAppInfoIntent()

    fun makeDefaultAppsSettingsIntent(): Intent = dialerRoleManager.makeDefaultAppsSettingsIntent()

    /**
     * Deletes one entry from the system call log by provider id. The recents
     * flow observes the CallLog provider, so the list refreshes itself once
     * the row is gone. Needs WRITE_CALL_LOG, which the screen requests first.
     */
    fun deleteCall(id: Long) {
        viewModelScope.launch { callLogWriter.deleteCall(id) }
    }

    private val callLogGranted = MutableStateFlow(false)
    private val contactsGranted = MutableStateFlow(false)
    private val placeError = MutableStateFlow<String?>(null)
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(RecentsFilter.ALL)

    private val recentsSince = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)

    private val recentsFlow = callLogGranted.flatMapLatest { granted ->
        if (granted) recentsRepository.observe(recentsSince) else flowOf(emptyList())
    }

    private val contactsFlow = contactsGranted.flatMapLatest { granted ->
        if (granted) systemContactsRepository.observeAll() else flowOf(emptyList())
    }

    // One pass over the address book yields both indexes the dialer needs:
    // a phone-suffix → contact map (for matching a recents number to its
    // saved identity) and a lookupKey → photo URI map (for the favourites
    // strip, which is keyed by lookupKey).
    private val contactsIndex: Flow<ContactsIndex> = contactsFlow.map { contacts ->
        val byPhoneSuffix = HashMap<String, DeviceContact>()
        val photoByLookupKey = HashMap<String, String>()
        for (c in contacts) {
            for (number in c.phoneNumbers) {
                val key = T9.digitsOnly(number).takeLast(SUFFIX_DIGITS)
                if (key.length >= 4 && key !in byPhoneSuffix) byPhoneSuffix[key] = c
            }
            val photo = c.photoUri
            if (c.lookupKey.isNotBlank() && photo != null) photoByLookupKey[c.lookupKey] = photo
        }
        ContactsIndex(byPhoneSuffix, photoByLookupKey)
    }

    private val bondIndexFlow = personDao.observeActive().map { BondIndex(it) }

    private val baseState: Flow<DialerUiState> = combine(
        recentsFlow,
        contactsIndex,
        bondIndexFlow,
        favouritesRepository.observeAll(),
        placeError,
    ) { calls, index, bondIndex, favourites, err ->
        val recents = RecentsList.withoutDuplicates(calls).map { call ->
            val contact = lookupCallContact(call.number, index.byPhoneSuffix)
            val person = contact?.let { bondIndex.personFor(it) }
            RecentEntry(
                number = call.number,
                displayName = contact?.displayName,
                contactId = contact?.contactId,
                isTracked = person != null,
                photoRelativePath = person?.photoRelativePath,
                photoUri = contact?.photoUri,
                type = call.type,
                timestampMillis = call.timestampMillis,
                durationSeconds = call.durationSeconds,
                id = call.id,
            )
        }
        DialerUiState(
            recents = recents,
            recentsLoaded = true,
            favourites = favourites,
            favouritePhotoByLookupKey = index.photoByLookupKey,
            placeError = err,
        )
    }

    /**
     * Organisation / nickname / notes / email text per contact id, so the Calls
     * search finds the same people as the Contacts tab. Loaded only while a search
     * is active and dropped afterwards; it never gates the query, so typing stays
     * instant and results widen once the fields arrive.
     */
    private val extraSearchText: Flow<Map<Long, String>> =
        combine(query.map { it.trim().length >= MIN_QUERY_LENGTH }, contactsGranted) { searching, granted ->
            searching && granted
        }
            .distinctUntilChanged()
            .transformLatest { active ->
                emit(emptyMap())
                if (active) emit(systemContactsRepository.searchText())
            }

    /**
     * Contact search driven by [query], using the shared [ContactSearch] rules:
     * each word matched separately, name matches listed first. Starts at 2 chars
     * and is capped at 50 results so a short query doesn't list the whole address
     * book.
     */
    private val searchResults: Flow<List<ContactSearchResult>> =
        combine(query, contactsFlow, bondIndexFlow, extraSearchText) { q, contacts, bondIndex, extra ->
            if (q.trim().length < MIN_QUERY_LENGTH) return@combine emptyList()
            ContactSearch.search(
                items = contacts,
                query = q,
                displayName = { it.displayName },
                phoneNumbers = { it.phoneNumbers },
                extraText = { extra[it.contactId] },
            )
                .take(SEARCH_RESULT_LIMIT)
                .map { c ->
                    val person = bondIndex.personFor(c)
                    ContactSearchResult(
                        contactId = c.contactId,
                        lookupKey = c.lookupKey,
                        displayName = c.displayName,
                        primaryNumber = c.phoneNumbers.firstOrNull(),
                        allNumbers = c.phoneNumbers,
                        isTracked = person != null,
                        photoRelativePath = person?.photoRelativePath,
                        photoUri = c.photoUri,
                    )
                }
        }

    val state: StateFlow<DialerUiState> = combine(
        baseState,
        query,
        searchResults,
        filter,
    ) { base, q, results, f ->
        base.copy(
            query = q,
            contactResults = results,
            filter = f,
            recents = if (f == RecentsFilter.ALL) base.recents else base.recents.filter { f.matches(it.type) },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DialerUiState(),
    )

    fun onQueryChange(value: String) {
        query.value = value
    }

    fun onFilterChange(value: RecentsFilter) {
        filter.value = value
    }

    /** Saves the favourites strip in this order (lookup keys, first to last). */
    fun reorderFavourites(lookupKeys: List<String>) {
        viewModelScope.launch { favouritesRepository.reorder(lookupKeys) }
    }

    fun removeFavourite(lookupKey: String) {
        viewModelScope.launch { favouritesRepository.remove(lookupKey) }
    }

    fun onPermissionState(callLog: Boolean, contacts: Boolean) {
        callLogGranted.value = callLog
        contactsGranted.value = contacts
    }

    fun callCapableAccounts(): List<CallPlacer.SimAccount> = callPlacer.callCapableAccounts()

    fun needsSimChoice(): Boolean = callPlacer.needsSimChoice()

    fun place(
        number: String,
        account: android.telecom.PhoneAccountHandle? = null,
    ): CallPlacer.PlaceResult {
        val result = callPlacer.place(number, account)
        placeError.value = when (result) {
            CallPlacer.PlaceResult.OK,
            CallPlacer.PlaceResult.NO_PERMISSION -> null
            CallPlacer.PlaceResult.INVALID_NUMBER -> "Enter a number to call."
            CallPlacer.PlaceResult.ERROR -> "Couldn't place the call. Try again."
        }
        return result
    }

    /**
     * Decide which number to call back when the user taps the call icon on
     * a recents row. Honours the user's primary-number choice; surfaces a
     * picker only when there's a real ambiguity (multiple numbers, none
     * tagged default). Falls back to the row's own number when the contact
     * can't be read.
     */
    suspend fun resolveCallTarget(entry: RecentEntry): CallTarget {
        val contactId = entry.contactId
            ?: return CallTarget.Direct(entry.number)
        val details = systemContactsRepository.details(contactId)
            ?: return CallTarget.Direct(entry.number)
        val phones = details.phoneEntries
        return when {
            phones.isEmpty() -> CallTarget.Direct(entry.number)
            phones.size == 1 -> CallTarget.Direct(phones.first().number)
            else -> {
                val primary = phones.firstOrNull { it.isPrimary }
                if (primary != null) {
                    CallTarget.Direct(primary.number)
                } else {
                    CallTarget.Pick(details.displayName, phones)
                }
            }
        }
    }

    fun dismissPlaceError() {
        placeError.value = null
    }

    private fun lookupCallContact(
        number: String,
        byDigits: Map<String, DeviceContact>,
    ): DeviceContact? {
        val digits = T9.digitsOnly(number).takeLast(SUFFIX_DIGITS)
        if (digits.length < 4) return null
        return byDigits[digits]
    }

    companion object {
        /** Compare phone numbers on their last N digits so different country
         *  code prefixes still match (e.g. +44 7xxx vs 07xxx in the UK). */
        private const val SUFFIX_DIGITS = 9
        private const val SEARCH_RESULT_LIMIT = 50
        private const val MIN_QUERY_LENGTH = 2

        /** Key in SettingsRepository.dismissedTooltipIds once "Not now" is tapped. */
        const val PHONE_APP_BANNER_ID = "calls_phone_app_banner"
    }
}
