package com.phonepvr.friends.data.contacts

import java.text.Normalizer

/**
 * Matching rules shared by every contact search box: the Calls and Contacts tabs,
 * Bonds, Save number, Link contact and Import (#29). A contact matches when the
 * query is found in its name, in any of its phone numbers, or in its "extra" text
 * (organisation, nickname, notes, email addresses, address, website).
 *
 * The query is split into words and each word is matched on its own, anywhere and
 * in any order: "alex morgan" finds "Morgan Alex", "Alex J Morgan", and "Alex" who
 * works at "Morgan Bakery". Matching the query as one phrase found none of those,
 * which looked like search was broken whenever a name was saved in another shape.
 *
 * Text is compared case- and accent-insensitively ("jose" finds "José"). Only a
 * word made of digits is looked for in phone numbers: typing "gmail2" must not
 * match every contact whose number happens to contain a 2. A query that is
 * nothing but a number ("+44 7700 900111") stays one phone search, so the spaces
 * people type inside a number don't split it into words that match separately.
 */
object ContactSearch {

    /** How well a contact matched; results list [NAME] matches before [OTHER] ones. */
    enum class Rank {
        /** Every word was found in the name: almost certainly the person meant. */
        NAME,

        /** At least one word was only found in a number or the extra fields. */
        OTHER,
    }

    /** Lower-cases [text] and strips accents, so the two sides compare equal. */
    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .lowercase()

    /**
     * @param extraText the contact's other searchable fields, already passed through
     *   [fold] (it is built once per search session, not per keystroke); null when
     *   they haven't been loaded yet.
     */
    fun matches(
        query: String,
        displayName: String,
        phoneNumbers: List<String>,
        extraText: String?,
    ): Boolean = rank(query, displayName, phoneNumbers, extraText) != null

    /** How the contact matched [query], or null when it doesn't. A blank query matches everyone. */
    fun rank(
        query: String,
        displayName: String,
        phoneNumbers: List<String>,
        extraText: String?,
    ): Rank? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Rank.NAME
        val name = fold(displayName)

        if (isPhoneQuery(trimmed)) {
            val folded = fold(trimmed)
            if (name.contains(folded)) return Rank.NAME
            val digits = trimmed.filter { it.isDigit() }
            val inNumber = phoneNumbers.any { number -> number.filter { it.isDigit() }.contains(digits) }
            return if (inNumber || extraText?.contains(folded) == true) Rank.OTHER else null
        }

        var allInName = true
        for (word in fold(trimmed).split(WHITESPACE)) {
            if (name.contains(word)) continue
            val elsewhere = extraText?.contains(word) == true ||
                (
                    word.all { it.isDigit() } &&
                        phoneNumbers.any { number -> number.filter { it.isDigit() }.contains(word) }
                    )
            if (!elsewhere) return null
            allInName = false
        }
        return if (allInName) Rank.NAME else Rank.OTHER
    }

    /**
     * The [items] matching [query], name matches first. Within each rank the input
     * order is kept, so an alphabetical list stays alphabetical. A blank query
     * returns [items] unchanged.
     */
    fun <T> search(
        items: List<T>,
        query: String,
        displayName: (T) -> String,
        phoneNumbers: (T) -> List<String> = { emptyList() },
        extraText: (T) -> String? = { null },
    ): List<T> {
        if (query.isBlank()) return items
        val byName = ArrayList<T>()
        val byOther = ArrayList<T>()
        for (item in items) {
            when (rank(query, displayName(item), phoneNumbers(item), extraText(item))) {
                Rank.NAME -> byName += item
                Rank.OTHER -> byOther += item
                null -> Unit
            }
        }
        return byName + byOther
    }

    private fun isPhoneQuery(query: String): Boolean =
        query.any { it.isDigit() } && query.all { it.isDigit() || it in PHONE_SEPARATORS }

    private const val PHONE_SEPARATORS = " +-().#*"
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val WHITESPACE = Regex("\\s+")
}
