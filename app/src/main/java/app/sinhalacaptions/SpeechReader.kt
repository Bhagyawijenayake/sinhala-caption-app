package app.sinhalacaptions

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.SPEECH_RATE
import app.sinhalacaptions.core.SpeechBuffer
import java.nio.ByteOrder

object SpeechReader {
    private const val MAX_MINUTES = 15

    /** Decodes the video's sound to 16 kHz mono. The picture is never read, so it never leaves the phone. */
    fun read(context: Context, video: Uri): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, video, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: throw CaptionException("This video has no sound.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (format.containsKey(MediaFormat.KEY_DURATION) &&
                format.getLong(MediaFormat.KEY_DURATION) > MAX_MINUTES * 60_000_000L
            ) throw CaptionException("The test app takes videos up to $MAX_MINUTES minutes. Please choose a shorter one.")

            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            val speech = SpeechBuffer()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            while (true) {
                if (Thread.interrupted()) throw InterruptedException()
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val out = codec.outputFormat
                    rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    if (info.size > 0) {
                        // Sound can start later than the picture, and some videos have holes in it. Without the
                        // same silence here, every caption after a hole would come too early.
                        val gap = info.presentationTimeUs / 1000 - speech.size * 1000L / SPEECH_RATE
                        if (gap > 60) speech.addSilence(gap.coerceAtMost(60_000))
                        val buffer = codec.getOutputBuffer(o)!!
                        buffer.position(info.offset).limit(info.offset + info.size)
                        val data = buffer.slice().order(ByteOrder.nativeOrder())
                        val frames = info.size / (channels * if (isFloat) 4 else 2)
                        repeat(frames) {
                            var sum = 0.0
                            repeat(channels) { sum += if (isFloat) data.float * 32767.0 else data.short.toDouble() }
                            speech.add(sum / channels, rate)
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return speech.samples()
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }
}
