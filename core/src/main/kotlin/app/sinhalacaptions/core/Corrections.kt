package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * A word that the person fixed. With [always], [heard] is replaced by [right] in every new video. Without it, Gemini is
 * only told about it, because the same word may be right somewhere else, as with බලන්න and බලන්නේ.
 */
data class Correction(val heard: String, val right: String, val always: Boolean)

object Corrections {
    private const val MOST = 200
    private const val MOST_SENT = 60

    /** The words that were changed one for one between [old] and [new]. Rewritten captions teach nothing about single words. */
    fun between(old: List<String>, new: List<String>): List<Correction> {
        if (old.size != new.size) return emptyList()
        return old.zip(new).mapNotNull { (a, b) ->
            val heard = Words.bare(a)
            val right = Words.bare(b)
            if (heard == right || heard.isEmpty() || right.isEmpty() || right.none { it.isLetter() }) null
            else Correction(heard, right, isSpelling(heard, right))
        }
    }

    /** Adds [made] to [known], newest first. [recent] are the ones made in this video: changing such a word again corrects the correction. */
    fun learn(known: List<Correction>, made: List<Correction>, recent: Set<Correction>): List<Correction> {
        var all = known
        for (new in made) {
            val first = all.find { it in recent && it.right == new.heard }
            val next = if (first == null) new else Correction(first.heard, new.right, isSpelling(first.heard, new.right))
            all = all.filter { it != first && it.heard != next.heard }
            if (next.heard != next.right) all = listOf(next) + all
        }
        return all.take(MOST)
    }

    /** Fixes the words that are always replaced. Full stops and other signs around a word stay. */
    fun apply(text: String, known: List<Correction>): String {
        val always = known.filter { it.always }.associateBy { it.heard.lowercase() }
        if (always.isEmpty()) return text
        return Words.split(text).joinToString(" ") { word ->
            val bare = Words.bare(word)
            always[bare.lowercase()]?.let { word.replaceFirst(bare, it.right) } ?: word
        }
    }

    fun forPrompt(known: List<Correction>): String = known.take(MOST_SENT).joinToString("\n") { "- ${it.heard} → ${it.right}" }

    /** A name in the wrong alphabet, or a small slip in an English word. Both are wrong everywhere, not only in this sentence. */
    private fun isSpelling(heard: String, right: String): Boolean {
        val a = heard.any { it in SINHALA }
        val b = right.any { it in SINHALA }
        if (a != b) return minOf(heard.length, right.length) >= 3
        if (a) return false
        if (heard.equals(right, ignoreCase = true)) return true
        return minOf(heard.length, right.length) >= 4 && distance(heard.lowercase(), right.lowercase()) <= maxOf(1, right.length / 4)
    }

    private val SINHALA = '\u0D80'..'\u0DFF'

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    fun toJson(all: List<Correction>): String = JSONArray(all.map { JSONObject().put("heard", it.heard).put("right", it.right).put("always", it.always) }).toString()
    fun fromJson(text: String): List<Correction> = JSONArray(text).objects().map { Correction(it.getString("heard"), it.getString("right"), it.optBoolean("always")) }
}
