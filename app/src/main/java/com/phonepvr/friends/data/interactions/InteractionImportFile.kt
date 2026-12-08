package com.phonepvr.friends.data.interactions

import com.phonepvr.friends.domain.interactions.IncomingInteraction
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The newest interaction-import format this build understands. A file with a
 * higher version is refused, the same way a newer backup is.
 */
const val INTERACTION_IMPORT_VERSION = 1

/** The chosen file is not a usable interactions file. */
class InvalidInteractionFileException(message: String) : Exception(message)

/**
 * A file of interactions to add to existing bonds' timelines, e.g. converted
 * from a chat export by the user's own script. Example:
 *
 * ```json
 * {
 *   "version": 1,
 *   "source": "Chat export",
 *   "interactions": [
 *     {
 *       "externalId": "chat:1234",
 *       "match": { "phone": "+15550100" },
 *       "occurredAt": 1767225600000,
 *       "type": "MESSAGE",
 *       "note": "Planned the weekend",
 *       "countsAsContact": true
 *     }
 *   ]
 * }
 * ```
 *
 * `externalId` must be stable: it is what makes a re-import skip what is already
 * there. `match` may carry `personUuid`, `contactLookupKey`, `phone` and/or
 * `displayName`; see [com.phonepvr.friends.domain.interactions.InteractionImportPlanner].
 * Unknown keys are ignored, so producers can add their own fields.
 */
@Serializable
data class InteractionImportFile(
    val version: Int,
    /** Free text naming where the interactions came from; shown on the preview. */
    val source: String? = null,
    val interactions: List<InteractionImportItem> = emptyList(),
)

@Serializable
data class InteractionImportItem(
    val externalId: String? = null,
    val match: InteractionImportMatch? = null,
    /** Epoch milliseconds. */
    val occurredAt: Long? = null,
    /** CALL, MEET, MESSAGE or OTHER. */
    val type: String? = null,
    val note: String? = null,
    val countsAsContact: Boolean = true,
)

@Serializable
data class InteractionImportMatch(
    val personUuid: String? = null,
    val contactLookupKey: String? = null,
    val phone: String? = null,
    val displayName: String? = null,
)

fun InteractionImportItem.toIncoming(): IncomingInteraction = IncomingInteraction(
    externalId = externalId,
    personUuid = match?.personUuid,
    contactLookupKey = match?.contactLookupKey,
    phone = match?.phone,
    displayName = match?.displayName,
    occurredAt = occurredAt,
    type = type,
    note = note,
    countsAsContact = countsAsContact,
)

/** Parsing and size limits for interaction files, which come from outside the app. */
object InteractionImportFormat {
    /** Tens of thousands of messages with notes fit well under this. */
    const val MAX_BYTES = 5 * 1024 * 1024

    /** More than this is a bulk migration, not something to review on a phone. */
    const val MAX_INTERACTIONS = 20_000

    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun parse(text: String): InteractionImportFile {
        val file = try {
            json.decodeFromString(InteractionImportFile.serializer(), text)
        } catch (e: SerializationException) {
            throw InvalidInteractionFileException("This file is not a Bondwidth interactions file.")
        } catch (e: IllegalArgumentException) {
            throw InvalidInteractionFileException("This file is not a Bondwidth interactions file.")
        }
        if (file.version > INTERACTION_IMPORT_VERSION) {
            throw InvalidInteractionFileException(
                "This file was made for a newer version of Bondwidth.",
            )
        }
        if (file.version < 1) {
            throw InvalidInteractionFileException("This file has an unknown format version.")
        }
        if (file.interactions.size > MAX_INTERACTIONS) {
            throw InvalidInteractionFileException(
                "This file has too many interactions to import at once (the limit is $MAX_INTERACTIONS).",
            )
        }
        return file
    }
}
