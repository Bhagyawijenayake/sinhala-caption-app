package app.sinhalacaptions.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds when each word is said. It compares the letters of the captions with the sound, and learns what each kind of
 * letter sounds like from this same video, so it fits the speaker, the microphone and the music, in any language.
 */
object Aligner {
    private const val HOP = SPEECH_RATE / 100
    private const val FRAME_MS = 10L
    private const val BANDS = 20
    private const val CEPS = 9
    private const val DIM = CEPS * 2
    private const val FAR = 1e12f

    /** Kinds of sounds. Finer ones would be heard too rarely in a short video to learn. */
    private const val SILENCE = 0
    private const val KINDS = 13
    // 1 a, 2 e i, 3 o u, 4 m n, 5 l r, 6 y v w, 7 s sh, 8 ch j z, 9 k p t, 10 b d g, 11 h f, 12 th


    /** Gemini's times can all be early or late by about the same amount, so more than one start is tried. */
    private val SHIFTS = listOf(0L, -400L, 400L)
    private const val ROUNDS = 5

    fun align(pcm: ShortArray, words: List<Word>): List<Word> {
        val frames = pcm.size / HOP
        if (words.isEmpty() || frames < 50) return words
        val first = Loudness.align(pcm, words)
        // Under loud music the letters can't be told apart, and loudness alone is right more often.
        if (!first.clear) return first.words
        val x = features(pcm, frames)
        val sounds = words.map { sounds(it.text) }
        return SHIFTS.mapNotNull { ms ->
            val start = if (ms == 0L) first.words else Loudness.align(pcm, words.map { it.copy(startMs = max(0, it.startMs + ms), endMs = max(1, it.endMs + ms)) }).words
            improve(x, frames, words, sounds, start)
        }.minByOrNull { it.first }?.second ?: first.words
    }

    /** Learns the sounds from the times so far, finds better times with them, and does so again. Returns the cost too. */
    private fun improve(x: FloatArray, frames: Int, words: List<Word>, sounds: List<IntArray>, start: List<Word>): Pair<Float, List<Word>>? {
        var now = start
        var cost = FAR
        var model = learn(x, frames, guess(start, sounds, frames))
        repeat(ROUNDS) { round ->
            if (Thread.interrupted()) throw InterruptedException()
            val path = fit(x, frames, words, now, sounds, model, if (round == 0) 200 else 120) ?: return null
            now = words.indices.map { i -> words[i].copy(startMs = path.start[i] * FRAME_MS, endMs = path.end[i] * FRAME_MS) }
            cost = path.cost
            model = learn(x, frames, path.kinds)
        }
        return cost to now
    }

    private class Path(val cost: Float, val start: IntArray, val end: IntArray, val kinds: ByteArray)

    /** Shares the time of each word between its sounds. */
    private fun guess(words: List<Word>, sounds: List<IntArray>, frames: Int): ByteArray {
        val kinds = ByteArray(frames)
        words.forEachIndexed { i, w ->
            val a = (w.startMs / FRAME_MS).toInt()
            val n = max(1, ((w.endMs - w.startMs) / FRAME_MS).toInt())
            for (k in 0 until n) if (a + k in 0 until frames) kinds[a + k] = sounds[i][k * sounds[i].size / n].toByte()
        }
        return kinds
    }

    /** The mean and spread of each kind of sound. */
    private class Model(val mean: Array<FloatArray>, val weight: Array<FloatArray>, val base: FloatArray) {
        fun cost(kind: Int, x: FloatArray, at: Int): Float {
            var c = base[kind]
            val m = mean[kind]
            val w = weight[kind]
            for (d in 0 until DIM) { val e = x[at + d] - m[d]; c += e * e * w[d] }
            return c
        }
    }

    private fun learn(x: FloatArray, frames: Int, kinds: ByteArray): Model {
        val mean = Array(KINDS) { FloatArray(DIM) }
        val spread = Array(KINDS) { FloatArray(DIM) }
        val count = FloatArray(KINDS)
        for (t in 0 until frames) { val k = kinds[t].toInt(); count[k]++; for (d in 0 until DIM) mean[k][d] += x[t * DIM + d] }
        // A sound that is rare in this video is pulled towards the average of its family.
        val family = Array(3) { FloatArray(DIM + 1) }
        fun of(k: Int) = if (k == 0) 0 else if (k <= 6) 1 else 2
        for (k in 0 until KINDS) { family[of(k)][DIM] += count[k]; for (d in 0 until DIM) family[of(k)][d] += mean[k][d] }
        for (k in 0 until KINDS) for (d in 0 until DIM) mean[k][d] = (mean[k][d] + PRIOR * family[of(k)][d] / max(1f, family[of(k)][DIM])) / (count[k] + PRIOR)
        for (t in 0 until frames) { val k = kinds[t].toInt(); for (d in 0 until DIM) { val e = x[t * DIM + d] - mean[k][d]; spread[k][d] += e * e } }
        val base = FloatArray(KINDS)
        for (k in 0 until KINDS) for (d in 0 until DIM) {
            // Features have a spread of 1 over the whole video.
            val s = max(0.05f, (spread[k][d] + PRIOR * 0.8f) / (count[k] + PRIOR))
            base[k] += ln(s) / 2
            spread[k][d] = 1 / (2 * s)
        }
        return Model(mean, spread, base)
    }

    private const val PRIOR = 134f
    /** Frames next to each other say much the same, so each one counts for less. */
    private const val SOUND = 0.34f
    private const val HELD = 0.89f
    private const val PAUSE = 6.7f
    private const val GIVEN = 1.33f
    private const val GUESSED = 0.1f

    /** The path through all sounds of all words, with an optional silence before each word, that costs the least. */
    private fun fit(x: FloatArray, frames: Int, given: List<Word>, now: List<Word>, sounds: List<IntArray>, model: Model, reach: Int): Path? {
        // Every sound takes at least 30 ms, so it has three steps. Silence before a word can be skipped.
        val total = sounds.sumOf { it.size * 3 + 1 } + 1
        val kind = ByteArray(total)
        val word = IntArray(total)
        val low = IntArray(total)
        val high = IntArray(total)
        val first = BooleanArray(total)
        var s = 0
        for (i in sounds.indices) {
            val a = (now[i].startMs / FRAME_MS).toInt()
            val n = ((now[i].endMs - now[i].startMs) / FRAME_MS).toInt()
            val before = if (i == 0) 0 else (now[i - 1].endMs / FRAME_MS).toInt()
            kind[s] = 0; word[s] = i; low[s] = if (i == 0) 0 else before - reach; high[s] = a + reach; s++
            sounds[i].forEachIndexed { j, k -> repeat(3) { step ->
                val mid = a + n * j / sounds[i].size
                kind[s] = k.toByte(); word[s] = i; first[s] = j == 0 && step == 0; low[s] = mid - reach; high[s] = mid + n / sounds[i].size + reach; s++
            } }
        }
        kind[s] = 0; word[s] = sounds.size; low[s] = (now.last().endMs / FRAME_MS).toInt() - reach; high[s] = frames - 1
        for (j in 0 until total) { low[j] = low[j].coerceIn(0, frames - 1); high[j] = high[j].coerceIn(low[j], frames - 1) }
        // Limits only ever go forwards.
        for (j in 1 until total) { low[j] = max(low[j], low[j - 1]); high[j] = max(high[j], high[j - 1]) }

        val back = Array(total) { ByteArray(high[it] - low[it] + 1) }
        var twoAgo: FloatArray? = null
        var oneAgo: FloatArray? = null
        for (j in 0 until total) {
            val here = FloatArray(high[j] - low[j] + 1) { FAR }
            val k = kind[j].toInt()
            // The last step of a sound may be held. Silence is one step that may be held.
            val canStay = k == 0 || j == total - 1 || word[j + 1] != word[j] || kind[j + 1] != kind[j] || stepOf(j, kind, word, first) == 2
            val line = first[j] && (word[j] == 0 || given[word[j]].line != given[word[j] - 1].line)
            val rough = if (first[j]) (given[word[j]].startMs / FRAME_MS).toInt() else 0
            for (t in low[j]..high[j]) {
                var best = FAR
                var way: Byte = 0
                if (canStay && t > low[j]) { best = here[t - 1 - low[j]] + if (k == 0) 0f else HELD; way = 0 }
                if (j == 0) { if (t == 0) best = 0f }
                else {
                    val a = oneAgo!!
                    val p = t - 1 - low[j - 1]
                    var into = 0f
                    if (first[j]) into = near(t - rough, line)
                    if (p in a.indices) { val c = a[p] + into + if (k == 0) PAUSE else 0f; if (c < best) { best = c; way = 1 } }
                    // From the last sound of the word before, with no silence between.
                    if (first[j] && kind[j - 1].toInt() == 0) {
                        if (j >= 2) { val b = twoAgo!!; val q = t - 1 - low[j - 2]; if (q in b.indices && b[q] + into < best) { best = b[q] + into; way = 2 } }
                        else if (t == 0) { best = into; way = 3 }
                    }
                }
                if (best < FAR) here[t - low[j]] = best + model.cost(k, x, t * DIM) * SOUND
                back[j][t - low[j]] = way
            }
            twoAgo = oneAgo
            oneAgo = here
        }
        // Ends in the last silence, or in the last sound.
        var j = total - 1
        var t = frames - 1
        val a = oneAgo!!
        val b = twoAgo!!
        val endA = a.getOrElse(t - low[j]) { FAR }
        val endB = b.getOrElse(t - low[j - 1]) { FAR }
        if (min(endA, endB) >= FAR) return null
        if (endB < endA) j--
        val path = Path(min(endA, endB), IntArray(sounds.size), IntArray(sounds.size), ByteArray(frames))
        while (true) {
            path.kinds[t] = kind[j]
            val i = word[j]
            if (kind[j].toInt() != 0) { path.start[i] = t; if (path.end[i] == 0) path.end[i] = t + 1 }
            when (back[j][t - low[j]].toInt()) { 1 -> j--; 2 -> j -= 2; 3 -> return path }
            if (t == 0) return path
            t--
        }
    }

    private fun stepOf(j: Int, kind: ByteArray, word: IntArray, first: BooleanArray): Int {
        var a = j
        while (kind[a - 1].toInt() != 0 && word[a - 1] == word[a] && !first[a]) a--
        return (j - a) % 3
    }

    private fun near(off: Int, given: Boolean): Float {
        val s = off / 42f
        return ln(1 + s * s) * if (given) GIVEN else GUESSED
    }

    // ---- Letters ----

    internal fun sounds(word: String): IntArray {
        val out = mutableListOf<Int>()
        var latin = ""
        fun endLatin() { if (latin.isNotEmpty()) { latin(latin, out); latin = "" } }
        word.forEachIndexed { i, c ->
            if (c in 'a'..'z' || c in 'A'..'Z' || c == '\'') { if (c != '\'') latin += c; return@forEachIndexed }
            endLatin()
            when (c) {
                in '\u0D85'..'\u0D88' -> out += 1
                in '\u0D89'..'\u0D8A', in '\u0D91'..'\u0D93' -> out += 2
                in '\u0D8B'..'\u0D8E', in '\u0D94'..'\u0D96' -> out += 3
                in '\u0D9A'..'\u0DC6' -> {
                    out += CONSONANTS[c] ?: 9
                    val next = word.getOrNull(i + 1)
                    when (next) {
                        '\u0DCA' -> {}
                        '\u0DD2', '\u0DD3', '\u0DD9', '\u0DDA', '\u0DDB' -> out += 2
                        '\u0DD4', '\u0DD6', '\u0DDC', '\u0DDD', '\u0DDE' -> out += 3
                        else -> out += 1
                    }
                }
                '\u0D82' -> out += 4
                in '0'..'9' -> DIGITS[c - '0'].forEach { out += it - '0' }
            }
        }
        endLatin()
        if (out.isEmpty()) out += 1
        return out.toIntArray()
    }

    private val DIGITS = listOf("424", "24", "24", "424", "432", "42", "42", "42", "13", "424")

    private val CONSONANTS: Map<Char, Int> = buildMap {
        fun put(letters: String, kind: Int) = letters.forEach { put(it, kind) }
        put("කඛටඨපඵ", 9); put("ගඝඬඩඪදධබභඟඳඹ", 10); put("චඡජඣඦ", 8); put("තථ", 12)
        put("ඞඤඥණනමං", 4); put("යව", 6); put("රලළ", 5); put("ශෂස", 7); put("හෆ", 11)
    }

    private fun latin(word: String, out: MutableList<Int>) {
        if (word.length in 2..4 && word.all { it.isUpperCase() }) { word.forEach { out += LETTER_NAMES[it - 'A'] }; return }
        val w = word.lowercase()
        var i = 0
        while (i < w.length) {
            val two = w.drop(i).take(2)
            val pair = when (two) { "sh" -> 7; "ch" -> 8; "th" -> 12; "ph" -> 11; "ck" -> 9; "ng" -> 4; "wh" -> 6; "ee", "ea", "ie", "ei", "ai", "ay", "ey" -> 2; "oo", "ou", "ow", "oa", "au", "aw" -> 3; else -> 0 }
            if (pair != 0) { out += pair; i += 2; continue }
            val c = w[i]
            if (c == 'e' && i == w.length - 1 && i > 1) break
            if (i > 0 && c == w[i - 1] && c !in "aeiou") { i++; continue }
            when (c) {
                'a' -> out += 1
                'e', 'i' -> out += 2
                'y' -> out += if (i == 0) 6 else 2
                'o', 'u' -> out += 3
                'm', 'n' -> out += 4
                'l', 'r' -> out += 5
                'v', 'w' -> out += 6
                's' -> out += 7
                'z', 'j' -> out += 8
                'c' -> out += if (w.getOrNull(i + 1) in listOf('e', 'i', 'y')) 7 else 9
                'k', 'p', 't', 'q' -> out += 9
                'x' -> { out += 9; out += 7 }
                'b', 'd', 'g' -> out += 10
                'h', 'f' -> out += 11
            }
            i++
        }
    }

    private val LETTER_NAMES = listOf(listOf(2), listOf(10, 2), listOf(7, 2), listOf(10, 2), listOf(2), listOf(2, 11), listOf(8, 2), listOf(2, 8), listOf(1, 2), listOf(8, 2), listOf(9, 2), listOf(2, 5), listOf(2, 4),
        listOf(2, 4), listOf(3), listOf(9, 2), listOf(9, 6, 3), listOf(1, 5), listOf(2, 7), listOf(9, 2), listOf(6, 3), listOf(6, 2), listOf(10, 10, 5, 6, 3), listOf(2, 9, 7), listOf(6, 1, 2), listOf(7, 2))

    // ---- Sound ----

    /** For each 10 ms, the shape of the sound and how it is changing, each number with mean 0 and spread 1. */
    private fun features(pcm: ShortArray, frames: Int): FloatArray {
        val n = 512
        val window = FloatArray(400) { (0.54 - 0.46 * cos(2 * PI * it / 399)).toFloat() }
        fun mel(hz: Double) = 2595 * ln(1 + hz / 700) / ln(10.0)
        val edges = IntArray(BANDS + 2) { b ->
            val m = mel(120.0) + (mel(7000.0) - mel(120.0)) * b / (BANDS + 1)
            (700 * (exp(m / 2595 * ln(10.0)) - 1) * n / SPEECH_RATE).toInt()
        }
        for (b in 1 until edges.size) edges[b] = max(edges[b], edges[b - 1] + 1)
        val turn = Array(CEPS) { c -> FloatArray(BANDS) { b -> cos(PI * c * (b + 0.5) / BANDS).toFloat() } }
        val re = FloatArray(n)
        val im = FloatArray(n)
        val fft = Fft(n)
        val ceps = FloatArray(frames * CEPS)
        val band = FloatArray(BANDS)
        for (t in 0 until frames) {
            re.fill(0f)
            im.fill(0f)
            val from = t * HOP + HOP / 2 - 200
            for (i in 0 until 400) {
                val a = pcm.getOrElse(from + i) { 0 }
                val before = pcm.getOrElse(from + i - 1) { 0 }
                re[i] = (a - 0.95f * before) * window[i]
            }
            fft.run(re, im)
            for (b in 0 until BANDS) {
                var e = 0f
                for (f in edges[b] until edges[b + 2]) {
                    val w = if (f < edges[b + 1]) (f - edges[b]).toFloat() / (edges[b + 1] - edges[b]) else (edges[b + 2] - f).toFloat() / (edges[b + 2] - edges[b + 1])
                    e += w * (re[f] * re[f] + im[f] * im[f])
                }
                band[b] = ln(e + 3e4f)
            }
            for (c in 0 until CEPS) { var v = 0f; for (b in 0 until BANDS) v += band[b] * turn[c][b]; ceps[t * CEPS + c] = v }
        }
        val out = FloatArray(frames * DIM)
        for (t in 0 until frames) for (c in 0 until CEPS) {
            out[t * DIM + c] = ceps[t * CEPS + c]
            val after = min(frames - 1, t + 2); val before = max(0, t - 2)
            out[t * DIM + CEPS + c] = ceps[after * CEPS + c] - ceps[before * CEPS + c]
        }
        for (d in 0 until DIM) {
            var sum = 0.0; var squares = 0.0
            for (t in 0 until frames) { val v = out[t * DIM + d]; sum += v; squares += v * v.toDouble() }
            val mean = (sum / frames).toFloat()
            val spread = sqrt(max(1e-6, squares / frames - (sum / frames) * (sum / frames))).toFloat()
            for (t in 0 until frames) out[t * DIM + d] = (out[t * DIM + d] - mean) / spread
        }
        return out
    }

    private class Fft(private val n: Int) {
        private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
        private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }

        fun run(re: FloatArray, im: FloatArray) {
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
            }
            var len = 2
            while (len <= n) {
                val step = n / len
                for (i in 0 until n step len) for (k in 0 until len / 2) {
                    val p = i + k; val q = p + len / 2; val w = k * step
                    val a = re[q] * c[w] - im[q] * s[w]; val b = re[q] * s[w] + im[q] * c[w]
                    re[q] = re[p] - a; im[q] = im[p] - b; re[p] += a; im[p] += b
                }
                len *= 2
            }
        }
    }
}
