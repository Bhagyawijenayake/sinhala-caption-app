package app.sinhalacaptions.core

import kotlin.math.max

/** One spoken word. [line] is the caption line Gemini heard it in. [strong] words matter most, and [emoji] is shown with it. */
data class Word(
    val text: String, val startMs: Long, val endMs: Long, val line: Int, val unsure: Boolean = false,
    val strong: Boolean = false, val emoji: String = "",
)

/** The words shown together on screen. [first] is the position of its first word in the whole video. [english] is shown below it.
 * [place] is how far down it sits when it had to move away from a face, and [fit] which of [Fit.ALL] makes it small enough for there. */
data class Cue(val first: Int, val words: List<Word>, val endMs: Long, val english: String = "", val place: Float? = null, val fit: Int = 0) {
    val startMs get() = words.first().startMs
    val text get() = words.joinToString(" ") { it.text }

    fun activeWord(timeMs: Long): Int = words.indexOfLast { timeMs >= it.startMs }.coerceAtLeast(0)
}

object Words {
    /** Show each line the way it was spoken, instead of a fixed number of words. */
    const val AUTO = 0
    private const val PAUSE_MS = 600L
    private const val HOLD_MS = 400L

    fun split(text: String): List<String> = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Gemini times lines, not words, so each word gets a share of its line based on its length. */
    fun fromLines(lines: List<Caption>): List<Word> = lines.flatMapIndexed { i, line ->
        val unsure = line.doubts.flatMap(::split).map(::bare).toSet()
        spread(split(line.text), line.startMs, line.endMs) { text, start, end -> Word(text, start, end, i, bare(text) in unsure) }
    }

    fun toLines(words: List<Word>): List<Caption> = words.groupBy { it.line }.toSortedMap().values.map { line ->
        Caption(line.first().startMs, line.last().endMs, line.joinToString(" ") { it.text })
    }

    /** Groups words for the screen, [perCue] at most. Never joins words across a pause or a full stop. */
    fun group(words: List<Word>, perCue: Int, english: List<English> = emptyList()): List<Cue> {
        val runs = mutableListOf<MutableList<Int>>()
        words.forEachIndexed { i, word ->
            val before = words.getOrNull(i - 1)
            val breaks = before == null ||
                if (perCue == AUTO) before.line != word.line
                else word.startMs - before.endMs > PAUSE_MS || before.text.last() in ".?!"
            if (breaks) runs += mutableListOf<Int>()
            runs.last() += i
        }
        val groups = if (perCue == AUTO) runs else runs.flatMap { run ->
            // Sizes differ by one at most, so a line never ends with a single word left over.
            val count = (run.size + perCue - 1) / perCue
            (0 until count).map { run.subList(run.size * it / count, run.size * (it + 1) / count) }
        }
        return groups.mapIndexed { g, group ->
            val end = words[group.last()].endMs
            val next = groups.getOrNull(g + 1)?.let { words[it.first()].startMs }
            Cue(group.first(), group.map { words[it] }, if (next != null && next - end in 0..HOLD_MS) next else end,
                english.find { words[group.first()].line in it }?.text.orEmpty())
        }
    }

    fun at(cues: List<Cue>, timeMs: Long): Cue? {
        var low = 0
        var high = cues.lastIndex
        while (low <= high) {
            val mid = (low + high) / 2
            val cue = cues[mid]
            when {
                timeMs < cue.startMs -> high = mid - 1
                timeMs >= cue.endMs -> low = mid + 1
                else -> return cue
            }
        }
        return null
    }

    /** Replaces the words of [cue] with [text]. Empty text removes them. */
    fun edit(words: List<Word>, cue: Cue, text: String): List<Word> {
        val typed = split(text)
        val old = cue.words
        val new = if (typed.size == old.size) {
            old.mapIndexed { i, w -> if (w.text == typed[i]) w else w.copy(text = typed[i], unsure = false) }
        } else {
            var i = 0
            spread(typed, old.first().startMs, old.last().endMs) { word, start, end ->
                Word(word, start, end, old[i++ * old.size / typed.size].line)
            }
        }
        return words.subList(0, cue.first) + new + words.subList(cue.first + old.size, words.size)
    }

    fun change(words: List<Word>, index: Int, edit: (Word) -> Word): List<Word> = words.mapIndexed { i, w -> if (i == index) edit(w) else w }

    /** Marks the words of [cue] as looked at. */
    fun confirm(words: List<Word>, cue: Cue): List<Word> =
        words.mapIndexed { i, w -> if (i >= cue.first && i < cue.first + cue.words.size) w.copy(unsure = false) else w }

    private fun spread(texts: List<String>, start: Long, end: Long, make: (String, Long, Long) -> Word): List<Word> {
        val weights = texts.map(::spokenLength)
        val total = max(1, weights.sum())
        var before = 0
        return texts.mapIndexed { i, text ->
            val from = start + (end - start) * before / total
            before += weights[i]
            make(text, from, start + (end - start) * before / total)
        }
    }

    internal fun bare(word: String) = word.trim { !it.isLetterOrDigit() && it.category != CharCategory.NON_SPACING_MARK && it.category != CharCategory.COMBINING_SPACING_MARK }

    /** Sinhala vowel signs are separate characters but not separate sounds, so they are not counted. */
    private fun spokenLength(word: String): Int = 1 + word.count {
        it.category != CharCategory.NON_SPACING_MARK && it.category != CharCategory.COMBINING_SPACING_MARK && it != '\u200d'
    }
}
