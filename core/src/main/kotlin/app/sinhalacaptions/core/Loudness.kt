package app.sinhalacaptions.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The first step of [Aligner]: finds about when each word is said, only from how loud the sound is.
 *
 * It picks the word times that fit the sound best as a whole: words lie on voice and not on silence, take about as
 * long as their syllables need, begin where the sound rises, and stay near the time that Gemini gave their line.
 */
internal object Loudness {
    private const val HOP = SPEECH_RATE / 50
    private const val FRAME_MS = 20L
    /** How far a word may move from its rough time. */
    private const val REACH = 125
    private const val LONGEST = 90
    private const val SHORTEST = 3
    private const val FAR = 1e9f

    /** [clear] is false when the voice hardly stands out, for example under loud music. */
    class Result(val words: List<Word>, val clear: Boolean)

    fun align(pcm: ShortArray, words: List<Word>): Result {
        val sound = Sound.of(pcm) ?: return Result(words, false)
        return Result(place(sound, words), sound.contrast >= 9)
    }

    private fun place(sound: Sound, words: List<Word>): List<Word> {
        val n = words.size
        val frames = sound.voice.size
        if (n == 0 || frames < SHORTEST * n + 2) return words
        val rough = IntArray(n) { (words[it].startMs / FRAME_MS).toInt().coerceIn(0, frames - 1) }
        val syllables = FloatArray(n) { syllables(words[it].text) + EXTRA }

        // How fast this person speaks, from the voiced time around the lines.
        val used = BooleanArray(frames)
        words.forEach { w -> for (t in (w.startMs / FRAME_MS).toInt() until min(frames, (w.endMs / FRAME_MS).toInt() + 1)) if (t >= 0) used[t] = true }
        var voiced = 0f
        for (t in 0 until frames) if (used[t]) voiced += sound.voice[t]
        val pace = (voiced / syllables.sum()).coerceIn(5f, 14f)

        // Added up, so that the voice between any two moments is one subtraction.
        val sum = FloatArray(frames + 1)
        for (t in 0 until frames) sum[t + 1] = sum[t] + sound.voice[t]

        // Each syllable is a small peak in loudness, so the peaks inside a word are counted too.
        val peaks = FloatArray(frames + 1)
        for (t in 0 until frames) peaks[t + 1] = peaks[t] + sound.peak[t]
        val spoken = IntArray(n) { syllables(words[it].text) }

        // from[i][k]: lowest cost if word i begins at low[i] + k. The other arrays remember how it was reached.
        val low = IntArray(n) { max(0, rough[it] - REACH) }
        val size = IntArray(n) { min(frames, rough[it] + REACH) - low[it] + 1 }
        val ends = Array(n) { IntArray(0) }
        val length = Array(n) { IntArray(0) }
        var start = FloatArray(size[0]) { near(low[0] + it - rough[0], true) - sound.rise(low[0] + it) }
        for (i in 0 until n) {
            // Lowest cost if word i ends at low[i] + k.
            val reach = min(size[i] + LONGEST, frames - low[i] + 1)
            val end = FloatArray(reach) { FAR }
            val took = IntArray(reach)
            val wanted = syllables[i] * pace
            val odd = FloatArray(LONGEST + 1) { d -> if (d == 0) FAR else ln(d / wanted).let { it * it * LENGTH } }
            for (k in 0 until size[i]) {
                val cost = start[k]
                if (cost >= FAR) continue
                for (d in SHORTEST..min(LONGEST, reach - 1 - k)) {
                    val quiet = d - (sum[low[i] + k + d] - sum[low[i] + k])
                    val c = cost + odd[d] + quiet * SILENT + abs(peaks[low[i] + k + d] - peaks[low[i] + k] - spoken[i]) * COUNT
                    if (c < end[k + d]) { end[k + d] = c; took[k + d] = d }
                }
            }
            length[i] = took
            if (i == n - 1) {
                // The last word ends where it is cheapest. From there the way back is read off.
                var best = 0
                for (k in end.indices) if (end[k] < end[best]) best = k
                if (end[best] >= FAR) return words
                return readBack(words, low, length, ends, low[i] + best)
            }
            val newLine = words[i + 1].line != words[i].line
            val next = FloatArray(size[i + 1]) { FAR }
            val cameFrom = IntArray(size[i + 1])
            var pause = FAR
            var pauseFrom = 0
            var added = low[i] - 1
            for (k in next.indices) {
                val t = low[i + 1] + k
                // A pause of at least 60 ms may lie between the words. Voice inside it speaks against that.
                while (added < t - 3) {
                    added++
                    val e = added - low[i]
                    if (e in 0 until reach && end[e] < FAR) {
                        val c = end[e] - sum[min(frames, added)] * SKIPPED
                        if (c < pause) { pause = c; pauseFrom = added }
                    }
                }
                val here = t - low[i]
                var c = if (here in 0 until reach) end[here] else FAR
                var f = t
                if (pause < FAR / 2) {
                    val p = pause + sum[min(frames, t)] * SKIPPED + if (newLine) PAUSE / 2 else PAUSE
                    if (p < c) { c = p; f = pauseFrom }
                }
                if (c < FAR) next[k] = c + near(t - rough[i + 1], newLine) - sound.rise(t)
                cameFrom[k] = f
            }
            ends[i + 1] = cameFrom
            start = next
        }
        return words
    }

    private fun readBack(words: List<Word>, low: IntArray, length: Array<IntArray>, ends: Array<IntArray>, last: Int): List<Word> {
        val out = words.toMutableList()
        var end = last
        for (i in words.indices.reversed()) {
            val begin = end - length[i][end - low[i]]
            out[i] = words[i].copy(startMs = begin * FRAME_MS, endMs = end * FRAME_MS)
            if (i > 0) end = ends[i][begin - low[i]]
        }
        return out
    }

    /** Only the first word of a line has a time that Gemini really gave. */
    private fun near(off: Int, given: Boolean): Float {
        val s = off * FRAME_MS / 1000f / 0.47f
        return ln(1 + s * s) * if (given) GIVEN else GUESSED
    }

    private const val LENGTH = 9.0f
    private const val SILENT = 0.54f
    private const val SKIPPED = 0.174f
    private const val PAUSE = 2.9f
    private const val GIVEN = 2.0f
    private const val GUESSED = 0.35f
    private const val COUNT = 1.25f
    private const val RISE = 1.96f
    private const val EXTRA = 1.33f

    /** About how many syllables are spoken. In Sinhala each consonant carries a vowel unless a sign (්) takes it away. */
    internal fun syllables(word: String): Int {
        var count = 0
        var latin = ""
        fun endLatin() { if (latin.isNotEmpty()) { count += latin(latin); latin = "" } }
        word.forEachIndexed { i, c ->
            if (c in 'a'..'z' || c in 'A'..'Z') { latin += c; return@forEachIndexed }
            endLatin()
            when (c) {
                in '\u0D85'..'\u0D96' -> count++
                in '\u0D9A'..'\u0DC6' -> if (word.getOrNull(i + 1) != '\u0DCA') count++
                in '0'..'9' -> count += 2
            }
        }
        endLatin()
        return max(1, count)
    }

    private fun latin(word: String): Int {
        // Short all-capital words, such as TV, are said letter by letter.
        if (word.length in 2..4 && word.all { it.isUpperCase() }) return word.length
        val w = word.lowercase()
        var groups = w.indices.count { i -> w[i] in "aeiouy" && (i == 0 || w[i - 1] !in "aeiouy") }
        if (groups > 1 && w.endsWith("e") && !w.endsWith("le")) groups--
        return max(1, groups)
    }

    /** For each 20 ms: how surely someone is speaking (0 to 1), if a syllable peaks, and how much the sound rises there. */
    private class Sound(val voice: FloatArray, val peak: FloatArray, private val rises: FloatArray, val contrast: Float) {
        fun rise(t: Int) = if (t < rises.size) rises[t] * RISE else 0f

        companion object {
            fun of(pcm: ShortArray): Sound? {
                val n = pcm.size / HOP
                if (n < 25) return null
                val db = loudness(pcm, n)
                // What counts as quiet and loud changes with music and distance, so it is judged for each part.
                val block = 50
                val side = 200
                val blocks = n / block + 1
                val floor = FloatArray(blocks)
                val top = FloatArray(blocks)
                for (b in 0 until blocks) {
                    val some = db.copyOfRange(max(0, b * block - side), min(n, b * block + side)).also { it.sort() }
                    floor[b] = some[some.size / 10]
                    top[b] = some[some.size * 9 / 10]
                }
                val contrast = blocks.let { n -> FloatArray(n) { top[it] - floor[it] }.also { it.sort() }[n / 2] }
                val voice = FloatArray(n) { t ->
                    val b = t / block
                    val c = min(blocks - 1, b + 1)
                    val part = t % block / block.toFloat()
                    val low = floor[b] + (floor[c] - floor[b]) * part
                    val range = max(9f, top[b] + (top[c] - top[b]) * part - low)
                    ((db[t] - low) / range / 0.4f - 0.1f).coerceIn(0f, 1f)
                }
                val rises = FloatArray(n) { t ->
                    val before = (db[max(0, t - 2)] + db[max(0, t - 1)]) / 2
                    val after = (db[t] + db[min(n - 1, t + 1)]) / 2
                    ((after - before) / 12f).coerceIn(0f, 1f) 
                }
                val even = FloatArray(n) { t -> var v = 0f; for (i in -2..2) v += db[(t + i).coerceIn(0, n - 1)] * (3 - abs(i)); v / 9 }
                val peak = FloatArray(n) { t ->
                    val highest = t in 3 until n - 3 && (t - 3..t + 3).all { even[it] <= even[t] }
                    if (highest && voice[t] > 0.4f && even[t] > min(even[max(0, t - 5)], even[min(n - 1, t + 5)]) + 1) 1f else 0f
                }
                return Sound(voice, peak, rises, contrast)
            }

            /** Loudness of the range where voices are, so that bass and hiss count less. */
            private fun loudness(pcm: ShortArray, n: Int): FloatArray {
                var slow = 0f
                var smooth = 0f
                return FloatArray(n) { t ->
                    var power = 0.0
                    for (i in t * HOP until (t + 1) * HOP) {
                        val x = pcm[i].toFloat()
                        slow += (x - slow) * 0.11f
                        smooth += (x - slow - smooth) * 0.65f
                        power += smooth * smooth
                    }
                    (20 * log10(sqrt(power / HOP) + 3.0)).toFloat()
                }
            }
        }
    }
}
