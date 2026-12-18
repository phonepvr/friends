package com.phonepvr.friends.domain.interactions

import com.phonepvr.friends.domain.model.InteractionType
import com.phonepvr.friends.domain.phone.PhoneNumberMatcher

/**
 * One interaction read from an import file, before it is matched to a bond.
 * Every field may be missing or wrong: the file comes from outside the app (a
 * script, a chat export converter), so [InteractionImportPlanner] validates it.
 */
data class IncomingInteraction(
    val externalId: String?,
    val personUuid: String? = null,
    val contactLookupKey: String? = null,
    val phone: String? = null,
    val displayName: String? = null,
    val occurredAt: Long?,
    val type: String?,
    val note: String? = null,
    val countsAsContact: Boolean = true,
)

/** A bond an imported interaction can be attached to. */
data class ImportTarget(
    val personId: Long,
    val uuid: String,
    val displayName: String,
    val contactLookupKey: String?,
    val phoneNumbers: List<String>,
)

/** A validated, matched interaction that is not in the timeline yet. */
data class PlannedInteraction(
    val personId: Long,
    val dedupKey: String,
    val occurredAt: Long,
    val type: InteractionType,
    val note: String?,
    val countsAsContact: Boolean,
)

/** What an import did (or, for a preview, would do). Shown to the user. */
data class InteractionImportSummary(
    /** New timeline entries. */
    val added: Int,
    /** Already imported earlier, or listed twice in the file. */
    val duplicates: Int,
    /** No single bond matched; nothing was created for them. */
    val unmatched: Int,
    /** Missing id, unknown type, or a date that is missing or in the future. */
    val invalid: Int,
    /** How many different bonds get at least one new entry. */
    val people: Int,
) {
    val total: Int get() = added + duplicates + unmatched + invalid

    /** Adds up several files' results. [people] may then count a bond once per file. */
    operator fun plus(other: InteractionImportSummary) = InteractionImportSummary(
        added = added + other.added,
        duplicates = duplicates + other.duplicates,
        unmatched = unmatched + other.unmatched,
        invalid = invalid + other.invalid,
        people = people + other.people,
    )

    companion object {
        val EMPTY = InteractionImportSummary(0, 0, 0, 0, 0)
    }
}

data class InteractionImportPlan(
    val toAdd: List<PlannedInteraction>,
    val summary: InteractionImportSummary,
)

/**
 * Decides which imported interactions become timeline entries, and for whom.
 * Pure Kotlin so the rules can be tested on the JVM.
 *
 * The import is additive: it never edits or removes anything, it only adds
 * entries that are not there yet. Re-importing the same file is a no-op,
 * because each entry carries `import:<externalId>` as its dedup key (stored in
 * the timeline's existing `callDedupKey` column, see [dedupKey]).
 *
 * People are never created. An interaction is attached only when exactly one
 * active bond matches; anything ambiguous or unknown is counted as unmatched
 * and skipped, because guessing would put a conversation on the wrong person.
 */
object InteractionImportPlanner {

    /**
     * Namespace for imported entries' dedup keys. Call-log keys look like
     * `<digits>@<millis>` (see [PhoneNumberMatcher.callDedupKey]), so they can
     * never collide with these.
     */
    const val DEDUP_PREFIX = "import:"

    /** Ids longer than this are refused rather than stored. */
    const val MAX_EXTERNAL_ID_LENGTH = 256

    /** Longer notes are cut, so one odd entry can't bloat the database. */
    const val MAX_NOTE_LENGTH = 2_000

    /** A timestamp this far past "now" is treated as clock skew, not an error. */
    const val FUTURE_TOLERANCE_MILLIS = 24L * 60L * 60L * 1000L

    fun dedupKey(externalId: String): String = DEDUP_PREFIX + externalId.trim()

    /**
     * @param existingKeys dedup keys already in the timeline.
     * @param samePhone confirms that two numbers are the same line once their
     *   last digits agree; the app passes the locale-aware Android comparison.
     */
    fun plan(
        incoming: List<IncomingInteraction>,
        targets: List<ImportTarget>,
        existingKeys: Set<String>,
        nowMillis: Long,
        samePhone: (String, String) -> Boolean = PhoneNumberMatcher::matches,
    ): InteractionImportPlan {
        val matcher = TargetMatcher(targets, samePhone)
        val seen = HashSet<String>(existingKeys)
        val toAdd = mutableListOf<PlannedInteraction>()
        var duplicates = 0
        var unmatched = 0
        var invalid = 0
        for (item in incoming) {
            val externalId = item.externalId?.trim()
            val type = item.type?.trim()?.uppercase()
                ?.let { name -> InteractionType.entries.firstOrNull { it.name == name } }
            val occurredAt = item.occurredAt
            val valid = !externalId.isNullOrEmpty() &&
                externalId.length <= MAX_EXTERNAL_ID_LENGTH &&
                type != null &&
                occurredAt != null && occurredAt > 0 &&
                occurredAt <= nowMillis + FUTURE_TOLERANCE_MILLIS
            if (!valid) {
                invalid++
                continue
            }
            val key = dedupKey(externalId!!)
            if (!seen.add(key)) {
                duplicates++
                continue
            }
            val personId = matcher.match(item)
            if (personId == null) {
                unmatched++
                continue
            }
            toAdd += PlannedInteraction(
                personId = personId,
                dedupKey = key,
                occurredAt = occurredAt!!,
                type = type!!,
                note = item.note?.trim()?.take(MAX_NOTE_LENGTH)?.ifEmpty { null },
                countsAsContact = item.countsAsContact,
            )
        }
        return InteractionImportPlan(
            toAdd = toAdd,
            summary = InteractionImportSummary(
                added = toAdd.size,
                duplicates = duplicates,
                unmatched = unmatched,
                invalid = invalid,
                people = toAdd.map { it.personId }.distinct().size,
            ),
        )
    }

    /**
     * Tries each hint the file gives, strongest first: the bond's own uuid (from
     * a Bondwidth backup), the contact lookup key, a phone number, then the
     * name. The first hint that points at exactly one bond wins.
     */
    private class TargetMatcher(
        private val targets: List<ImportTarget>,
        private val samePhone: (String, String) -> Boolean,
    ) {
        private val byUuid = targets.groupBy { it.uuid }
        private val byLookupKey = targets
            .filter { !it.contactLookupKey.isNullOrBlank() }
            .groupBy { it.contactLookupKey!! }
        private val byName = targets.groupBy { normalizeName(it.displayName) }

        fun match(item: IncomingInteraction): Long? =
            item.personUuid?.trim()?.takeIf { it.isNotEmpty() }?.let { single(byUuid[it]) }
                ?: item.contactLookupKey?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { single(byLookupKey[it]) }
                ?: item.phone?.takeIf { it.isNotBlank() }?.let(::byPhone)
                ?: item.displayName?.takeIf { it.isNotBlank() }
                    ?.let { single(byName[normalizeName(it)]) }

        private fun byPhone(raw: String): Long? {
            val key = PhoneNumberMatcher.matchKey(raw) ?: return null
            val hits = targets.filter { target ->
                target.phoneNumbers.any { number ->
                    PhoneNumberMatcher.matchKey(number) == key && samePhone(raw, number)
                }
            }
            return single(hits)
        }

        private fun single(hits: List<ImportTarget>?): Long? =
            hits?.map { it.personId }?.distinct()?.singleOrNull()

        private fun normalizeName(name: String): String =
            name.trim().replace(WHITESPACE, " ").lowercase()

        private companion object {
            val WHITESPACE = Regex("\\s+")
        }
    }
}
