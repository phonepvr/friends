package com.phonepvr.friends.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.phonepvr.friends.domain.model.CallType
import com.phonepvr.friends.domain.model.EntrySource
import com.phonepvr.friends.domain.model.InteractionType

@Entity(
    tableName = "timeline_entries",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("personId"),
        Index("occurredAt"),
        Index(value = ["callDedupKey"], unique = true),
    ],
)
data class TimelineEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val personId: Long,
    /** When the interaction happened, as epoch milliseconds. */
    val occurredAt: Long,
    val type: InteractionType,
    val note: String? = null,
    val source: EntrySource,
    /**
     * False for logged missed/rejected calls and calls under 3 seconds
     * (see CallContactRule), so cadence math ignores them.
     */
    val countsAsContact: Boolean = true,
    /**
     * Set for entries brought in from elsewhere, so the same one is never added
     * twice: `<digits>@<millis>` for call-log calls, `import:<externalId>` for
     * interactions added from an import file (see InteractionImportPlanner).
     * Null for entries logged by hand.
     */
    val callDedupKey: String? = null,
    /** Incoming/outgoing/missed/rejected; null for manual and pre-v2 entries. */
    val callDirection: CallType? = null,
    /** Call length in seconds; null for non-call entries and pre-v2 entries. */
    val callDurationSeconds: Long? = null,
    val createdAt: Long,
)
