package com.nomesame.musicmonster.search

import java.text.Normalizer
import java.util.Locale
import com.nomesame.musicmonster.model.SearchDocument

/** Immutable, reusable text index. Scores are deliberately not probabilities. */
class SongSearchIndex(documents: List<SearchDocument>, checkCancelled: () -> Unit = {}) {
    private class Word(val text: String) { val letters = text.codePoints().toArray() }
    private data class Field(val text: String, val words: List<Word>)
    private data class Entry(val id: String, val fields: List<Field>)
    private val entries = documents.map { document ->
        checkCancelled()
        Entry(document.id, listOfNotNull(document.title, document.fileName?.substringBeforeLast('.'))
            .map(::normalize).distinct().map { Field(it, it.split(' ').filter(String::isNotEmpty).map(::Word)) })
    }

    fun search(query: String, checkCancelled: () -> Unit = {}): List<String> {
        val text = normalize(query.take(MAX_QUERY_LENGTH))
        if (text.isEmpty()) return emptyList()
        val words = text.split(' ').filter(String::isNotEmpty).map(::Word)
        val matches = ArrayList<Pair<String, Int>>()
        for (entry in entries) {
            checkCancelled()
            var sum = 0
            var weakest = Int.MAX_VALUE
            for (word in words) {
                val score = entry.fields.maxOfOrNull { field -> score(word, field) } ?: 0
                if (score == 0) { weakest = 0; break }
                sum += score
                weakest = minOf(weakest, score)
            }
            if (weakest > 0) {
                // A weak abbreviation must never outrank an exact match for every query word.
                val phrase = entry.fields.maxOfOrNull {
                    when { it.text == text -> 100; it.text.contains(text) -> 40; else -> 0 }
                } ?: 0
                matches.add(entry.id to (weakest * 10 + sum / words.size + phrase))
            }
        }
        checkCancelled()
        // Stable catalogue order breaks ties; no random movement as metadata arrives.
        return matches.sortedByDescending { it.second }.map { it.first }.distinct()
    }

    private fun score(query: Word, field: Field): Int {
        if (field.words.any { it.text == query.text }) return 1000
        if (field.words.any { it.text.startsWith(query.text) }) return 940
        if (field.text.contains(query.text)) return 880
        val q = query.letters
        if (q.size < 3 || q.size > MAX_FUZZY_WORD) return 0
        var best = 0
        for (word in field.words) {
            val target = word.letters
            if (target.size > MAX_FUZZY_WORD) continue
            val limit = when { q.size < 4 -> 0; q.size < 8 -> 1; else -> 2 }
            if (limit > 0 && kotlin.math.abs(q.size - target.size) <= limit) {
                val edits = distance(q, target)
                if (edits <= limit) best = maxOf(best, 800 - edits * 70)
            }
            // Editor-style abbreviations: ordered letters, same word start, enough coverage.
            if (target.isNotEmpty() && q[0] == target[0] && q.size * 100 >= target.size * 45) {
                var matched = 0
                for (letter in target) if (matched < q.size && q[matched] == letter) matched++
                if (matched == q.size) best = maxOf(best, 400 + q.size * 100 / target.size)
            }
        }
        return best
    }

    /** Optimal string alignment distance: insert/delete/replace + adjacent transposition. */
    private fun distance(a: IntArray, b: IntArray): Int {
        var older = IntArray(b.size + 1)
        var previous = IntArray(b.size + 1) { it }
        var current = IntArray(b.size + 1)
        for (i in 1..a.size) {
            current[0] = i
            for (j in 1..b.size) {
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1,
                    previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    current[j] = minOf(current[j], older[j - 2] + 1)
                }
            }
            val reusable = older; older = previous; previous = current; current = reusable
        }
        return previous[b.size]
    }

    companion object {
        const val MAX_QUERY_LENGTH = 160
        private const val MAX_FUZZY_WORD = 64
        private val marks = Regex("\\p{M}+")
        private val separators = Regex("[^\\p{L}\\p{N}]+")
        fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
            .replace(marks, "").lowercase(Locale.ROOT).replace("ß", "ss")
            .replace(separators, " ").trim()
    }
}
