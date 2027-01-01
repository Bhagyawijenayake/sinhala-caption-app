package app.sinhalacaptions

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.sinhalacaptions.core.Box
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Face
import app.sinhalacaptions.core.Faces
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Finds the faces in a video on the phone itself. No picture is sent anywhere. */
class FaceFinder(private val context: Context) {
    /** A black and white picture of a video frame, in the layout that the face detector reads. */
    private class Gray(val data: ByteArray, val width: Int, val height: Int)

    /** Looks at the video a few times per second. [onProgress] gets the part that is done, from 0 to 1. */
    suspend fun find(video: Uri, durationMs: Long, onProgress: (Float) -> Unit): List<Face> = withContext(Dispatchers.Default) {
        val detector = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(SMALLEST).build())
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, video, null)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                ?: throw CaptionException("No picture was found in this video.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val turn = if (format.containsKey(MediaFormat.KEY_ROTATION)) (format.getInteger(MediaFormat.KEY_ROTATION) + 360) % 360 else 0
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            val looks = mutableListOf<Pair<Long, List<Box>>>()
            val info = MediaCodec.BufferInfo()
            var fed = false
            var nextMs = 0L
            while (true) {
                ensureActive()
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
                if (o < 0) continue
                val at = info.presentationTimeUs / 1000
                // Every frame is decoded, which is quick, but only some are looked at.
                val picture = if (info.size > 0 && at >= nextMs) codec.getOutputImage(o)?.let { image -> image.use { gray(it) } } else null
                codec.releaseOutputBuffer(o, false)
                if (picture != null) {
                    nextMs = at + EVERY_MS
                    val seen = Tasks.await(detector.process(InputImage.fromByteArray(picture.data, picture.width, picture.height, turn, InputImage.IMAGE_FORMAT_NV21)))
                    val wide = (if (turn % 180 == 0) picture.width else picture.height).toFloat()
                    val high = (if (turn % 180 == 0) picture.height else picture.width).toFloat()
                    looks += at to seen.map { it.boundingBox }.map { Box(max(0f, it.left / wide), max(0f, it.top / high), min(1f, it.right / wide), min(1f, it.bottom / high)) }
                        .filter { it.width > 0 && it.height > 0 }
                    onProgress((at / max(1f, durationMs.toFloat())).coerceIn(0f, 1f))
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            Faces.follow(looks)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            extractor.release()
            detector.close()
        }
    }

    /** Takes only the brightness, and only as many dots as the detector needs. */
    private fun gray(image: Image): Gray {
        val area = image.cropRect
        val step = max(1, min(area.width(), area.height()) / SHORT_SIDE)
        val w = area.width() / step / 2 * 2
        val h = area.height() / step / 2 * 2
        val plane = image.planes[0]
        // HDR video has two bytes for every dot, and the second holds the larger part.
        val high = if (plane.pixelStride == 2) 1 else 0
        val out = ByteArray(w * h * 3 / 2)
        // A whole row at a time, because reading single dots from the decoder's memory is slow.
        val source = plane.buffer.duplicate()
        val row = ByteArray(min(plane.rowStride, area.right * plane.pixelStride))
        for (y in 0 until h) {
            source.position((area.top + y * step) * plane.rowStride)
            source.get(row, 0, min(row.size, source.remaining()))
            var from = area.left * plane.pixelStride + high
            for (x in y * w until (y + 1) * w) { out[x] = row[from]; from += step * plane.pixelStride }
        }
        out.fill(128.toByte(), w * h, out.size)
        return Gray(out, w, h)
    }

    companion object {
        /** Time between two looks at the video. */
        const val EVERY_MS = 300L
        private const val SHORT_SIDE = 360
        /** People far in the background are left out. This is the share of the width of the picture. */
        private const val SMALLEST = 0.1f
    }
}
