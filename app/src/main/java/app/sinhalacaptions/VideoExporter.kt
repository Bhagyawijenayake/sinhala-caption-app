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
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Words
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

/** Supplies the caption picture for each video frame, redrawing only when it looks different from the last one. */
@OptIn(UnstableApi::class)
class CaptionOverlay(fonts: Fonts, private val cues: List<Cue>, private val style: Style) : BitmapOverlay() {
    private val painter = CaptionPainter(fonts)
    private lateinit var video: Size
    private var bitmap: Bitmap? = null
    private lateinit var plain: Bitmap
    private lateinit var pixels: IntArray
    private var shown: Any? = null
    /** Only a strip around the caption is sent for each frame, which keeps 4K exports quick. */
    private var top = 0
    private var height = 0
    private lateinit var place: OverlaySettings

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        video = videoSize
        bitmap = null
        val tallest = min(video.width, video.height) * style.size * 1.7f * 5
        height = min(video.height, tallest.toInt() / 2 * 2)
        top = (style.position * video.height - height / 2f).toInt().coerceIn(0, video.height - height)
        // This scale runs from 1 at the top of the picture to -1 at the bottom.
        place = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, 1f - 2f * (top + height / 2f) / video.height).build()
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = place

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val time = presentationTimeUs / 1000
        val cue = Words.at(cues, time)
        val look: Any? = when {
            cue == null -> "empty"
            CaptionPainter.moving(cue, time, style) -> null
            else -> Triple(cue, cue.activeWord(time), CaptionPainter.glowLevel(cue, time, style))
        }
        bitmap?.let { if (look != null && look == shown) return plain }
        // One bitmap is reused. Drawing on it changes its generation, which tells the exporter to read it again.
        val target = bitmap?.also { it.eraseColor(0) }
            ?: Bitmap.createBitmap(video.width, height, Bitmap.Config.ARGB_8888).also {
                bitmap = it
                plain = Bitmap.createBitmap(video.width, height, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
                pixels = IntArray(video.width * height)
            }
        if (cue != null) painter.draw(Canvas(target).apply { translate(0f, -top.toFloat()) }, cue, time, style, video.width, video.height)
        shown = look
        // Android stores see-through colours already darkened, and the exporter darkens them again,
        // which would turn a neon glow into a grey shadow. So it gets the plain colours instead.
        target.getPixels(pixels, 0, video.width, 0, 0, video.width, height)
        plain.setPixels(pixels, 0, video.width, 0, 0, video.width, height)
        return plain
    }
}

@OptIn(UnstableApi::class)
class VideoExporter(
    private val context: Context,
    private val fonts: Fonts,
    private val onProgress: (Int) -> Unit,
    private val onDone: (Uri, VideoInfo) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private val file = File(context.cacheDir, "export.mp4")

    /** [shortSide] is null to keep the original size. The size is only ever changed when the person picks one. */
    fun start(video: Uri, info: VideoInfo, cues: List<Cue>, style: Style, shortSide: Int?) {
        file.delete()
        val effects = mutableListOf<Effect>()
        var bitrate = info.exportBitrate
        if (shortSide != null && shortSide < min(info.width, info.height)) {
            val scale = shortSide.toFloat() / min(info.width, info.height)
            fun even(v: Int) = (v * scale / 2).toInt() * 2
            effects += Presentation.createForWidthAndHeight(even(info.width), even(info.height), Presentation.LAYOUT_SCALE_TO_FIT)
            bitrate = info.copy(width = even(info.width), height = even(info.height), bitrate = 0).exportBitrate
        }
        effects += OverlayEffect(listOf(CaptionOverlay(fonts, cues, style)))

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
            put(MediaStore.Video.Media.DISPLAY_NAME, "akuru-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Akuru")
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
