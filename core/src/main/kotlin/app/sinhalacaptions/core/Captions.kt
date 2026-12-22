package app.sinhalacaptions.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** One caption line. [heard] is the first pass, [text] is what is shown and exported. */
data class Caption(
    val startMs: Long,
    val endMs: Long,
    val heard: String,
    val text: String = heard,
    val doubts: List<String> = emptyList(),
) {
    val words: List<String> get() = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
}

data class Topic(val summary: String, val words: List<String>)

/** A line as Gemini returned it, in seconds from the start of its audio piece. */
data class RawLine(val start: Double, val end: Double, val text: String)

object Timing {
    private const val MIN_LINE_MS = 250L

    /**
     * Puts one piece's lines on the video's clock: in order, inside the piece and not overlapping.
     * If the model's clock ran past the end of the audio, the whole piece is scaled back to fit.
     */
    fun place(lines: List<RawLine>, offsetMs: Long, lengthMs: Long): List<Caption> {
        val clean = lines.filter { it.text.isNotBlank() }.sortedBy { it.start }
        if (clean.isEmpty()) return emptyList()
        val lastEnd = clean.maxOf { max(it.start, it.end) } * 1000
        val scale = if (lastEnd > lengthMs * 1.05) lengthMs / lastEnd else 1.0
        val starts = clean.map { (it.start * 1000 * scale).roundToLong().coerceIn(0, lengthMs) }
        return clean.mapIndexed { i, line ->
            val limit = if (i + 1 < clean.size) starts[i + 1] else lengthMs
            val wanted = max((line.end * 1000 * scale).roundToLong(), starts[i] + MIN_LINE_MS)
            Caption(offsetMs + starts[i], offsetMs + max(starts[i], min(wanted, limit)), line.text.trim())
        }.filter { it.endMs > it.startMs }
    }

    /** Index of the word being spoken, estimated from word lengths because Gemini only times lines. */
    fun activeWord(caption: Caption, timeMs: Long): Int {
        val words = caption.words
        if (words.isEmpty()) return -1
        val weights = words.map { spokenLength(it) }
        val total = weights.sum().toDouble()
        val progress = (timeMs - caption.startMs).toDouble() / max(1, caption.endMs - caption.startMs)
        var sum = 0
        weights.forEachIndexed { i, w ->
            sum += w
            if (progress < sum / total) return i
        }
        return words.lastIndex
    }

    /** Sinhala vowel signs are separate characters but not separate sounds, so they are not counted. */
    private fun spokenLength(word: String): Int = 1 + word.count {
        val type = Character.getType(it)
        type != Character.NON_SPACING_MARK.toInt() && type != Character.COMBINING_SPACING_MARK.toInt() && it != '\u200d'
    }

    fun at(captions: List<Caption>, timeMs: Long): Caption? =
        captions.firstOrNull { timeMs >= it.startMs && timeMs < it.endMs }
}
