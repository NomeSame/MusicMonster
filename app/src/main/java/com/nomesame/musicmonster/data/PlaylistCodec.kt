package com.nomesame.musicmonster.data

import org.json.JSONArray

/** Decodes untrusted playlist records and allocates collision-free local IDs. */
internal object PlaylistCodec {
    const val MAX_IMPORT_CHARS = 4 * 1024 * 1024
    private const val MAX_JSON_DEPTH = 64
    data class Record(val id: String, val name: String, val songs: List<String>)

    fun parse(raw: String): List<Record>? {
        if (!hasSafeNesting(raw)) return null
        val array = try { JSONArray(raw) } catch (_: Exception) { return null }
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = when (val value = obj.opt("id")) {
                    null -> ""
                    is String -> value
                    else -> continue
                }
                val name = obj.opt("name") as? String ?: continue
                if (name.isBlank()) continue
                val songs = obj.optJSONArray("songs")
                val ids = buildList {
                    for (s in 0 until (songs?.length() ?: 0)) {
                        val value = songs?.opt(s) as? String ?: continue
                        if (value.isNotBlank()) add(value)
                    }
                }
                add(Record(id, name, ids))
            }
        }
    }

    /** Bound the recursive platform parser before calling it; respect its lenient strings/comments. */
    private fun hasSafeNesting(raw: String): Boolean {
        var depth = 0
        var quote: Char? = null
        var index = 0
        while (index < raw.length) {
            val char = raw[index++]
            if (quote != null) {
                if (char == '\\') index++ else if (char == quote) quote = null
                continue
            }
            when {
                char == '"' || char == '\'' -> quote = char
                char == '#' || (char == '/' && raw.getOrNull(index) == '/') -> {
                    while (index < raw.length && raw[index] != '\n' && raw[index] != '\r') index++
                }
                char == '/' && raw.getOrNull(index) == '*' -> {
                    val end = raw.indexOf("*/", index + 1)
                    if (end < 0) return false
                    index = end + 2
                }
                char == '[' || char == '{' -> if (++depth > MAX_JSON_DEPTH) return false
                char == ']' || char == '}' -> if (--depth < 0) return false
            }
        }
        return true // Syntax validation remains the platform parser's responsibility.
    }

    /**
     * Append only occurrence-count deficits on merge, so importing the same
     * playlist again is idempotent without collapsing intentional repetitions.
     */
    fun missingOccurrences(existing: Collection<String>, incoming: List<String>): List<String> {
        val remaining = existing.groupingBy { it }.eachCount().toMutableMap()
        return incoming.filter { id ->
            val count = remaining[id] ?: 0
            if (count > 0) {
                remaining[id] = count - 1
                false
            } else true
        }
    }

    fun nextSequence(ids: Collection<String>, minimum: Int = 0): Int {
        val occupied = ids.toHashSet()
        val maximum = ids.mapNotNull {
            if (it.startsWith("playlist_")) {
                it.removePrefix("playlist_").toIntOrNull()?.takeIf { number -> number >= 0 }
            } else null
        }.maxOrNull()
        // At MAX_VALUE the next available gap is used, without wrapping negative.
        var candidate = if (maximum == Int.MAX_VALUE) minimum.coerceAtLeast(0)
            else maxOf(minimum.coerceAtLeast(0), maximum?.plus(1) ?: 0)
        while ("playlist_$candidate" in occupied) {
            candidate = if (candidate == Int.MAX_VALUE) 0 else candidate + 1
        }
        return candidate
    }
}
