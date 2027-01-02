package app.sinhalacaptions

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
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
import androidx.media3.transformer.AudioEncoderSettings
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
import app.sinhalacaptions.core.Sound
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
        val letter = min(video.width, video.height) * style.size * CaptionPainter.strongSize(style) * if (style.strongFont.isEmpty()) 1f else CaptionPainter.EVEN
        // Up to five rows, and an emoji above or below them.
        val tallest = letter * (1.7f * 5 + if (style.emojis) CaptionPainter.EMOJI_SIZE * 3 else 0f) +
            if (style.english) min(video.width, video.height) * 0.05f * 6 else 0f
        val clear = style.clear && TikTok.fits(video.width, video.height)
        // Beside TikTok's buttons the rows are shorter, so there can be more of them.
        val strip = tallest * if (clear) 1.4f else 1f
        // Captions that move away from a face have a place of their own, and the strip has to reach all of them.
        val middles = (cues.map { it.place ?: style.position } + style.position).distinct().map { position ->
            if (!clear) position * video.height else TikTok.free(video.width.toFloat(), video.height.toFloat(), style.across, position).let { (position * video.height).coerceIn(it.top, it.bottom) }
        }
        height = min(video.height, (strip + middles.max() - middles.min()).toInt() / 2 * 2)
        top = ((middles.min() + middles.max() - height) / 2).toInt().coerceIn(0, video.height - height)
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

/**
 * Makes one video. The work has a thread of its own, because stopping it waits for the video encoder, which can take
 * long enough to freeze the screen. [onProgress], [onDone] and [onError] are called on the main thread, never after [cancel].
 */
@OptIn(UnstableApi::class)
class VideoExporter(
    private val context: Context,
    private val fonts: Fonts,
    private val onProgress: (Int) -> Unit,
    private val onDone: (Uri, VideoInfo) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("export").apply { start() }
    private val worker = Handler(thread.looper)
    private var transformer: Transformer? = null
    private val file = File(context.cacheDir, "export-${System.currentTimeMillis()}.mp4")
    @Volatile private var stopped = false

    private fun tell(what: () -> Unit) { main.post { if (!stopped) what() } }

    private fun finish() {
        transformer = null
        file.delete()
        File(context.cacheDir, "export-sounds-${file.nameWithoutExtension}.wav").delete()
        thread.quitSafely()
    }

    /** [shortSide] is null to keep the original size. The size is only ever changed when the person picks one. */
    fun start(video: Uri, info: VideoInfo, cues: List<Cue>, style: Style, shortSide: Int?, sounds: List<Sound> = emptyList(), bank: SoundBank) {
        worker.post {
            if (stopped) return@post
            // Files left behind when Android closed the app in the middle.
            context.cacheDir.listFiles { f -> f.name.startsWith("export") }?.forEach { it.delete() }
            runCatching {
                // The extra sounds are made into one file first. Without any, the voice is copied over untouched.
                val extra = if (sounds.isEmpty()) null else File(context.cacheDir, "export-sounds-${file.nameWithoutExtension}.wav").also { bank.render(sounds, info.durationMs, it) { stopped } }
                if (!stopped) begin(video, info, cues, style, shortSide, extra)
            }.onFailure {
                finish()
                tell { onError(it.message ?: "It did not start.") }
            }
        }
    }

    private fun begin(video: Uri, info: VideoInfo, cues: List<Cue>, style: Style, shortSide: Int?, extra: File?) {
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
        val sequences = listOfNotNull(EditedMediaItemSequence.Builder(item).build(),
            extra?.let { EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(it))).build()).build() })
        val composition = Composition.Builder(sequences)
            // Captions can't be drawn on HDR colours, so HDR videos are converted to standard colours.
            .setHdrMode(
                if (info.hdr) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_KEEP_HDR
            )
            .build()
        // Without fallback the export fails instead of quietly lowering the size or quality.
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(160_000).build())
            .setEnableFallback(shortSide != null)
            .build()
        val t = Transformer.Builder(context).setLooper(thread.looper).setEncoderFactory(encoders)
            // Slow phones can need a while per frame at large sizes, so allow more than the usual 25 seconds.
            .setMaxDelayBetweenMuxerSamplesMs(120_000)
            .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                val saved = runCatching { VideoInfo.read(context, Uri.fromFile(file)).let { saveToGallery() to it } }
                finish()
                main.post {
                    // Stopped in the last moment, so the finished video is not wanted either.
                    if (stopped) saved.onSuccess { (uri) -> Thread { context.contentResolver.delete(uri, null, null) }.start() }
                    else saved.fold({ onDone(it.first, it.second) }, { onError("The video could not be saved: ${it.message}") })
                }
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                finish()
                tell { onError("${exportException.errorCodeName}: ${exportException.cause?.message ?: exportException.message}") }
            }
        }).build()
        transformer = t
        t.start(composition, file.path)
        val holder = ProgressHolder()
        worker.post(object : Runnable {
            override fun run() {
                if (transformer !== t) return
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) { val percent = holder.progress; tell { onProgress(percent) } }
                worker.postDelayed(this, 500)
            }
        })
    }

    /** Returns at once. The encoder is let go in the background. */
    fun cancel() {
        stopped = true
        worker.post {
            runCatching { transformer?.cancel() }
            finish()
        }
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
                file.inputStream().use {
                    val some = ByteArray(1 shl 20)
                    while (true) {
                        if (stopped) throw IOException("stopped")
                        val n = it.read(some)
                        if (n < 0) break
                        out.write(some, 0, n)
                    }
                }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
