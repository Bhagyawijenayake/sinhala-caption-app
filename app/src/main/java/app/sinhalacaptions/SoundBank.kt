package app.sinhalacaptions

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Sound
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** Sound effects as plain samples: stereo, [RATE] per second. The preview and the export use the same ones. */
class SoundBank(private val context: Context) {
    private val folder = File(context.filesDir, "sounds").apply { mkdirs() }
    private val loaded = ConcurrentHashMap<String, ShortArray>()

    /** Reads an effect of the app, or the person's own file when [effect] is a path. Slow the first time. */
    fun load(effect: String): ShortArray = loaded.getOrPut(effect) {
        val extractor = MediaExtractor()
        try {
            if ('/' in effect) extractor.setDataSource(effect)
            else context.assets.openFd("sounds/$effect.ogg").use { extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            decode(extractor).also { if ('/' !in effect) even(it) }
        } finally {
            extractor.release()
        }
    }

    /** Makes all effects of the app about as loud as each other. They are very quiet next to a voice as they come. */
    private fun even(pcm: ShortArray) {
        val piece = min(RATE / 10 * 2, pcm.size)
        if (piece == 0) return
        var loudest = 0.0
        for (from in 0..pcm.size - piece step maxOf(1, piece / 4)) {
            var sum = 0.0
            for (i in from until from + piece) sum += pcm[i].toDouble() * pcm[i]
            loudest = maxOf(loudest, sqrt(sum / piece))
        }
        val gain = min(LOUDNESS / maxOf(1.0, loudest), 30_000.0 / maxOf(1, pcm.maxOf { abs(it.toInt()) }))
        for (i in pcm.indices) pcm[i] = (pcm[i] * gain).toInt().toShort()
    }

    /** Copies the person's sound into the app, so it still works when they move or delete the original. */
    fun add(uri: Uri): Triple<String, String, Long> {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringBeforeLast('.') ?: "My sound"
        val file = File(folder, UUID.randomUUID().toString())
        try {
            (context.contentResolver.openInputStream(uri) ?: throw CaptionException("This sound could not be opened.")).use { input ->
                file.outputStream().use { out ->
                    val some = ByteArray(1 shl 16)
                    var size = 0L
                    while (true) {
                        val n = input.read(some)
                        if (n < 0) break
                        size += n
                        if (size > MAX_BYTES) throw CaptionException("This file is too big. Please choose a short sound.")
                        out.write(some, 0, n)
                    }
                }
            }
            val samples = load(file.path)
            if (samples.isEmpty()) throw CaptionException("No sound was found in this file.")
            return Triple(file.path, name, samples.size / 2 * 1000L / RATE)
        } catch (e: Exception) {
            file.delete()
            throw e as? CaptionException ?: CaptionException("This file could not be used as a sound.")
        }
    }

    /** Deletes the copies that no project uses any more. */
    fun keepOnly(paths: Set<String>) {
        folder.listFiles()?.forEach { if (it.path !in paths) it.delete() }
    }

    private fun decode(extractor: MediaExtractor): ShortArray {
        val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            ?: throw CaptionException("No sound was found in this file.")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var out = ShortArray(RATE * 2)
            var size = 0
            // The place in the source, in frames, of the next sample to write. Between two frames it is mixed from both.
            var next = 0.0
            var read = 0L
            var oldLeft = 0f
            var oldRight = 0f
            var fed = false
            while (size < MAX_SECONDS * RATE * 2) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        fed = n < 0
                        if (fed) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buffer = codec.getOutputBuffer(o)!!
                    buffer.position(info.offset).limit(info.offset + info.size)
                    val data = buffer.slice().order(ByteOrder.nativeOrder())
                    val step = rate / RATE.toDouble()
                    repeat(info.size / (channels * if (isFloat) 4 else 2)) {
                        var left = 0f
                        var right = 0f
                        for (c in 0 until channels) {
                            val v = if (isFloat) data.float * 32767 else data.short.toFloat()
                            if (c == 0) left = v
                            if (c == 1 || channels == 1) right = v
                        }
                        while (next <= read) {
                            val part = (next - (read - 1)).toFloat()
                            if (size + 2 > out.size) out = out.copyOf(out.size * 2)
                            out[size++] = (oldLeft + (left - oldLeft) * part).toInt().coerceIn(-32768, 32767).toShort()
                            out[size++] = (oldRight + (right - oldRight) * part).toInt().coerceIn(-32768, 32767).toShort()
                            next += step
                        }
                        oldLeft = left
                        oldRight = right
                        read++
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return out.copyOf(min(size, MAX_SECONDS * RATE * 2))
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }

    /** Writes all sounds of a video into one sound file, which the export then mixes with the voice. */
    fun render(sounds: List<Sound>, durationMs: Long, file: File, stopped: () -> Boolean) {
        val parts = sounds.mapNotNull { s -> runCatching { load(s.effect) }.getOrNull()?.let { s to it } }
        fun frame(ms: Long) = ms * RATE / 1000
        val total = min(frame(durationMs), parts.maxOfOrNull { (s, pcm) -> frame(s.startMs) + pcm.size / 2 } ?: 0)
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0)
            val bytes = (total * 4).toInt()
            out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
                .putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(bytes).array())
            var from = 0L
            while (from < total && !stopped()) {
                val n = min(RATE.toLong(), total - from).toInt()
                val mix = FloatArray(n * 2)
                for ((s, pcm) in parts) {
                    val at = frame(s.startMs) - from
                    for (k in maxOf(0L, at).toInt() until min(n.toLong(), at + pcm.size / 2).toInt()) {
                        val i = ((k - at) * 2).toInt()
                        mix[k * 2] += pcm[i] * s.volume
                        mix[k * 2 + 1] += pcm[i + 1] * s.volume
                    }
                }
                val chunk = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (v in mix) chunk.putShort(v.toInt().coerceIn(-32768, 32767).toShort())
                out.write(chunk.array())
                from += n
            }
        }
    }

    companion object {
        /** How loud the loudest tenth of a second of an effect is. */
        private const val LOUDNESS = 5500.0
        const val RATE = 44_100
        const val MAX_SECONDS = 60
        private const val MAX_BYTES = 40_000_000L
    }
}

/** Plays effects over the preview, and when the person taps one to hear it. */
class SoundPlayer(private val bank: SoundBank) {
    @Volatile private var turn = 0

    fun stop() { turn++ }

    fun play(effect: String, volume: Float, fromMs: Long = 0) {
        val mine = turn
        thread(name = "effect", isDaemon = true) {
            val pcm = runCatching { bank.load(effect) }.getOrNull() ?: return@thread
            var at = (fromMs * SoundBank.RATE / 1000 * 2).toInt()
            if (at >= pcm.size || mine != turn) return@thread
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SoundBank.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
            val room = AudioTrack.getMinBufferSize(SoundBank.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val track = runCatching {
                AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(room).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
            }.getOrNull() ?: return@thread
            try {
                track.setVolume(volume.coerceIn(0f, 1f))
                track.play()
                while (at < pcm.size && mine == turn) {
                    val n = track.write(pcm, at, min(2048, pcm.size - at))
                    if (n <= 0) break
                    at += n
                }
                if (mine == turn) { track.stop(); Thread.sleep(room * 1000L / (SoundBank.RATE * 4) + 60) } else track.pause()
            } finally {
                track.release()
            }
        }
    }
}
