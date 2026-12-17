package com.phonepvr.friends.data.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactSearchTest {

    private fun match(
        query: String,
        name: String = "Alex Morgan",
        phones: List<String> = emptyList(),
        extra: String? = null,
    ) = ContactSearch.matches(query, name, phones, extra?.let(ContactSearch::fold))

    @Test
    fun blankQueryMatchesEverything() {
        assertTrue(match(""))
        assertTrue(match("   "))
    }

    @Test
    fun namesMatchIgnoringCaseAndAccents() {
        assertTrue(match("morg"))
        assertTrue(match("ALEX"))
        assertTrue(match("jose", name = "José Álvarez"))
        assertTrue(match("alvarez", name = "José Álvarez"))
        assertTrue(match("é", name = "Zoe"))
    }

    @Test
    fun foldStripsAccentsAndLowercases() {
        assertEquals("jose alvarez", ContactSearch.fold("José Álvarez"))
        assertEquals("strasse", ContactSearch.fold("STRASSE"))
    }

    @Test
    fun organisationNicknameNotesAndEmailAreSearchable() {
        val extra = "Acme Corp\nSales Director\nBig Al\nmet at the 2019 conference\nalex@example.com"
        assertTrue(match("acme", extra = extra))
        assertTrue(match("director", extra = extra))
        assertTrue(match("big al", extra = extra))
        assertTrue(match("conference", extra = extra))
        assertTrue(match("example.com", extra = extra))
        assertFalse(match("globex", extra = extra))
    }

    @Test
    fun extraTextNotYetLoadedJustMeansNoExtraMatches() {
        assertFalse(match("acme", extra = null))
        assertTrue(match("alex", extra = null))
    }

    @Test
    fun phoneQueriesMatchAnyNumberNotJustTheFirst() {
        val phones = listOf("+44 7700 900111", "020 7946 0000")
        assertTrue(match("900111", phones = phones))
        assertTrue(match("7946", phones = phones))
        assertTrue(match("+44 7700", phones = phones))
        assertTrue(match("(020) 7946", phones = phones))
        assertFalse(match("5550000", phones = phones))
    }

    @Test
    fun aQueryWithLettersIsNeverAPhoneSearch() {
        // "gmail2" contains a digit, but must not match every number containing a 2.
        assertFalse(match("gmail2", phones = listOf("07700 900222")))
        assertFalse(match("a1", phones = listOf("07700 900111")))
        // ...yet it still finds text that really contains it.
        assertTrue(match("gmail2", extra = "alex@gmail2.example"))
    }

    @Test
    fun aSeparatorOnlyQueryIsNotAPhoneSearch() {
        assertFalse(match("+", phones = listOf("+44 7700 900111")))
        assertFalse(match("-", phones = listOf("07700-900111")))
    }

    @Test
    fun digitsInNamesStillMatchByName() {
        assertTrue(match("2pac", name = "2Pac"))
    }

    // Each word of the query is matched on its own, so a contact is found however
    // its name is laid out (reported: a two-word search found nothing because the
    // name was saved in a different shape).

    @Test
    fun wordsMatchInAnyOrder() {
        assertTrue(match("alex morgan", name = "Morgan Alex"))
        assertTrue(match("morgan alex", name = "Alex Morgan"))
    }

    @Test
    fun wordsNeedNotBeNextToEachOther() {
        assertTrue(match("alex morgan", name = "Alex J Morgan"))
        assertTrue(match("alex morgan", name = "Alex (Morgan's bakery)"))
        assertTrue(match("al morg", name = "Alexandra Morgenstern"))
    }

    @Test
    fun extraSpacesBetweenWordsAreIgnored() {
        assertTrue(match("alex   morgan", name = "Alex Morgan"))
        assertTrue(match("  alex morgan ", name = "Alex  Morgan"))
    }

    @Test
    fun everyWordMustMatchSomewhere() {
        assertFalse(match("alex taylor", name = "Alex Morgan"))
        assertFalse(match("alex taylor", name = "Alex Morgan", extra = "Morgan Bakery"))
    }

    @Test
    fun wordsCanBeSplitAcrossNameAndOtherFields() {
        assertTrue(match("alex bakery", name = "Alex Morgan", extra = "Morgan Bakery"))
        assertTrue(match("bakery alex", name = "Alex", extra = "Morgan Bakery"))
        // Fields aren't loaded yet: only the name counts.
        assertFalse(match("alex bakery", name = "Alex", extra = null))
    }

    @Test
    fun aDigitWordInAMixedQueryMatchesPhoneNumbers() {
        val phones = listOf("+44 7700 900111", "020 7946 0000")
        assertTrue(match("alex 900111", phones = phones))
        assertTrue(match("7946 morgan", phones = phones))
        assertFalse(match("alex 555", phones = phones))
        assertFalse(match("sam 900111", phones = phones))
    }

    @Test
    fun aWordWithLettersInAMixedQueryNeverMatchesNumbers() {
        assertFalse(match("alex a1", phones = listOf("07700 900111")))
    }

    @Test
    fun aNumberWithSpacesStaysOnePhoneSearch() {
        // "7700 900111" must match as one run of digits, not as two separate words.
        assertTrue(match("7700 900111", phones = listOf("+44 7700 900111")))
        assertFalse(match("7700 900111", phones = listOf("07700 123456", "020 900111")))
    }

    @Test
    fun rankPutsAllWordsInTheNameAheadOfOtherFieldMatches() {
        assertEquals(ContactSearch.Rank.NAME, rank("alex morgan", name = "Morgan Alex"))
        assertEquals(ContactSearch.Rank.OTHER, rank("alex bakery", name = "Alex", extra = "Bakery"))
        assertEquals(ContactSearch.Rank.OTHER, rank("900111", phones = listOf("07700 900111")))
        assertEquals(ContactSearch.Rank.OTHER, rank("alex 900111", phones = listOf("07700 900111")))
        assertNull(rank("taylor"))
    }

    @Test
    fun searchListsNameMatchesFirstAndKeepsTheOrderWithinEachTier() {
        data class C(val name: String, val extra: String? = null)
        val contacts = listOf(
            C("Avery Stone", extra = "Morgan Bakery"),
            C("Blake Morgan"),
            C("Casey Lee", extra = "morgan@example.com"),
            C("Morgan Diaz"),
            C("Riley Park"),
        )
        val found = ContactSearch.search(
            items = contacts,
            query = "morgan",
            displayName = { it.name },
            extraText = { it.extra?.let(ContactSearch::fold) },
        )
        assertEquals(
            listOf("Blake Morgan", "Morgan Diaz", "Avery Stone", "Casey Lee"),
            found.map { it.name },
        )
    }

    @Test
    fun searchWithABlankQueryReturnsEverythingUnchanged() {
        val names = listOf("Riley", "Avery")
        assertEquals(names, ContactSearch.search(names, "  ", displayName = { it }))
    }

    private fun rank(
        query: String,
        name: String = "Alex Morgan",
        phones: List<String> = emptyList(),
        extra: String? = null,
    ) = ContactSearch.rank(query, name, phones, extra?.let(ContactSearch::fold))
}
