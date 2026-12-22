package app.sinhalacaptions.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

const val SPEECH_RATE = 16_000

/** Collects decoded sound as 16 kHz mono, averaging samples down so little memory is needed. */
class SpeechBuffer {
    private var data = ShortArray(SPEECH_RATE * 60)
    var size = 0
        private set
    private var phase = 0L
    private var sum = 0.0
    private var count = 0
    private var last: Short = 0

    fun addSilence(ms: Long) = repeat((ms * SPEECH_RATE / 1000).toInt()) { push(0) }

    /** [sample] is one frame already mixed to mono, in 16-bit range, at [rate] Hz. */
    fun add(sample: Double, rate: Int) {
        sum += sample
        count++
        phase += SPEECH_RATE
        while (phase >= rate) {
            phase -= rate
            if (count > 0) last = (sum / count).toInt().coerceIn(-32768, 32767).toShort()
            push(last)
            sum = 0.0
            count = 0
        }
    }

    private fun push(value: Short) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun samples(): ShortArray = data.copyOf(size)
}

data class Piece(val from: Int, val to: Int) {
    val offsetMs get() = from * 1000L / SPEECH_RATE
    val lengthMs get() = (to - from) * 1000L / SPEECH_RATE
}

object Audio {
    /** Splits into pieces of up to [maxSec], cutting at the quietest moment so words stay whole. */
    fun split(pcm: ShortArray, minSec: Int = 40, maxSec: Int = 60): List<Piece> {
        val pieces = mutableListOf<Piece>()
        val window = SPEECH_RATE / 5
        var from = 0
        while (pcm.size - from > maxSec * SPEECH_RATE) {
            var best = from + maxSec * SPEECH_RATE
            var quietest = Long.MAX_VALUE
            var at = from + minSec * SPEECH_RATE
            while (at + window <= from + maxSec * SPEECH_RATE) {
                var level = 0L
                for (i in at until at + window) level += abs(pcm[i].toInt())
                if (level < quietest) { quietest = level; best = at + window / 2 }
                at += window / 4
            }
            pieces += Piece(from, best)
            from = best
        }
        if (pcm.size - from > SPEECH_RATE / 5) pieces += Piece(from, pcm.size)
        return pieces
    }

    fun wav(pcm: ShortArray, piece: Piece): ByteArray {
        val bytes = (piece.to - piece.from) * 2
        val out = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(SPEECH_RATE).putInt(SPEECH_RATE * 2)
        out.putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
        for (i in piece.from until piece.to) out.putShort(pcm[i])
        return out.array()
    }
}
