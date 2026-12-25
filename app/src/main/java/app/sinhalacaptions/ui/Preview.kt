package app.sinhalacaptions.ui

import android.graphics.RectF
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.sinhalacaptions.CaptionPainter
import app.sinhalacaptions.Fonts
import app.sinhalacaptions.Studio
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Word
import app.sinhalacaptions.core.Words
import kotlin.math.abs

/** Where TikTok puts its own buttons and text on a full-screen video, as shares of the screen. Approximate. */
object TikTok {
    val rail = RectF(0.85f, 0.42f, 1f, 0.88f)
    val info = RectF(0f, 0.80f, 0.80f, 0.94f)
    val top = RectF(0f, 0f, 1f, 0.075f)
    fun covers(c: RectF) = listOf(rail, info, top).any { RectF.intersects(it, c) }
    fun fits(width: Int, height: Int) = height > width * 1.5f
}

/** The playing video with its captions on top. Tap to play, drag to move the caption. */
@Composable
fun VideoStage(studio: Studio, playing: Boolean, time: State<Long>, modifier: Modifier = Modifier) {
    val info = studio.info ?: return
    val style by rememberUpdatedState(studio.project?.style ?: Style())
    // Before there are captions, sample words show how the look will be on this video.
    val sample = studio.cues.isEmpty()
    val clock = rememberClock(sample)
    val cues by rememberUpdatedState(if (sample) Words.group(sampleWords, style.wordsPerCue) else studio.cues)
    val isPlaying by rememberUpdatedState(playing)
    val painter = remember { CaptionPainter(studio.fonts) }
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var covered by remember { mutableStateOf(false) }
    val guide = studio.tikTokGuide && TikTok.fits(info.width, info.height) && studio.cues.isNotEmpty()

    BoxWithConstraints(modifier, Alignment.Center) {
        val fit = minOf(maxWidth / info.width, maxHeight / info.height)
        Box(Modifier.size(fit * info.width, fit * info.height).clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
            AndroidView({ TextureView(it).also(studio.player::setVideoTextureView) }, Modifier.fillMaxSize(), onRelease = studio.player::clearVideoTextureView)
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Video. Tap to play or pause. Drag to move the caption." }
                    .pointerInput(Unit) { detectTapGestures { studio.togglePlay() } }
                    .pointerInput(Unit) {
                        var across = 0f
                        var down = 0f
                        detectDragGestures(
                            onDragStart = { across = style.across; down = style.position; dragging = true },
                            onDragEnd = { dragging = false; studio.captionDragged() }, onDragCancel = { dragging = false },
                        ) { change, move ->
                            change.consume()
                            across = (across + move.x / size.width).coerceIn(0f, 1f)
                            down = (down + move.y / size.height).coerceIn(0f, 1f)
                            // Holds on to the middle, so centred captions are easy to get.
                            val snapped = if (abs(across - 0.5f) < 0.03f) 0.5f else across
                            if (snapped == 0.5f && style.across != 0.5f) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            studio.restyle { it.copy(across = snapped, position = down) }
                        }
                    },
            ) {
                if (guide) tikTokGuide()
                if (dragging && style.across == 0.5f) drawLine(Flame, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2.dp.toPx())
                val now = if (sample) clock.value % (sampleWords.last().endMs + 500) else time.value
                val current = Words.at(cues, now)
                // While paused between captions, show the next one so there is always something to style and move.
                val cue = current ?: if (sample || !isPlaying || dragging) cues.firstOrNull { it.startMs >= now } ?: cues.lastOrNull() else null
                if (cue != null) {
                    val at = if (current != null && (sample || isPlaying)) now else maxOf(now, cue.startMs + 400).coerceAtMost(maxOf(cue.endMs - 1, cue.startMs))
                    var where = RectF()
                    drawIntoCanvas {
                        val c = it.nativeCanvas
                        c.save()
                        c.scale(size.width / info.width, size.height / info.height)
                        // A paused caption stays in view, also at its very end.
                        where = painter.draw(c, cue, at, if (style.leave && !isPlaying && !sample) style.copy(leave = false) else style, info.width, info.height)
                        c.restore()
                    }
                    if (dragging) drawRoundRect(
                        Color.White.copy(alpha = 0.8f), Offset(where.left / info.width * size.width, where.top / info.height * size.height),
                        Size(where.width() / info.width * size.width, where.height() / info.height * size.height),
                        CornerRadius(8.dp.toPx()), Stroke(1.5.dp.toPx()),
                    )
                    val hit = guide && TikTok.covers(RectF(where.left / info.width, where.top / info.height, where.right / info.width, where.bottom / info.height))
                    if (hit != covered) covered = hit
                } else if (covered && !guide) covered = false
            }
            AnimatedVisibility(!playing && !dragging, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.size(52.dp).background(Night.copy(alpha = 0.55f), CircleShape), Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(30.dp), Cream)
                }
            }
            AnimatedVisibility(sample || studio.dragTip && !dragging, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                Text(if (sample) "Sample words" else "Drag the words to move them", Modifier.padding(10.dp).background(if (sample) Night.copy(alpha = 0.6f) else Sun, RoundedCornerShape(10.dp)).padding(10.dp, 6.dp),
                    if (sample) Cream else OnFlame, style = MaterialTheme.typography.labelMedium)
            }
            AnimatedVisibility(guide && covered, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                Text("TikTok may cover this", Modifier.padding(8.dp).background(Sun, RoundedCornerShape(8.dp)).padding(8.dp, 5.dp),
                    OnFlame, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** A drawing of TikTok's own controls. It is only a guide on this screen and is never part of the exported video. */
private fun DrawScope.tikTokGuide() {
    val ink = Color.White.copy(alpha = 0.75f)
    val zone = Color(0xFFFF4D5E).copy(alpha = 0.22f)
    for (r in listOf(TikTok.rail, TikTok.info, TikTok.top))
        drawRect(zone, Offset(r.left * size.width, r.top * size.height), Size(r.width() * size.width, r.height() * size.height))
    val x = size.width * 0.925f
    val r = size.width * 0.045f
    val rows = 6
    for (i in 0 until rows) {
        val y = size.height * (0.46f + i * 0.076f)
        if (i == 0 || i == rows - 1) drawCircle(ink, r * 1.15f, Offset(x, y), style = Stroke(r * 0.3f)) else drawCircle(ink, r, Offset(x, y))
        if (i in 1 until rows - 1) drawLine(ink, Offset(x - r * 0.6f, y + r * 1.6f), Offset(x + r * 0.6f, y + r * 1.6f), r * 0.28f)
    }
    val left = size.width * 0.04f
    for ((i, w) in listOf(0.26f, 0.66f, 0.5f).withIndex()) {
        val y = size.height * (0.825f + i * 0.036f)
        drawLine(ink, Offset(left, y), Offset(left + size.width * w, y), size.height * if (i == 0) 0.013f else 0.009f)
    }
    for (w in listOf(0.36f, 0.58f)) drawLine(ink, Offset(size.width * w, size.height * 0.045f), Offset(size.width * (w + 0.13f), size.height * 0.045f), size.height * 0.009f)
}

private val sampleWords = Words.split("අද අපි ලස්සන video එකක් බලමු").mapIndexed { i, w -> Word(w, i * 420L, i * 420L + 420, 0) }

/** A running clock for the style samples, shared so that they all move together. */
@Composable
fun rememberClock(on: Boolean = true): State<Long> {
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        val start = withFrameMillis { it } - clock.longValue
        while (true) withFrameMillis { clock.longValue = it - start }
    }
    return clock
}

/** A small looping caption in the given style. */
@Composable
fun StyleSample(style: Style, fonts: Fonts, clock: State<Long>, modifier: Modifier = Modifier) {
    val painter = remember { CaptionPainter(fonts) }
    val cues: List<Cue> = remember(style.wordsPerCue) { Words.group(sampleWords, if (style.wordsPerCue == Words.AUTO) 3 else minOf(style.wordsPerCue, 3)) }
    val shown = remember(style) { style.copy(across = 0.5f, position = 0.5f, size = (style.size * 2.5f).coerceIn(0.17f, 0.27f)) }
    // Between two rounds the last words stay instead of leaving an empty card.
    val still = remember(shown) { shown.copy(leave = false) }
    Canvas(modifier) {
        val t = clock.value % (sampleWords.last().endMs + 500)
        val now = Words.at(cues, t)
        val cue = now ?: cues.last()
        drawIntoCanvas { painter.draw(it.nativeCanvas, cue, t, if (now == null) still else shown, size.width.toInt(), size.height.toInt()) }
    }
}
