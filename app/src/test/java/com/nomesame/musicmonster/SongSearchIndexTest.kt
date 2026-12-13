package com.nomesame.musicmonster

import com.nomesame.musicmonster.model.SearchDocument
import com.nomesame.musicmonster.search.SongSearchIndex
import java.util.Locale
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SongSearchIndexTest {
    @Test fun queryWordsCanMatchDifferentFieldsWithoutDuplicatingTheSong() {
        val indexed = SongSearchIndex(listOf(
            SearchDocument("one", "Mutter", "Rammstein.mp3"),
            SearchDocument("two", "Mutter", "Heilung.mp3")))
        assertEquals(listOf("one"), indexed.search("rammstein mutter"))
        assertTrue(indexed.search("rammstein heilung").isEmpty())
    }

    @Test fun duplicateIdsAppearOnlyOnceAndEqualScoresKeepCatalogOrder() {
        val indexed = SongSearchIndex(listOf(
            SearchDocument("b", "Exact"), SearchDocument("a", "Exact"), SearchDocument("b", "Exact")))
        assertEquals(listOf("b", "a"), indexed.search("exact"))
    }

    private val songs = listOf(
        SearchDocument("mutter", "Rammstein – Mutter", "01 Rammstein - Mutter.mp3"),
        SearchDocument("sonne", "RAMMSTEIN - Sonne"),
        SearchDocument("live", "RammStein - Mutter Live"),
        SearchDocument("other", "Heilung - Anoana"))
    private val index = SongSearchIndex(songs)

    @Test fun caseInsensitiveArtistFindsEveryMatchingSong() {
        for (query in listOf("rammstein", "RAMMSTEIN", "RammStein")) {
            assertEquals(setOf("mutter", "sonne", "live"), index.search(query).toSet())
        }
    }
    @Test fun missingLettersAndSwappedLettersFindTheArtist() {
        for (query in listOf("Ramstein", "Ramstien", "Rammstien")) {
            assertEquals(setOf("mutter", "sonne", "live"), index.search(query).toSet())
        }
    }
    @Test fun orderedAbbreviationsFindTheArtistButRejectUnrelatedWords() {
        assertEquals(setOf("mutter", "sonne", "live"), index.search("rmstn").toSet())
        assertTrue(index.search("rzztn").isEmpty())
        assertTrue(index.search("zzzz").isEmpty())
    }
    @Test fun titleOnlySubstringAndMultipleMisspelledWords() {
        assertEquals(listOf("mutter", "live"), index.search("mutter"))
        assertEquals(listOf("mutter", "live"), index.search("ramstein muter"))
        assertEquals(listOf("mutter", "live"), index.search("utter"))
        assertTrue(index.search("rammstein anoana").isEmpty())
        assertEquals(listOf("mutter", "live"), index.search("mutter rammstein"))
    }
    @Test fun exactThenPrefixThenSubstringThenTypoThenAbbreviation() {
        val ranked = SongSearchIndex(listOf(
            SearchDocument("abbrev", "Raxmxmxsxtxexixn"),
            SearchDocument("typo", "Ramstein"),
            SearchDocument("substring", "Xrammstein"),
            SearchDocument("prefix", "Rammsteiner"),
            SearchDocument("word", "Band Rammstein"),
            SearchDocument("exact", "Rammstein")))
        assertEquals(listOf("exact", "word", "prefix", "substring", "typo", "abbrev"), ranked.search("rammstein"))
    }
    @Test fun filenameIsSearchedWithoutExtensionAndWithoutDuplicateRows() {
        val indexed = SongSearchIndex(listOf(SearchDocument("a", "Unknown", "Rammstein - Mutter.MP3"),
            SearchDocument("b", "Mutter", "Mutter.mp3")))
        assertEquals(listOf("a"), indexed.search("rammstein"))
        assertEquals(listOf("b", "a"), indexed.search("mutter"))
        assertTrue(indexed.search("mp3").isEmpty())
    }
    @Test fun normalizationHandlesAccentsSharpSFullWidthAndPunctuation() {
        val indexed = SongSearchIndex(listOf(SearchDocument("a", "Björk — Straße / Déjà-vu"),
            SearchDocument("b", "ＲＡＭＭＳＴＥＩＮ"), SearchDocument("c", "東京の音楽")))
        assertEquals(listOf("a"), indexed.search("BJORK strasse deja vu"))
        assertEquals(listOf("a"), indexed.search("  Bjo\u0308rk  "))
        assertEquals(listOf("b"), indexed.search("rammstein"))
        assertEquals(listOf("c"), indexed.search("東京"))
        assertTrue(indexed.search("🎵 🎶").isEmpty())
    }
    @Test fun normalizationIsIndependentOfDeviceLocale() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf("a"), SongSearchIndex(listOf(SearchDocument("a", "INDIGO"))).search("indigo"))
        } finally { Locale.setDefault(before) }
    }
    @Test fun shortQueriesHaveNoLooseTypoMatchingAndEmptyQueriesHaveNoMatches() {
        assertTrue(index.search("").isEmpty())
        assertTrue(index.search("   ").isEmpty())
        assertTrue(index.search("...---").isEmpty())
        assertTrue(index.search("rms").isEmpty())
        assertEquals(setOf("mutter", "sonne", "live"), index.search("ra").toSet())
        assertTrue(SongSearchIndex(emptyList()).search("mutter").isEmpty())
    }
    @Test fun longInputsAndEmptyNamesAreBoundedAndDeterministic() {
        val long = "a".repeat(10000)
        val indexed = SongSearchIndex(listOf(SearchDocument("a", long), SearchDocument("b", "")))
        assertEquals(listOf("a"), indexed.search(long))
        assertTrue(indexed.search("z".repeat(10000)).isEmpty())
        assertEquals(listOf("mutter", "sonne", "live"), index.search("rammstein"))
    }
    @Test fun largeCatalogueFindsAllMatchesAndDoesNotMutateDocuments() {
        val documents = (0 until 10000).map { SearchDocument("$it", "Rammstein Track $it") }
        val indexed = SongSearchIndex(documents)
        assertEquals(documents.map { it.id }, indexed.search("ramstien"))
        assertEquals("Rammstein Track 0", documents.first().title)
    }
    @Test fun indexingAndSearchingCanBeCancelledDuringWork() {
        var checks = 0
        try {
            SongSearchIndex(songs) { if (++checks == 2) throw CancellationException() }
            fail("Index build did not cancel")
        } catch (_: CancellationException) { assertEquals(2, checks) }
        checks = 0
        try {
            index.search("ramstein") { if (++checks == 2) throw CancellationException() }
            fail("Search did not cancel")
        } catch (_: CancellationException) { assertEquals(2, checks) }
    }
}
