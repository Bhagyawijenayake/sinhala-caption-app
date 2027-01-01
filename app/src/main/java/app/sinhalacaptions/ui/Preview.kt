package app.sinhalacaptions.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.sinhalacaptions.CaptionPainter
import app.sinhalacaptions.Fonts
import app.sinhalacaptions.FaceFinder
import app.sinhalacaptions.Studio
import app.sinhalacaptions.TikTok
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Faces
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Word
import app.sinhalacaptions.core.Words
import kotlin.math.abs
import kotlin.math.hypot

private val Closed = Color(0xFFFF4D5E)

/** The part where captions do not go, while it can be changed. */
private fun closedPart(studio: Studio) = studio.project?.closed?.takeIf { studio.tab == Tab.TEXT }

/** The faces at this moment, each with its number. They are shown where the switch for them is, so elsewhere a tap just plays. */
private fun facesAt(studio: Studio, now: Long): List<Pair<Int, app.sinhalacaptions.core.Box>> {
    val p = studio.project?.takeIf { it.avoidFaces && studio.tab == Tab.TEXT } ?: return emptyList()
    return p.faces.orEmpty().filter { p.closed?.holds(it.box) != true && abs(it.atMs - now) <= FaceFinder.EVERY_MS }.groupBy { it.person }.map { (person, all) -> person to Faces.whole(all.minBy { abs(it.atMs - now) }.box) }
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
    /** The sides of the closed part that the finger holds. */
    var grip by remember { mutableStateOf<List<Boolean>?>(null) }
    val guide = studio.tikTokGuide && TikTok.fits(info.width, info.height) && studio.cues.isNotEmpty()

    BoxWithConstraints(modifier, Alignment.Center) {
        val fit = minOf(maxWidth / info.width, maxHeight / info.height)
        Box(Modifier.size(fit * info.width, fit * info.height).clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
            AndroidView({ TextureView(it).also(studio.player::setVideoTextureView) }, Modifier.fillMaxSize(), onRelease = studio.player::clearVideoTextureView)
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Video. Tap to play or pause. Drag to move the caption." }
                    .pointerInput(Unit) { detectTapGestures { at ->
                        // While the video is paused, a tap on a face chooses it.
                        val play = hypot(at.x - size.width / 2f, at.y - size.height / 2f) < 30.dp.toPx()
                        val face = if (isPlaying || play) null else facesAt(studio, time.value).firstOrNull { (_, b) -> at.x / size.width in b.left..b.right && at.y / size.height in b.top..b.bottom }
                        if (face != null) studio.toggleFace(face.first) else studio.togglePlay()
                    } }
                    .pointerInput(Unit) {
                        var across = 0f
                        var down = 0f
                        detectDragGestures(
                            orientationLock = null,
                            onDragStart = { touch, _, _ ->
                                // Where the finger touched, not where it is once the drag is noticed.
                                val at = touch.position
                                val x = at.x / size.width
                                val y = at.y / size.height
                                val reachX = 22.dp.toPx() / size.width
                                val reachY = 22.dp.toPx() / size.height
                                // Words right next to the closed part can still be dragged.
                                val words = Words.at(cues, time.value)?.let { painter.measure(it, style, size.width, size.height, it.place ?: style.position) }
                                grip = if (isPlaying) null else closedPart(studio)?.takeIf { part ->
                                    val inside = x in part.left..part.right && y in part.top..part.bottom
                                    inside || words?.contains(at.x, at.y) != true && x in part.left - reachX..part.right + reachX && y in part.top - reachY..part.bottom + reachY
                                }?.grip(x, y, reachX, reachY)
                                if (grip == null) { across = style.across; down = style.position; dragging = true }
                            },
                            onDragEnd = { if (dragging) studio.captionDragged(); dragging = false; grip = null }, onDragCancel = { dragging = false; grip = null },
                        ) { change, move ->
                            change.consume()
                            grip?.let { held -> studio.project?.closed?.let { studio.close(it.pull(held, move.x / size.width, move.y / size.height)) }; return@detectDragGestures }
                            across = (across + move.x / size.width).coerceIn(0f, 1f)
                            down = (down + move.y / size.height).coerceIn(0f, 1f)
                            // Holds on to the middle, so centred captions are easy to get.
                            val snapped = if (abs(across - 0.5f) < 0.03f) 0.5f else across
                            if (snapped == 0.5f && style.across != 0.5f) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            studio.restyle { it.copy(across = snapped, position = down) }
                        }
                    },
            ) {
                if (dragging && style.across == 0.5f) drawLine(Flame, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2.dp.toPx())
                if (!isPlaying && !dragging) closedPart(studio)?.let { b ->
                    val corner = Offset(b.left * size.width, b.top * size.height)
                    val area = Size(b.width * size.width, b.height * size.height)
                    drawRect(Closed.copy(alpha = if (grip == null) 0.22f else 0.34f), corner, area)
                    drawRect(Closed, corner, area, style = Stroke(2.dp.toPx()))
                    // A grip on every side that can be pulled.
                    for ((x, y) in listOf(0.5f to 0f, 0.5f to 1f, 0f to 0.5f, 1f to 0.5f)) {
                        val middle = Offset((corner.x + area.width * x).coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), (corner.y + area.height * y).coerceIn(5.dp.toPx(), size.height - 5.dp.toPx()))
                        drawCircle(Color.White, 6.dp.toPx(), middle)
                        drawCircle(Closed, 6.dp.toPx(), middle, style = Stroke(2.dp.toPx()))
                    }
                }
                if (!isPlaying && !dragging) for ((person, b) in facesAt(studio, time.value)) {
                    val on = person !in studio.project?.ignored.orEmpty()
                    drawRoundRect(
                        if (on) Sun else Color.White.copy(alpha = 0.7f), Offset(b.left * size.width, b.top * size.height), Size(b.width * size.width, b.height * size.height), CornerRadius(12.dp.toPx()),
                        Stroke(if (on) 3.dp.toPx() else 1.5.dp.toPx(), pathEffect = if (on) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                    )
                }
                val now = if (sample) clock.value % (sampleWords.last().endMs + 500) else time.value
                val current = Words.at(cues, now)
                // While paused between captions, show the next one so there is always something to style and move.
                val cue = (current ?: if (sample || !isPlaying || dragging) cues.firstOrNull { it.startMs >= now } ?: cues.lastOrNull() else null)
                    // While it is dragged, a caption follows the finger, also over a face.
                    ?.let { if (dragging && it.place != null) it.copy(place = null) else it }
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
                    val hit = guide && TikTok.covers(where, info.width, info.height)
                    if (hit != covered) covered = hit
                } else if (covered && !guide) covered = false
                // On top of the caption, as in TikTok, so it is easy to see what will be hidden.
                if (guide) tikTokGuide(warn = dragging || covered)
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
            // Yellow while the caption on the screen is covered.
            AnimatedVisibility(guide && !style.clear && !dragging, Modifier.align(BiasAlignment(0f, -0.42f)), enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(if (covered) Sun else Night.copy(alpha = 0.72f))
                    .clickable(role = Role.Button) { studio.keepClear(true) }.padding(14.dp, 8.dp), Alignment.Center) {
                    Text("Fix hidden captions", color = if (covered) OnFlame else Cream, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** A drawing of TikTok's own controls. It is only a guide on this screen and is never part of the exported video. */
internal fun DrawScope.tikTokGuide(warn: Boolean) {
    val u = size.width / TikTok.WIDE
    val ink = Color.White.copy(alpha = 0.94f)
    fun fromBottom(y: Float) = size.height - y * u
    // TikTok also darkens the bottom a little, so its white text can be read.
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)), fromBottom(420f), size.height), Offset(0f, fromBottom(420f)), Size(size.width, 420 * u))
    if (warn) for (z in TikTok.zones(size.width, size.height)) drawRect(Color(0xFFFF4D5E).copy(alpha = 0.24f), Offset(z.left, z.top), Size(z.width(), z.height()))

    fun icon(path: Path, x: Float, y: Float, unit: Float) = withTransform({ translate(x, y); scale(unit, unit, Offset.Zero); translate(-12f, -12f) }) { drawPath(path, ink) }
    fun words(text: String, x: Float, y: Float, high: Float, align: Paint.Align = Paint.Align.LEFT, alpha: Float = 0.94f, bold: Boolean = true) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            this.alpha = (255 * alpha).toInt()
            textSize = high * u
            textAlign = align
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setShadowLayer(4 * u, 0f, 1.5f * u, 0x66000000)
        }
        drawIntoCanvas { it.nativeCanvas.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2, paint) }
    }

    val x = 1035 * u
    val avatar = Offset(x, fromBottom(964f))
    drawCircle(Color(0xFF8A8F98), 60 * u, avatar)
    drawCircle(ink, 22 * u, avatar - Offset(0f, 14 * u))
    drawArc(ink, 180f, 180f, true, avatar + Offset(-36 * u, 14 * u), Size(72 * u, 60 * u))
    drawCircle(ink, 60 * u, avatar, style = Stroke(4 * u))
    val plus = Offset(x, fromBottom(903f))
    drawCircle(Color(0xFFFE2C55), 31 * u, plus)
    drawLine(Color.White, plus - Offset(13 * u, 0f), plus + Offset(13 * u, 0f), 5 * u)
    drawLine(Color.White, plus - Offset(0f, 13 * u), plus + Offset(0f, 13 * u), 5 * u)
    icon(TikTokIcons.heart, x, fromBottom(787f), 4.1f * u)
    icon(TikTokIcons.comment, x, fromBottom(620f), 4.1f * u)
    for (dot in -1..1) drawCircle(Color(0xFF55585E), 6.5f * u, Offset(x + dot * 21 * u, fromBottom(624f)))
    icon(TikTokIcons.bookmark, x, fromBottom(451f), 4.3f * u)
    icon(TikTokIcons.share, x, fromBottom(282f), 4.1f * u)
    for ((y, count) in listOf(721f to "11.7K", 553f to "550", 384f to "815", 216f to "841")) words(count, x, fromBottom(y), 34f, Paint.Align.CENTER)
    val disc = Offset(x, fromBottom(91f))
    drawCircle(Color(0xFF17181B), 57 * u, disc)
    drawCircle(Color(0xFF3A3D43), 44 * u, disc, style = Stroke(5 * u))
    drawCircle(Color(0xFF8A8F98), 27 * u, disc)

    words("Your name", 76 * u, fromBottom(176f), 46f)
    words("Your TikTok caption goes here", 76 * u, fromBottom(111f), 43f, bold = false)
    words("#sinhala #srilanka …more", 76 * u, fromBottom(53f), 43f, bold = false)
    drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, fromBottom(3f)), Offset(size.width, fromBottom(3f)), 6 * u)

    val tabs = 172 * u
    words("Community", 438 * u, tabs, 44f, Paint.Align.CENTER, alpha = 0.7f, bold = false)
    words("Following", 665 * u, tabs, 44f, Paint.Align.CENTER, alpha = 0.7f, bold = false)
    words("For You", 865 * u, tabs, 46f, Paint.Align.CENTER)
    drawLine(ink, Offset(833 * u, 227 * u), Offset(897 * u, 227 * u), 7 * u, StrokeCap.Round)
    drawRoundRect(ink, Offset(90 * u, 146 * u), Size(62 * u, 52 * u), CornerRadius(9 * u), Stroke(6 * u))
    words("LIVE", 121 * u, tabs, 25f, Paint.Align.CENTER)
    drawCircle(ink, 26 * u, Offset(1038 * u, 169 * u), style = Stroke(6 * u))
    drawLine(ink, Offset(1057 * u, 188 * u), Offset(1071 * u, 202 * u), 6 * u, StrokeCap.Round)
}

/** Simple icons for the guide, drawn on a square of 24 by 24. */
private object TikTokIcons {
    private fun path(d: String) = PathParser().parsePathString(d).toPath()
    val heart = path("M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z")
    val comment = path("M12,3C6.5,3 2.2,6.6 2.2,11.1c0,4.3 4,7.8 9.2,8v2.9c4.6,-1.6 10.4,-5.6 10.4,-10.9C21.8,6.6 17.5,3 12,3z")
    val bookmark = path("M17,3H7c-1.1,0 -2,0.9 -2,2v16l7,-4.6 7,4.6V5c0,-1.1 -0.9,-2 -2,-2z")
    val share = path("M14,9V4.2l8,7.8 -8,7.8V15c-5.2,0 -9,1.6 -11.6,5.2C3.4,15 6.6,10 14,9z")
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
