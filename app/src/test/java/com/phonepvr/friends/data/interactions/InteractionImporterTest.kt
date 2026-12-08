package com.phonepvr.friends.data.interactions

import androidx.room.Room
import com.phonepvr.friends.data.db.FriendsDatabase
import com.phonepvr.friends.data.db.entity.PersonEntity
import com.phonepvr.friends.data.db.entity.PhoneNumberEntity
import com.phonepvr.friends.data.db.entity.TimelineEntryEntity
import com.phonepvr.friends.domain.interactions.InteractionImportSummary
import com.phonepvr.friends.domain.model.CallType
import com.phonepvr.friends.domain.model.EntrySource
import com.phonepvr.friends.domain.model.InteractionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Importing interactions only ever adds entries, once, to the right bonds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InteractionImporterTest {

    private lateinit var db: FriendsDatabase
    private lateinit var importer: InteractionImporter
    private var asha = 0L
    private var bilal = 0L
    private var archived = 0L
    private val now = System.currentTimeMillis()
    private val day = 24L * 60L * 60L * 1000L

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FriendsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        importer = InteractionImporter(RuntimeEnvironment.getApplication(), db, db.personDao(), db.timelineDao())
        asha = db.personDao().insert(
            PersonEntity(
                uuid = "uuid-asha", displayName = "Asha", contactLookupKey = "lk-asha",
                createdAt = 1, updatedAt = 1,
            ),
        )
        bilal = db.personDao().insert(
            PersonEntity(uuid = "uuid-bilal", displayName = "Bilal", createdAt = 1, updatedAt = 1),
        )
        archived = db.personDao().insert(
            PersonEntity(
                uuid = "uuid-old", displayName = "Old friend", isArchived = true,
                createdAt = 1, updatedAt = 1,
            ),
        )
        db.phoneNumberDao().insertAll(
            listOf(PhoneNumberEntity(personId = bilal, rawNumber = "+15550100002", normalizedNumber = "15550100002")),
        )
        // What the user already has: a hand-logged meeting and a call from the call log.
        db.timelineDao().insert(
            TimelineEntryEntity(
                personId = asha, occurredAt = now - 10 * day, type = InteractionType.MEET,
                note = "Lunch", source = EntrySource.MANUAL, createdAt = 1,
            ),
        )
        db.timelineDao().insert(
            TimelineEntryEntity(
                personId = bilal, occurredAt = now - 20 * day, type = InteractionType.CALL,
                source = EntrySource.CALL_LOG, callDedupKey = "15550100002@1000",
                callDirection = CallType.OUTGOING, callDurationSeconds = 60, createdAt = 1,
            ),
        )
        Unit
    }

    @After
    fun tearDown() = db.close()

    private fun file(vararg items: InteractionImportItem) =
        InteractionImportFile(version = 1, source = "test", interactions = items.toList())

    private fun message(id: String, match: InteractionImportMatch, daysAgo: Long, counts: Boolean = true) =
        InteractionImportItem(
            externalId = id,
            match = match,
            occurredAt = now - daysAgo * day,
            type = "MESSAGE",
            note = "msg $id",
            countsAsContact = counts,
        )

    private val sample = file(
        message("chat:1", InteractionImportMatch(contactLookupKey = "lk-asha"), daysAgo = 2),
        message("chat:2", InteractionImportMatch(phone = "(555) 010-0002"), daysAgo = 3),
        message("chat:3", InteractionImportMatch(phone = "+1 555 010 0002"), daysAgo = 1, counts = false),
        message("chat:4", InteractionImportMatch(displayName = "Stranger"), daysAgo = 1),
        message("chat:5", InteractionImportMatch(personUuid = "uuid-old"), daysAgo = 1),
        // Not a type Bondwidth knows: invalid.
        InteractionImportItem(
            externalId = "chat:6",
            match = InteractionImportMatch(personUuid = "uuid-asha"),
            occurredAt = now,
            type = "SMS",
        ),
    )

    @Test
    fun addsMatchedEntriesAndKeepsEverythingElse() = runBlocking {
        val before = db.timelineDao().getAll()

        val result = importer.import(sample)

        assertEquals(
            InteractionImportSummary(added = 3, duplicates = 0, unmatched = 2, invalid = 1, people = 2),
            result,
        )
        val after = db.timelineDao().getAll()
        assertEquals(before.size + 3, after.size)
        // Nothing that was there before changed.
        assertEquals(before.toSet(), after.filter { it.id in before.map { b -> b.id } }.toSet())
        val imported = after.filter { it.callDedupKey?.startsWith("import:") == true }
        assertEquals(setOf("import:chat:1", "import:chat:2", "import:chat:3"), imported.map { it.callDedupKey }.toSet())
        assertEquals(setOf(EntrySource.MANUAL), imported.map { it.source }.toSet())
        assertEquals(setOf(InteractionType.MESSAGE), imported.map { it.type }.toSet())
        // Archived bonds get nothing.
        assertEquals(0, after.count { it.personId == archived })
    }

    @Test
    fun importingTheSameFileAgainAddsNothing() = runBlocking {
        importer.import(sample)
        val count = db.timelineDao().getAll().size

        val preview = importer.preview(sample)
        val again = importer.import(sample)

        assertEquals(InteractionImportSummary(added = 0, duplicates = 3, unmatched = 2, invalid = 1, people = 0), again)
        assertEquals(again, preview)
        assertEquals(count, db.timelineDao().getAll().size)
    }

    @Test
    fun previewWritesNothing() = runBlocking {
        val count = db.timelineDao().getAll().size
        assertEquals(3, importer.preview(sample).added)
        assertEquals(count, db.timelineDao().getAll().size)
    }

    @Test
    fun countsAsContactMovesTheLastContactDate() = runBlocking {
        importer.import(sample)
        // chat:1 (2 days ago) is newer than Asha's 10-day-old lunch.
        assertEquals(now - 2 * day, db.timelineDao().latestContactAt(asha))
        // chat:3 (1 day ago) doesn't count as contact; chat:2 (3 days ago) does.
        assertEquals(now - 3 * day, db.timelineDao().latestContactAt(bilal))
    }

    @Test
    fun readsAFileAndRefusesAnOversizedOne() = runBlocking {
        val dir = RuntimeEnvironment.getApplication().cacheDir
        val good = java.io.File(dir, "interactions.json").apply {
            writeText("""{"version":1,"interactions":[{"externalId":"a","type":"MEET"}]}""")
        }
        assertEquals(1, importer.read(android.net.Uri.fromFile(good)).interactions.size)

        val huge = java.io.File(dir, "huge.json").apply {
            writeBytes(ByteArray(InteractionImportFormat.MAX_BYTES + 1) { ' '.code.toByte() })
        }
        assertThrows(java.io.IOException::class.java) {
            runBlocking { importer.read(android.net.Uri.fromFile(huge)) }
        }
        Unit
    }

    @Test
    fun aDeletedBondTakesItsImportedEntriesWithIt() = runBlocking {
        importer.import(sample)
        db.personDao().deleteByIds(listOf(asha))
        assertEquals(
            listOf("import:chat:2", "import:chat:3"),
            db.timelineDao().dedupKeysStartingWith("import:").sorted(),
        )
    }
}
