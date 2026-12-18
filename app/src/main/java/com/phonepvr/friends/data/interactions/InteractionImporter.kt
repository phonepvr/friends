package com.phonepvr.friends.data.interactions

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.phonepvr.friends.data.contacts.VCardLimits
import com.phonepvr.friends.data.db.FriendsDatabase
import com.phonepvr.friends.data.db.dao.PersonDao
import com.phonepvr.friends.data.db.dao.TimelineDao
import com.phonepvr.friends.data.db.entity.TimelineEntryEntity
import com.phonepvr.friends.data.phone.AndroidPhoneNumberMatcher
import com.phonepvr.friends.domain.interactions.ImportTarget
import com.phonepvr.friends.domain.interactions.InteractionImportPlan
import com.phonepvr.friends.domain.interactions.InteractionImportPlanner
import com.phonepvr.friends.domain.interactions.InteractionImportSummary
import com.phonepvr.friends.domain.model.EntrySource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds interactions from an [InteractionImportFile] to existing bonds'
 * timelines. Unlike a backup restore it replaces nothing: it only inserts
 * entries that are not there yet, and never creates, edits or removes people.
 *
 * Entries are stored as [EntrySource.MANUAL], so they look and behave like
 * hand-logged ones (editable, deletable) and older app versions can still
 * restore a backup that contains them. Their `callDedupKey` is
 * `import:<externalId>`, which is what makes a re-import skip them, and which
 * travels with them in backups.
 */
@Singleton
class InteractionImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: FriendsDatabase,
    private val personDao: PersonDao,
    private val timelineDao: TimelineDao,
) {
    /** Reads and parses [uri], refusing files over [InteractionImportFormat.MAX_BYTES]. */
    suspend fun read(uri: Uri): InteractionImportFile = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("The file could not be opened.")
        val text = input.use { VCardLimits.readCapped(it, InteractionImportFormat.MAX_BYTES) }
        InteractionImportFormat.parse(text)
    }

    /** What [import] would do right now, without writing anything. */
    suspend fun preview(file: InteractionImportFile): InteractionImportSummary =
        withContext(Dispatchers.IO) { plan(file).summary }

    /** Adds the file's new interactions and reports what happened. */
    suspend fun import(file: InteractionImportFile): InteractionImportSummary =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val plan = plan(file)
                val now = System.currentTimeMillis()
                val ids = timelineDao.insertIgnoringDuplicates(
                    plan.toAdd.map { planned ->
                        TimelineEntryEntity(
                            personId = planned.personId,
                            occurredAt = planned.occurredAt,
                            type = planned.type,
                            note = planned.note,
                            source = EntrySource.MANUAL,
                            countsAsContact = planned.countsAsContact,
                            callDedupKey = planned.dedupKey,
                            createdAt = now,
                        )
                    },
                )
                // The plan already skipped known keys; this only catches a race
                // with another writer, and counts it the same way.
                val skipped = ids.count { it == -1L }
                val addedPeople = plan.toAdd.zip(ids)
                    .filter { (_, id) -> id != -1L }
                    .map { (planned, _) -> planned.personId }
                    .distinct()
                    .size
                plan.summary.copy(
                    added = plan.summary.added - skipped,
                    duplicates = plan.summary.duplicates + skipped,
                    people = addedPeople,
                )
            }
        }

    private suspend fun plan(file: InteractionImportFile): InteractionImportPlan {
        // Archived bonds are left out, as they are for call-log sync: archiving
        // means "stop tracking", so nothing new should land on them.
        val targets = personDao.getAllWithDetails()
            .filter { !it.person.isArchived }
            .map { detail ->
                ImportTarget(
                    personId = detail.person.id,
                    uuid = detail.person.uuid,
                    displayName = detail.person.displayName,
                    contactLookupKey = detail.person.contactLookupKey,
                    phoneNumbers = detail.phoneNumbers.map { it.rawNumber },
                )
            }
        return InteractionImportPlanner.plan(
            incoming = file.interactions.map { it.toIncoming() },
            targets = targets,
            existingKeys = timelineDao
                .dedupKeysStartingWith(InteractionImportPlanner.DEDUP_PREFIX)
                .toSet(),
            nowMillis = System.currentTimeMillis(),
            samePhone = AndroidPhoneNumberMatcher::strictMatches,
        )
    }
}
