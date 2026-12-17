package com.phonepvr.friends.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.phonepvr.friends.domain.model.CallType
import com.phonepvr.friends.data.db.entity.PersonEntity
import com.phonepvr.friends.data.db.relation.PersonWithDetails
import com.phonepvr.friends.domain.cadence.CadenceState
import com.phonepvr.friends.domain.cadence.CadenceStatus
import com.phonepvr.friends.ui.contacts.BrowseContact
import com.phonepvr.friends.ui.contacts.ContactList
import com.phonepvr.friends.ui.contacts.ContactsBrowserUiState
import com.phonepvr.friends.ui.dialer.ContactSearchResult
import com.phonepvr.friends.ui.dialer.ContactSearchResults
import com.phonepvr.friends.ui.dialer.DialerUiState
import com.phonepvr.friends.ui.dialer.RecentEntry
import com.phonepvr.friends.ui.dialer.RecentsContent
import com.phonepvr.friends.ui.people.BondsGrid
import com.phonepvr.friends.ui.people.PersonListItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.Shadows
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Each tab with a floating button must let its list scroll far enough that the
 * last row clears the button. Without bottom padding the last row stops right
 * behind the button and its call icon can't be tapped (reported on the Calls
 * search results).
 *
 * Each list is rendered the way its screen hosts it: inside a Scaffold with a
 * bottom bar and a FAB. The list is then scrolled to its very end, and the last
 * row must sit entirely above the FAB.
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: these are layout checks and don't need Hilt or startup work.
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class FabClearanceTest {

    val compose = createComposeRule()

    // Robolectric doesn't merge test-only manifests, so the empty activity that
    // createComposeRule() launches isn't registered. Register it here rather than
    // shipping ui-test-manifest in the debug APK. Must run before the compose rule.
    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    val app = ApplicationProvider.getApplicationContext<Application>()
                    Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(
                        ComponentName(app, ComponentActivity::class.java),
                    )
                    base.evaluate()
                }
            }
        }
        .around(compose)

    private val rows = 30
    private fun name(i: Int) = "Placeholder Person ${i.toString().padStart(2, '0')}"
    private fun number(i: Int) = "+1 555 01${i.toString().padStart(2, '0')}"
    private val lastName = name(rows - 1)

    @Test
    fun callsSearchResults_lastCallButtonClearsTheFab() {
        val results = (0 until rows).map { i ->
            ContactSearchResult(
                contactId = i.toLong(),
                lookupKey = "lookup-$i",
                displayName = name(i),
                primaryNumber = number(i),
                allNumbers = listOf(number(i)),
                isTracked = false,
                photoRelativePath = null,
                photoUri = null,
            )
        }
        showWithFab {
            ContactSearchResults(
                results = results,
                onCallResult = {},
                onOpenContact = {},
                onLongPress = {},
            )
        }
        assertClearsFab(compose.onNodeWithContentDescription("Call $lastName"))
    }

    @Test
    fun callsRecents_lastCallButtonClearsTheFab() {
        val recents = (0 until rows).map { i ->
            RecentEntry(
                number = number(i),
                displayName = name(i),
                contactId = null,
                isTracked = false,
                photoRelativePath = null,
                photoUri = null,
                type = CallType.OUTGOING,
                timestampMillis = 1_700_000_000_000L - i * 3_600_000L,
                durationSeconds = 60L,
                id = i.toLong() + 1,
            )
        }
        showWithFab {
            RecentsContent(
                state = DialerUiState(recents = recents, recentsLoaded = true),
                onCallEntry = {},
                onOpenHistory = {},
                onOpenContact = {},
                onAddToContacts = {},
                onCallFavourite = {},
                onEditFavourites = {},
                onLongPress = {},
            )
        }
        // Every recents row's button reads "Call back", so locate the last row by
        // its name: the name column spans the row's height, so if the button is
        // behind the FAB, so is the bottom of this column.
        assertClearsFab(compose.onNodeWithText(lastName, substring = true))
    }

    @Test
    fun contacts_lastRowClearsTheFab() {
        val contacts = (0 until rows).map { i ->
            BrowseContact(
                contactId = i.toLong(),
                lookupKey = "lookup-$i",
                displayName = name(i),
                primaryNumber = number(i),
                isTracked = false,
                trackedPersonId = null,
                photoRelativePath = null,
                photoUri = null,
            )
        }
        showWithFab {
            ContactList(
                state = ContactsBrowserUiState(
                    loading = false,
                    contacts = contacts,
                    filtered = contacts,
                    totalCount = contacts.size,
                ),
                onQueryChange = {},
                onFilterChange = {},
                onGroupSelected = {},
                onOpenContact = { _, _ -> },
            )
        }
        assertClearsFab(compose.onNodeWithText(lastName))
    }

    @Test
    fun bonds_lastCardClearsTheFab() {
        val people = (0 until rows).map { i ->
            PersonListItem(
                person = PersonWithDetails(
                    person = PersonEntity(
                        id = i.toLong() + 1,
                        uuid = "uuid-$i",
                        displayName = name(i),
                        cadenceTargetDays = 30,
                        createdAt = 0L,
                        updatedAt = 0L,
                    ),
                    phoneNumbers = emptyList(),
                    events = emptyList(),
                ),
                cadence = CadenceStatus(
                    state = CadenceState.ON_TRACK,
                    daysSinceLastContact = 1,
                    daysUntilDue = 29,
                ),
            )
        }
        showWithFab {
            BondsGrid(
                people = people,
                todayQuote = null,
                dismissedTooltips = emptySet(),
                selectedIds = emptySet(),
                onShuffleQuote = {},
                onDismissTooltip = {},
                onClickPerson = {},
                onLongPressPerson = {},
            )
        }
        assertClearsFab(compose.onNodeWithText(lastName, substring = true))
    }

    /** Hosts [list] the way each tab does: Scaffold + bottom nav + FAB. */
    private fun showWithFab(list: @Composable () -> Unit) {
        compose.setContent {
            Scaffold(
                bottomBar = { NavigationBar(Modifier.height(BOTTOM_BAR_HEIGHT)) {} },
                floatingActionButton = {
                    FloatingActionButton(onClick = {}) {
                        Icon(Icons.Filled.Dialpad, contentDescription = FAB)
                    }
                },
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) { list() }
            }
        }
        // Scroll as far as the list goes, as a user's fling would. A lazy list
        // only knows the sizes of rows it has measured, so step until the end.
        repeat(20) {
            compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) {
                it(0f, 2_000f)
            }
            compose.waitForIdle()
        }
    }

    private fun assertClearsFab(lastRowPart: SemanticsNodeInteraction) {
        // Also guards against matching a recycled row parked off-screen.
        lastRowPart.assertIsDisplayed()
        val target = lastRowPart.getBoundsInRoot().toRect()
        val fab = compose.onNodeWithContentDescription(FAB).getBoundsInRoot().toRect()
        assertTrue(
            "Last row (bottom ${target.bottom}) is hidden behind the FAB (top ${fab.top})",
            target.bottom <= fab.top,
        )
    }

    private fun androidx.compose.ui.unit.DpRect.toRect() =
        Rect(left.value, top.value, right.value, bottom.value)

    private companion object {
        const val FAB = "Test FAB"
        val BOTTOM_BAR_HEIGHT: Dp = 80.dp
    }
}
