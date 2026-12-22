package app.sinhalacaptions

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.sinhalacaptions.core.Caption
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

data class VideoInfo(val width: Int, val height: Int, val fps: Float, val bitrate: Int, val durationMs: Long, val hdr: Boolean) {
    /** Saving again always costs a little detail, so the new file gets more data than the original had. */
    val exportBitrate: Int
        get() = max(bitrate * 1.3, width.toDouble() * height * fps * 0.13).coerceIn(4_000_000.0, 120_000_000.0).toInt()

    companion object {
        fun read(context: Context, uri: Uri): VideoInfo {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                fun number(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
                val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
                val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val frames = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                val fps = if (frames > 0 && duration > 0) frames * 1000f / duration else 30f
                val transfer = number(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)
                return VideoInfo(
                    if (turned) h else w, if (turned) w else h, fps.coerceIn(10f, 240f),
                    number(MediaMetadataRetriever.METADATA_KEY_BITRATE).toInt(), duration,
                    hdr = transfer == 6L || transfer == 7L,
                )
            } finally {
                r.release()
            }
        }
    }
}

/** Supplies the caption picture for each video frame, redrawing only when the caption changes. */
@OptIn(UnstableApi::class)
class CaptionOverlay(context: Context, private val captions: List<Caption>) : BitmapOverlay() {
    private val painter = CaptionPainter(context)
    private lateinit var video: Size
    private var shown: CaptionFrame? = null
    private var bitmap: Bitmap? = null
    // The strip is placed by its centre. This scale runs from 1 at the top to -1 at the bottom.
    private val settings = StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, 1f - 2f * CaptionPainter.POSITION)
        .build()

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        video = videoSize
        shown = null
        bitmap = null
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val frame = CaptionFrame.at(captions, presentationTimeUs / 1000)
        bitmap?.let { if (frame == shown) return it }
        val strip = Bitmap.createBitmap(video.width, max(2, (video.height * CaptionPainter.STRIP).toInt()), Bitmap.Config.ARGB_8888)
        if (frame != null) {
            painter.draw(Canvas(strip), frame.caption, frame.activeWord, video.width, video.height, strip.height / 2f)
        }
        shown = frame
        bitmap = strip
        return strip
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
}

@OptIn(UnstableApi::class)
class VideoExporter(
    private val context: Context,
    private val onProgress: (Int) -> Unit,
    private val onDone: (Uri, VideoInfo) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private val file = File(context.cacheDir, "export.mp4")

    /** [shortSide] is null to keep the original size. The size is only ever changed when the person picks one. */
    fun start(video: Uri, info: VideoInfo, captions: List<Caption>, shortSide: Int?) {
        file.delete()
        val effects = mutableListOf<Effect>()
        var bitrate = info.exportBitrate
        if (shortSide != null && shortSide < min(info.width, info.height)) {
            val scale = shortSide.toFloat() / min(info.width, info.height)
            fun even(v: Int) = (v * scale / 2).toInt() * 2
            effects += Presentation.createForWidthAndHeight(even(info.width), even(info.height), Presentation.LAYOUT_SCALE_TO_FIT)
            bitrate = info.copy(width = even(info.width), height = even(info.height), bitrate = 0).exportBitrate
        }
        effects += OverlayEffect(listOf(CaptionOverlay(context, captions)))

        val item = EditedMediaItem.Builder(MediaItem.fromUri(video)).setEffects(Effects(emptyList(), effects)).build()
        val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
            // Captions can't be drawn on HDR colours, so HDR videos are converted to standard colours.
            .setHdrMode(
                if (info.hdr) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR
            )
            .build()
        // Without fallback the export fails instead of quietly lowering the size or quality.
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .setEnableFallback(shortSide != null)
            .build()
        val t = Transformer.Builder(context).setEncoderFactory(encoders)
            // Slow phones can need a while per frame at large sizes, so allow more than the usual 25 seconds.
            .setMaxDelayBetweenMuxerSamplesMs(120_000)
            .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                transformer = null
                Thread {
                    val saved = runCatching { saveToGallery() to VideoInfo.read(context, Uri.fromFile(file)) }
                    file.delete()
                    main.post {
                        saved.fold({ onDone(it.first, it.second) }, { onError("The video could not be saved: ${it.message}") })
                    }
                }.start()
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                transformer = null
                file.delete()
                onError("${exportException.errorCodeName}: ${exportException.cause?.message ?: exportException.message}")
            }
        }).build()
        transformer = t
        t.start(composition, file.path)
        val holder = ProgressHolder()
        main.post(object : Runnable {
            override fun run() {
                if (transformer !== t) return
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                main.postDelayed(this, 500)
            }
        })
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
        file.delete()
    }

    private fun saveToGallery(): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "captions-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Sinhala Captions")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("the gallery refused the file")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("the gallery refused the file")).use { out ->
                file.inputStream().use { it.copyTo(out, 1 shl 20) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
