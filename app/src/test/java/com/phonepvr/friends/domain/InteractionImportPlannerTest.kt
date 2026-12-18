package com.phonepvr.friends.domain

import com.phonepvr.friends.domain.interactions.ImportTarget
import com.phonepvr.friends.domain.interactions.IncomingInteraction
import com.phonepvr.friends.domain.interactions.InteractionImportPlanner
import com.phonepvr.friends.domain.model.InteractionType
import com.phonepvr.friends.domain.phone.PhoneNumberMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InteractionImportPlannerTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private val asha = ImportTarget(1, "uuid-asha", "Asha Rao", "lk-asha", listOf("+1 555 010 0001"))
    private val bilal = ImportTarget(2, "uuid-bilal", "Bilal", null, listOf("555-010-0002"))
    private val chen = ImportTarget(3, "uuid-chen", "Chen", "lk-chen", emptyList())
    private val targets = listOf(asha, bilal, chen)

    private fun item(
        id: String? = "chat:1",
        uuid: String? = null,
        lookup: String? = null,
        phone: String? = null,
        name: String? = null,
        at: Long? = now - day,
        type: String? = "MESSAGE",
        note: String? = null,
        counts: Boolean = true,
    ) = IncomingInteraction(id, uuid, lookup, phone, name, at, type, note, counts)

    private fun plan(vararg items: IncomingInteraction, existing: Set<String> = emptySet()) =
        InteractionImportPlanner.plan(items.toList(), targets, existing, now)

    @Test
    fun matchesByEachHint() {
        val result = plan(
            item(id = "a", uuid = "uuid-asha"),
            item(id = "b", lookup = "lk-chen"),
            item(id = "c", phone = "(555) 010-0002"),
            item(id = "d", name = "  asha   RAO "),
        )
        assertEquals(listOf(1L, 3L, 2L, 1L), result.toAdd.map { it.personId })
        assertEquals(4, result.summary.added)
        assertEquals(3, result.summary.people)
    }

    @Test
    fun strongerHintWinsAndWeakerOneIsAFallback() {
        val result = plan(
            // uuid says Bilal, name says Asha: the uuid wins.
            item(id = "a", uuid = "uuid-bilal", name = "Asha Rao"),
            // Unknown uuid (a bond removed since), but the phone still matches.
            item(id = "b", uuid = "gone", phone = "+15550100001"),
        )
        assertEquals(listOf(2L, 1L), result.toAdd.map { it.personId })
    }

    @Test
    fun unknownOrAmbiguousPeopleAreSkippedNotGuessed() {
        val twins = targets + ImportTarget(4, "uuid-asha-2", "Asha Rao", null, listOf("+1 555 010 0002"))
        val result = InteractionImportPlanner.plan(
            listOf(
                item(id = "a", name = "Nobody"),
                item(id = "b", phone = "+1 555 999 9999"),
                // Two bonds are called Asha Rao, and two share Bilal's number.
                item(id = "c", name = "Asha Rao"),
                item(id = "d", phone = "555 010 0002"),
                item(id = "e"),
            ),
            twins,
            emptySet(),
            now,
        )
        assertEquals(0, result.summary.added)
        assertEquals(5, result.summary.unmatched)
    }

    @Test
    fun phoneMatchNeedsTheStrictCheckToAgree() {
        val result = InteractionImportPlanner.plan(
            listOf(item(phone = "+1 555 010 0001")),
            targets,
            emptySet(),
            now,
            samePhone = { _, _ -> false },
        )
        assertEquals(1, result.summary.unmatched)
    }

    @Test
    fun alreadyImportedAndRepeatedIdsAreDuplicates() {
        val result = plan(
            item(id = "old", uuid = "uuid-asha"),
            item(id = "new", uuid = "uuid-asha"),
            item(id = " new ", uuid = "uuid-chen"),
            existing = setOf("import:old"),
        )
        assertEquals(listOf("import:new"), result.toAdd.map { it.dedupKey })
        assertEquals(2, result.summary.duplicates)
    }

    @Test
    fun invalidItemsAreCountedAndSkipped() {
        val result = plan(
            item(id = null, uuid = "uuid-asha"),
            item(id = " ", uuid = "uuid-asha"),
            item(id = "x".repeat(InteractionImportPlanner.MAX_EXTERNAL_ID_LENGTH + 1), uuid = "uuid-asha"),
            item(id = "t", uuid = "uuid-asha", type = "VIDEO"),
            item(id = "n", uuid = "uuid-asha", type = null),
            item(id = "z", uuid = "uuid-asha", at = 0),
            item(id = "m", uuid = "uuid-asha", at = null),
            item(id = "f", uuid = "uuid-asha", at = now + 2 * day),
        )
        assertEquals(8, result.summary.invalid)
        assertEquals(0, result.summary.added)
        assertEquals(8, result.summary.total)
    }

    @Test
    fun keepsTypeNoteAndCountsAsContact() {
        val result = plan(
            item(id = "a", uuid = "uuid-asha", type = "meet", note = "  Coffee  ", counts = false),
            item(id = "b", uuid = "uuid-asha", type = "OTHER", note = "   "),
            item(id = "c", uuid = "uuid-asha", note = "y".repeat(5_000), at = now + day / 2),
        )
        val (a, b, c) = result.toAdd
        assertEquals(InteractionType.MEET, a.type)
        assertEquals("Coffee", a.note)
        assertEquals(false, a.countsAsContact)
        assertNull(b.note)
        assertEquals(InteractionImportPlanner.MAX_NOTE_LENGTH, c.note!!.length)
        // A few hours ahead is clock skew, not an error.
        assertEquals(now + day / 2, c.occurredAt)
    }

    @Test
    fun dedupKeysCannotCollideWithCallLogKeys() {
        assertEquals("import:beeper:42", InteractionImportPlanner.dedupKey(" beeper:42 "))
        // Call-log keys are "<digits or unknown>@<millis>".
        val callKey = PhoneNumberMatcher.callDedupKey("+1 555 010 0001", 1_000L)
        assertEquals(false, callKey.startsWith(InteractionImportPlanner.DEDUP_PREFIX))
    }
}
