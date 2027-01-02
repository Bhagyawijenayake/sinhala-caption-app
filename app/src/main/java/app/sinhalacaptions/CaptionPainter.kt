package app.sinhalacaptions

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.icu.text.BreakIterator
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Decor
import app.sinhalacaptions.core.Fit
import app.sinhalacaptions.core.Highlight
import app.sinhalacaptions.core.Motion
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Word
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Draws one caption at one moment. The style gallery, the preview and the exported video all use this,
 * so what the person sees while editing is what they get.
 */
class CaptionPainter(private val fonts: Fonts) {
    /** [up] and [down] are how far the letters of this word reach from the baseline. */
    private class Placed(val text: String, val left: Float, val baseline: Float, val width: Float, val scale: Float, val up: Float, val down: Float, val font: String)
    private data class Key(val words: List<String>, val strong: List<Boolean>, val font: String, val size: Float, val outline: Float, val gap: Float, val air: Float, val strongFont: String, val grown: Boolean, val stack: Boolean, val side: Float, val width: Int, val height: Int, val unit: Int)
    private class Layout(val size: Float, val words: List<Placed>, val width: Float, val height: Float, val ascent: Float, val descent: Float, val over: Float)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val star = Path()
    private val mark = Path()
    private val part = Path()
    private val length = PathMeasure()
    private var key: Key? = null
    private var layout: Layout? = null
    /** The neon light, blurred once per caption at a quarter of the size and then only made brighter or darker. */
    private var light: Bitmap? = null
    private var lightKey: Any? = null
    private val lightPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private class Second(val size: Float, val rows: List<String>, val width: Float, val height: Float)
    private var secondKey: Any? = null
    private var second: Second? = null

    /** Draws in a space of [width] by [height] pixels, the size of the video. Returns where the caption is. */
    fun draw(canvas: Canvas, cue: Cue, timeMs: Long, style: Style, width: Int, height: Int): RectF =
        Fit.ALL[cue.fit].of(style).let { s -> drawAt(canvas, cue, timeMs, cue.place?.let { s.copy(position = it) } ?: s, width, height) }

    /** Where a caption would be at a place, without drawing it. Includes the room for an emoji. */
    fun measure(cue: Cue, style: Style, width: Int, height: Int, position: Float): RectF =
        drawAt(null, cue, cue.startMs, Fit.ALL[cue.fit].of(style).copy(position = position), width, height)

    private fun drawAt(canvas: Canvas?, cue: Cue, timeMs: Long, style: Style, width: Int, height: Int): RectF {
        val unit = min(width, height)
        if (!style.clear || !TikTok.fits(width, height)) return draw(canvas, cue, timeMs, style, width, height, unit)
        // The caption is drawn as if the free part were the whole video, so nothing of it can leave that part.
        val free = TikTok.free(width.toFloat(), height.toFloat(), style.across, style.position)
        val inside = style.copy(across = 0.5f, position = ((style.position * height - free.top) / free.height()).coerceIn(0f, 1f))
        canvas?.save()
        canvas?.translate(free.left, free.top)
        val bounds = draw(canvas, cue, timeMs, inside, free.width().toInt(), free.height().toInt(), unit)
        canvas?.restore()
        return bounds.apply { offset(free.left, free.top) }
    }

    /** [unit] is the shorter side of the video, which the size of the text is counted from. */
    private fun draw(onto: Canvas?, cue: Cue, timeMs: Long, style: Style, width: Int, height: Int, unit: Int): RectF {
        val l = layoutFor(cue, style, width, height, unit)
        val pad = l.size * if (style.boxColor != 0) 0.42f else 0.16f
        val halfW = l.width / 2 + pad
        val halfH = l.height / 2 + pad * 0.7f
        // Keep the whole caption inside the picture wherever it was dragged to.
        val reach = max(halfW, l.width / 2 + side(style) * l.size + l.over) + l.size * 0.06f
        val cx = (style.across * width).coerceIn(min(reach, width / 2f), max(width - reach, width / 2f))
        // The flower and the rays reach above the words.
        val tail = if (style.boxColor != 0 && style.decor == Decor.BUBBLE) l.size * TAIL else 0f
        val low = halfH + l.size * (if (style.decor == Decor.CIRCLE) 0.24f else 0.06f) + tail
        val top = low + l.size * when (style.decor) { Decor.FLOWER -> 0.6f; Decor.RAYS, Decor.CIRCLE -> 0.3f; else -> 0f }
        val cy = (style.position * height).coerceIn(min(top, height / 2f), max(height - low, height / 2f))
        val bounds = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH + tail)

        // The English line keeps its place while the captions above it change, so it is easy to read.
        // It does not depend on whether this caption has a bigger word in it.
        val english = if (style.english && cue.english.isNotEmpty()) englishFor(cue.english, style, width, height, unit) else null
        var above = if (style.boxColor != 0) halfH else l.height / 2
        var below = above + tail
        if (english != null) {
            val usual = l.size * (fonts.heights(style.font).let { (up, down) -> min(down, 0.42f) - max(up, -1.15f) }) * 1.04f * strongSize(style) * (1 + air(style))
            val away = max(halfH, usual / 2 + pad * 0.7f) + l.size * 0.12f + tail
            val under = cy + away + english.height <= height
            val top = if (under) cy + away else max(0f, cy - away - english.height)
            if (onto != null) english(onto, english, style, cx.coerceIn(min(english.width / 2, width / 2f), max(width - english.width / 2, width / 2f)), top)
            if (under) { below = away + english.height; bounds.bottom = top + english.height } else { above = away + english.height; bounds.top = top }
            bounds.left = min(bounds.left, cx - english.width / 2)
            bounds.right = max(bounds.right, cx + english.width / 2)
        }

        if (onto == null) {
            if (style.emojis && cue.words.any { it.emoji.isNotEmpty() }) {
                val tall = l.size * EMOJI_SIZE * 1.15f
                if (cy - above - tall > 0) bounds.top = min(bounds.top, cy - above - tall) else bounds.bottom = max(bounds.bottom, cy + below + tall)
            }
            return bounds
        }
        val canvas: Canvas = onto
        val enter = ((timeMs - cue.startMs) / ENTER_MS.toFloat()).coerceIn(0f, 1f)
        val eased = 1 - (1 - enter).pow(3)
        var alpha = 1f
        val whole = RectF(cx - reach, cy - top, cx + reach, cy + halfH)
        // Captions that jump or fall in stay inside the picture too.
        fun down(by: Float) = by.coerceIn(min(0f, top - cy), max(0f, height - halfH - cy))
        canvas.save()
        when (style.motion) {
            Motion.FADE -> alpha = eased
            Motion.POP -> { alpha = min(1f, enter * 3); canvas.grow(0.72f + 0.28f * overshoot(enter), cx, cy, whole, 0f, 0f, width, height) }
            Motion.RISE -> { alpha = eased; canvas.translate(0f, down((1 - eased) * l.size * 0.9f)) }
            Motion.BOUNCE -> { alpha = min(1f, enter * 4); canvas.translate(0f, down(-(1 - spring(enter)) * l.size * 0.8f)) }
            Motion.FLICKER -> alpha = 0.7f + 0.3f * lightUp(timeMs - cue.startMs)
            Motion.SLAM -> { alpha = min(1f, enter * 2.5f); canvas.grow(1.6f - 0.6f * overshoot(min(1f, enter * 1.3f)), cx, cy, whole, 0f, 0f, width, height) }
            Motion.NONE, Motion.TYPE, Motion.WORDS, Motion.BLUR, Motion.SLIDE, Motion.SWEEP, Motion.HEAT, Motion.DROP, Motion.ZOOM, Motion.REVEAL, Motion.LETTERS, Motion.JELLY, Motion.SIGNAL -> Unit
        }
        if (style.leave) {
            val left = ((cue.endMs - timeMs) / LEAVE_MS.toFloat()).coerceIn(0f, 1f)
            alpha *= left
            (0.92f + 0.08f * left).let { canvas.scale(it, it, cx, cy) }
        }
        canvas.translate(cx, cy)

        if (style.boxColor != 0) {
            shape.color = style.boxColor
            shape.alpha = (Color.alpha(style.boxColor) * alpha).toInt()
            val round = if (style.boxRound >= 1) halfH else l.size * style.boxRound
            fun box(paint: Paint) {
                if (tail == 0f) return canvas.drawRoundRect(-halfW, -halfH, halfW, halfH, round, round, paint)
                star.reset()
                star.addRoundRect(-halfW, -halfH, halfW, halfH, round, round, Path.Direction.CW)
                // The tail of a speech bubble points down to the left, away from TikTok's buttons.
                val from = -halfW + max(round, l.size * 0.3f)
                mark.reset()
                mark.moveTo(from, halfH - 1)
                mark.quadTo(from, halfH + tail * 0.7f, from - l.size * 0.22f, halfH + tail)
                mark.quadTo(from + l.size * 0.3f, halfH + tail * 0.8f, from + l.size * 0.5f, halfH - 1)
                mark.close()
                star.op(mark, Path.Op.UNION)
                canvas.drawPath(star, paint)
            }
            box(shape)
            if (style.boxEdge != 0) {
                line.color = style.boxEdge
                line.alpha = (Color.alpha(style.boxEdge) * alpha).toInt()
                line.strokeWidth = l.size * 0.05f
                box(line)
            }
        }

        val active = cue.activeWord(timeMs)
        for (paint in listOf(fill, edge, glow)) { paint.typeface = fonts.typeface(style.font); paint.textSize = l.size }
        val key = style.keyWords(cue.words)
        // Only one word gets a circle or a pen stroke.
        val marked = if (style.decor == Decor.CIRCLE || style.decor == Decor.PEN) key.indices.filter { key[it] }.maxByOrNull { cue.words[it].text.length } ?: -1 else -1
        edge.strokeWidth = l.size * style.outline
        fill.shader = if (style.textColor2 == 0) null
            else LinearGradient(0f, l.ascent * 0.75f, 0f, l.descent * 0.5f, style.textColor, style.textColor2, Shader.TileMode.CLAMP)
        val shown = if (style.motion.byWord) active + 1 else l.words.size
        if (style.glow > 0) {
            val margin = l.size * GLOW_MARGIN
            lightPaint.alpha = (255 * min(1f, style.glow) * alpha * glowLevel(cue, timeMs, style) * if (style.motion == Motion.BLUR) eased else 1f).toInt()
            canvas.drawBitmap(lightFor(l, style, shown), null,
                RectF(-l.width / 2 - margin, -l.height / 2 - margin, l.width / 2 + margin, l.height / 2 + margin), lightPaint)
        }
        if (style.emojis) emoji(canvas, cue, active, timeMs, l, cy, above, below, alpha)
        if (style.highlight == Highlight.GLIDE) glide(canvas, cue, active, timeMs, l, style, alpha)
        l.words.forEachIndexed { i, word ->
            if (i >= shown) return@forEachIndexed
            val strong = style.strong && key[i]
            val plain = if (strong) style.strongInk else style.textColor
            for (paint in listOf(fill, edge, glow)) { paint.textSize = l.size * word.scale; paint.typeface = fonts.typeface(word.font) }
            val on = i == active && style.highlight != Highlight.NONE
            // The highlight eases in over a moment instead of jumping from word to word.
            val step = if (on) ((timeMs - cue.words[i].startMs) / WORD_MS.toFloat()).coerceIn(0f, 1f) else 0f
            val rise = 1 - (1 - step).pow(3)
            canvas.save()
            val middle = word.left + word.width / 2
            val half = word.width / 2 + side(style) * l.size + l.over
            val place = RectF(middle - half, word.baseline + word.up, middle + half, word.baseline + word.down)
            // A word that flies in is blurred, which makes it a little higher.
            if (style.motion == Motion.ZOOM) place.inset(0f, -l.size * 0.2f)
            // Some captions come in word by word instead of all at once.
            var alpha = alpha
            var blur = 0f
            var letters = word.text
            // 0 while the word is still in the highlight colour, 1 once it has cooled down.
            var cool = 1f
            val since = (timeMs - cue.words[i].startMs).toFloat()
            when (style.motion) {
                Motion.WORDS -> {
                    val t = ((timeMs - cue.words[i].startMs) / WORD_POP_MS.toFloat()).coerceIn(0f, 1f)
                    val scale = 0.55f + 0.45f * overshoot(t)
                    alpha *= min(1f, t * 3)
                    canvas.grow(scale, middle, word.baseline + l.ascent / 3, place, cx, cy, width, height)
                }
                Motion.BLUR, Motion.SLIDE -> {
                    val t = ((timeMs - cue.startMs - i * STAGGER_MS) / ENTER_MS.toFloat()).coerceIn(0f, 1f)
                    val soft = 1 - (1 - t).pow(3)
                    alpha *= soft
                    if (style.motion == Motion.BLUR) blur = (1 - soft) * l.size * 0.3f else canvas.translate(-min((1 - soft) * l.size * 1.2f, max(0f, cx + middle - half)), 0f)
                }
                Motion.SWEEP -> {
                    // The word is uncovered by a moving light, which leaves a tail behind.
                    val length = min(SWEEP_MS, max(120f, (cue.words[i].endMs - cue.words[i].startMs) * 0.8f))
                    val t = (since / length).coerceIn(0f, 1f)
                    val x = word.left - l.size * 0.1f + (word.width + l.size * 0.2f) * (1 - (1 - t) * (1 - t))
                    val rest = 1 - ((since - length) / 220f).coerceIn(0f, 1f)
                    if (rest > 0) sweep(canvas, word, l, x, style.highlightColor, alpha * rest, lineToo = t < 1)
                    if (t < 1) canvas.clipRect(word.left - l.size, -height.toFloat(), x, height.toFloat())
                }
                Motion.HEAT -> {
                    val t = (since / HEAT_MS).coerceIn(0f, 1f)
                    alpha *= min(1f, t * 5)
                    cool = ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    if (cool < 1) {
                        glow.color = style.highlightColor
                        glow.alpha = (220 * alpha * (1 - cool)).toInt()
                        glow.maskFilter = BlurMaskFilter(l.size * 0.28f, BlurMaskFilter.Blur.NORMAL)
                        canvas.drawText(word.text, word.left, word.baseline, glow)
                    }
                }
                Motion.DROP -> {
                    val t = (since / DROP_MS).coerceIn(0f, 1f)
                    alpha *= min(1f, t * 3)
                    canvas.translate(0f, down(-(1 - spring(t)) * l.size * 0.95f))
                    cool = ((t - 0.4f) / 0.6f).coerceIn(0f, 1f)
                }
                Motion.ZOOM -> {
                    val t = (since / ZOOM_MS).coerceIn(0f, 1f)
                    val near = (1 - t).pow(3)
                    alpha *= min(1f, t * 2.5f)
                    blur = near * l.size * 0.35f
                    canvas.grow(1 + 1.1f * near, middle, word.baseline + l.ascent / 3, place, cx, cy, width, height)
                    cool = ((since - ZOOM_MS * 0.5f) / 300f).coerceIn(0f, 1f)
                }
                Motion.REVEAL -> {
                    val t = ((timeMs - cue.startMs - i * REVEAL_STEP_MS) / REVEAL_MS).coerceIn(0f, 1f)
                    val left = (1 - t).pow(4)
                    if (t < 1) {
                        val soft = l.size * 0.12f
                        canvas.clipRect(word.left - l.size, word.baseline + word.up - soft, word.left + word.width + l.size, word.baseline + word.down + soft)
                        canvas.translate(0f, left * (word.down - word.up + 2 * soft))
                    }
                }
                Motion.JELLY -> {
                    val t = (since / JELLY_MS).coerceIn(0f, 1f)
                    alpha *= min(1f, t * 8)
                    canvas.grow(0.5f + 0.5f * min(1f, t * 5), middle, word.baseline, place, cx, cy, width, height)
                    val wobble = if (t >= 1) 0f else 0.3f * exp(-4.5f * t) * cos(t * 5 * PI.toFloat()) * (1 - t)
                    // It stays inside the picture, also when it is wide for a moment.
                    val wide = max(1f, min(cx + middle, width - cx - middle) * 0.985f / half)
                    val high = max(1f, (cy + word.baseline) / -word.up)
                    canvas.scale(min(1 + wobble, wide), min(1 - wobble, high), middle, word.baseline)
                }
                Motion.TYPE -> if (i == active) letters = typed(word.text, cue.words[i], timeMs)
                else -> Unit
            }
            if (style.highlight == Highlight.DIM && i >= active) alpha *= 0.36f + 0.64f * rise
            for (paint in listOf(fill, edge)) paint.maskFilter = if (blur > 0.5f) BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) else null
            val ink = if (style.decor == Decor.PAPER) {
                val paper = if (strong) style.strongInk else if (Color.luminance(style.textColor) > 0.5f) 0xFF1B1B1F.toInt() else 0xFFFBF3E4.toInt()
                canvas.rotate(TILTS[(cue.first + i) % TILTS.size], middle, word.baseline + (word.up + word.down) / 2)
                paper(canvas, word, l, paper, cue.first + i, alpha)
                if (strong) readableOn(paper) else plain
            } else plain
            // 0 before the key word is spoken, 1 once the pen has finished.
            val drawn = if (i == marked) ((timeMs - cue.words[i].startMs) / PEN_MS).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) } else 0f
            if (on && style.highlight == Highlight.UNDERLINE) {
                shape.color = style.highlightColor
                shape.alpha = (255 * alpha).toInt()
                val y = word.baseline + word.down + l.size * 0.02f
                canvas.drawRoundRect(word.left, y, word.left + word.width * rise, y + l.size * 0.11f, l.size, l.size, shape)
            }
            if (on && style.highlight == Highlight.GROW) {
                val grow = 1 + 0.16f * overshoot(step)
                canvas.grow(grow, middle, word.baseline + l.ascent / 3, place, cx, cy, width, height)
            }
            if (on && style.highlight == Highlight.MARKER) {
                shape.color = style.highlightColor
                shape.alpha = (255 * alpha * rise).toInt()
                if (style.highlightColor2 != 0) shape.shader = LinearGradient(word.left, 0f, word.left + word.width, 0f, style.highlightColor, style.highlightColor2, Shader.TileMode.CLAMP)
                val x = l.size * 0.16f
                val y = l.size * 0.02f
                val grow = 0.85f + 0.15f * rise
                val mid = word.left + word.width / 2
                canvas.drawRoundRect(
                    mid - (word.width / 2 + x) * grow, word.baseline + word.up - y, mid + (word.width / 2 + x) * grow,
                    word.baseline + word.down + y, l.size * 0.22f, l.size * 0.22f, shape,
                )
                shape.shader = null
            }
            if (on && style.highlight == Highlight.FLASH) {
                shape.color = style.highlightColor
                shape.alpha = (255 * alpha * flash(since)).toInt()
                canvas.drawRect(word.left - l.size * 0.16f, word.baseline + word.up, word.left + word.width + l.size * 0.16f, word.baseline + word.down, shape)
            }
            if (on && style.highlight == Highlight.FRAME) frame(canvas, word, l, style.highlightColor, alpha, rise)
            if (on && style.highlight == Highlight.GLOW) {
                glow.color = style.highlightColor
                glow.alpha = (230 * alpha * rise).toInt()
                glow.maskFilter = BlurMaskFilter(l.size * 0.22f, BlurMaskFilter.Blur.NORMAL)
                repeat(2) { canvas.drawText(word.text, word.left, word.baseline, glow) }
            }
            if (style.motion == Motion.LETTERS && timeMs - cue.startMs < LETTERS_MS + LETTER_MS) {
                letters(canvas, cue, i, word, l, style, ink, timeMs, alpha)
                canvas.restore()
                return@forEachIndexed
            }
            if (style.shadow) {
                glow.color = Color.BLACK
                glow.alpha = (170 * alpha).toInt()
                glow.maskFilter = BlurMaskFilter(l.size * 0.09f, BlurMaskFilter.Blur.NORMAL)
                canvas.drawText(letters, word.left, word.baseline + l.size * 0.04f, glow)
            }
            if (style.depth > 0) {
                edge.color = style.outlineColor
                edge.alpha = (255 * alpha).toInt()
                val steps = 6
                for (k in 1..steps) (l.size * 0.13f * style.depth * k / steps).let { canvas.drawText(letters, word.left + it * 0.6f, word.baseline + it, edge) }
            }
            if (style.outline > 0) {
                edge.color = style.outlineColor
                edge.alpha = (255 * alpha).toInt()
                canvas.drawText(letters, word.left, word.baseline, edge)
            }
            if (style.motion == Motion.SIGNAL) {
                // The colours jump towards each other in a few steps and then rest right next to the letters.
                val step = ((timeMs - cue.startMs) / SIGNAL_STEP_MS).toInt().coerceIn(0, SIGNAL.lastIndex)
                val (x, y) = SIGNAL[step]
                for ((color, way) in listOf(style.highlightColor to -1, (if (style.highlightColor2 != 0) style.highlightColor2 else style.highlightColor) to 1)) {
                    fill.shader = null
                    fill.color = color
                    fill.alpha = (235 * alpha).toInt()
                    canvas.drawText(letters, word.left + way * x * l.size, word.baseline + way * y * l.size, fill)
                }
            }
            val lit = when (style.highlight) {
                Highlight.COLOR, Highlight.GROW, Highlight.FRAME -> mix(plain, style.highlightColor, rise)
                Highlight.MARKER, Highlight.GLIDE -> mix(plain, readableOn(style.highlightColor), rise)
                Highlight.GLOW -> mix(plain, mix(style.highlightColor, Color.WHITE, 0.55f), rise)
                else -> ink
            }
            text(canvas, word, letters, (if (on) lit else ink).let { if (cool < 1) mix(style.highlightColor, it, cool) else it }, alpha, oneColour = strong && style.strongInk != style.textColor)
            if (drawn > 0 && style.decor == Decor.PEN) {
                // The letters change colour where the pen has been, and only there.
                canvas.save()
                canvas.clipRect(word.left - l.size, word.baseline + word.up - l.size, word.left - l.size * 0.2f + (word.width + l.size * 0.5f) * drawn, word.baseline + word.down + l.size)
                pen(canvas, word, l, style.highlightColor, drawn, alpha)
                text(canvas, word, letters, readableOn(style.highlightColor), alpha, oneColour = true)
                canvas.restore()
            }
            if (drawn > 0 && style.decor == Decor.CIRCLE) circle(canvas, word, l, style.highlightColor, drawn, alpha)
            if (style.decor == Decor.SHINE) shine(canvas, word, l, (timeMs - cue.startMs - SHINE_WAIT_MS) / SHINE_MS, alpha)
            if (style.motion == Motion.TYPE && i == active && letters != word.text) {
                shape.color = style.textColor
                val x = word.left + fill.measureText(letters) + l.size * 0.05f
                canvas.drawRect(x, word.baseline + l.ascent * 0.72f, x + l.size * 0.06f, word.baseline + l.size * 0.1f, shape)
            }
            if (style.highlight == Highlight.FILL && i <= active) {
                val spoken = cue.words[i]
                val part = ((timeMs - spoken.startMs).toFloat() / max(1L, spoken.endMs - spoken.startMs)).coerceIn(0f, 1f)
                canvas.clipRect(word.left - l.size, -height.toFloat(), word.left + word.width * part, height.toFloat())
                text(canvas, word, letters, style.highlightColor, alpha)
            }
            canvas.restore()
        }
        when (style.decor) {
            Decor.NONE, Decor.CIRCLE, Decor.PEN, Decor.SHINE, Decor.PAPER, Decor.BUBBLE -> Unit
            Decor.FLOWER -> araliya(canvas, -halfW, -halfH, l.size * 0.5f * overshoot(((timeMs - cue.startMs - 90) / 300f).coerceIn(0f, 1f)), alpha)
            Decor.STARS -> stars(canvas, l, style.highlightColor, timeMs, alpha * enter, cx, cy, width, height)
            Decor.RAYS -> l.words.getOrNull(active)?.let { rays(canvas, it, l, style.highlightColor, (timeMs - cue.words[active].startMs) / RAYS_MS, alpha) }
        }
        canvas.restore()
        return bounds
    }

    /** How far a look draws past the sides of its words, as a share of the text size. */
    private fun side(style: Style): Float = maxOf(
        style.outline / 2 + 0.09f * style.depth,
        if (style.boxColor != 0) 0.42f + if (style.decor == Decor.FLOWER) 0.6f else 0.03f else 0f,
        when (style.highlight) { Highlight.MARKER, Highlight.FLASH, Highlight.GLIDE -> 0.17f; Highlight.FRAME -> 0.26f; else -> 0f },
        when (style.motion) { Motion.SWEEP -> 0.15f; Motion.BLUR -> 0.3f; Motion.ZOOM -> 0.4f; Motion.SIGNAL -> 0.16f; else -> 0f },
        when (style.decor) { Decor.RAYS -> 0.6f; Decor.CIRCLE -> 0.42f; Decor.PAPER -> 0.3f; Decor.PEN -> 0.22f; else -> 0f },
    )

    /**
     * Scales around ([x], [y]) without leaving the picture. [place] is what is scaled, seen from the middle of the
     * caption at ([cx], [cy]). Close to a side it moves inwards while it is big, and something wide or high grows less.
     */
    private fun Canvas.grow(wanted: Float, x: Float, y: Float, place: RectF, cx: Float, cy: Float, width: Int, height: Int) {
        if (wanted <= 1) return scale(wanted, wanted, x, y)
        val edge = width * 0.015f
        val scale = min(wanted, max(1f, min((width - 2 * edge) / place.width(), height / place.height())))
        fun inside(from: Float, to: Float, low: Float, high: Float) = if (to - from >= high - low) (low + high - from - to) / 2 else max(0f, low - from) - max(0f, to - high)
        translate(
            inside(cx + x + (place.left - x) * scale, cx + x + (place.right - x) * scale, edge, width - edge),
            inside(cy + y + (place.top - y) * scale, cy + y + (place.bottom - y) * scale, 0f, height.toFloat()),
        )
        scale(scale, scale, x, y)
    }

    /** The moving patch of GLIDE, on its way from the word before to the spoken word. */
    private fun glide(canvas: Canvas, cue: Cue, active: Int, timeMs: Long, l: Layout, style: Style, alpha: Float) {
        fun around(w: Placed) = RectF(w.left - l.size * 0.16f, w.baseline + w.up - l.size * 0.02f, w.left + w.width + l.size * 0.16f, w.baseline + w.down + l.size * 0.02f)
        val t = ((timeMs - cue.words[active].startMs) / GLIDE_MS).coerceIn(0f, 1f)
        val near = 1 - (1 - t).pow(3)
        val to = around(l.words[active])
        val from = if (active > 0) around(l.words[active - 1]) else RectF(to).apply { inset(to.width() * 0.3f, to.height() * 0.3f) }
        fun between(a: Float, b: Float) = a + (b - a) * near
        shape.color = style.highlightColor
        shape.alpha = (255 * alpha * if (active == 0) min(1f, t * 3) else 1f).toInt()
        if (style.highlightColor2 != 0) shape.shader = LinearGradient(to.left, 0f, to.right, 0f, style.highlightColor, style.highlightColor2, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(between(from.left, to.left), between(from.top, to.top), between(from.right, to.right), between(from.bottom, to.bottom), l.size * 0.26f, l.size * 0.26f, shape)
        shape.shader = null
    }

    /** A pen line around a word, drawn by hand: it starts at the top left, goes round once and passes its own start. */
    private fun circle(canvas: Canvas, word: Placed, l: Layout, color: Int, t: Float, alpha: Float) {
        val x = word.left + word.width / 2
        val y = word.baseline + (word.up + word.down) / 2
        val w = word.width / 2 + l.size * 0.3f
        val h = (word.down - word.up) / 2 + l.size * 0.05f
        mark.reset()
        for (k in 0..44) {
            val a = (-125f + k * 9f) / 180f * PI.toFloat()
            // The line drifts outwards a little, so its end does not meet its start.
            val r = 0.93f + 0.07f * k / 44 + 0.02f * sin(k * 0.55f)
            val px = x + cos(a) * w * r
            val py = y + sin(a) * h * r
            if (k == 0) mark.moveTo(px, py) else mark.lineTo(px, py)
        }
        length.setPath(mark, false)
        part.reset()
        length.getSegment(0f, length.length * t, part, true)
        line.strokeJoin = Paint.Join.ROUND
        line.color = Color.BLACK
        line.alpha = (70 * alpha).toInt()
        line.strokeWidth = l.size * 0.14f
        canvas.drawPath(part, line)
        line.color = color
        line.alpha = (255 * alpha).toInt()
        line.strokeWidth = l.size * 0.09f
        canvas.drawPath(part, line)
    }

    /** The stroke of a wide pen behind a word, from left to right, with uneven ends. */
    private fun pen(canvas: Canvas, word: Placed, l: Layout, color: Int, t: Float, alpha: Float) {
        val left = word.left - l.size * 0.2f
        val right = left + (word.width + l.size * 0.4f) * t
        val top = word.baseline + word.up * 0.94f
        val bottom = word.baseline + word.down * 0.92f
        val high = bottom - top
        mark.reset()
        mark.moveTo(left + l.size * 0.05f, top + high * 0.1f)
        mark.quadTo((left + right) / 2, top - high * 0.03f, right, top + high * 0.03f)
        for ((k, out) in listOf(0.04f, -0.05f, 0.02f, -0.07f, 0f).withIndex()) mark.lineTo(right + out * l.size - l.size * 0.02f, top + high * (0.2f + k * 0.17f))
        mark.quadTo((left + right) / 2, bottom + high * 0.03f, left + l.size * 0.02f, bottom - high * 0.02f)
        for ((k, out) in listOf(0.05f, -0.01f, 0.06f, 0f).withIndex()) mark.lineTo(left + out * l.size, bottom - high * (0.2f + k * 0.2f))
        mark.close()
        shape.color = color
        shape.alpha = (255 * alpha).toInt()
        canvas.drawPath(mark, shape)
    }

    /** A piece of paper cut out by hand. [seed] makes every piece a little different, but always the same for one word. */
    private fun paper(canvas: Canvas, word: Placed, l: Layout, color: Int, seed: Int, alpha: Float) {
        fun off(k: Int) = (((seed * 31 + k * 17) % 11) / 10f - 0.5f) * l.size * 0.1f
        val left = word.left - l.size * 0.18f
        val right = word.left + word.width + l.size * 0.18f
        val top = word.baseline + word.up
        val bottom = word.baseline + word.down
        mark.reset()
        mark.moveTo(left + off(1), top + off(2))
        mark.lineTo(left + (right - left) * 0.45f, top + off(3) * 0.6f)
        mark.lineTo(right + off(4), top + off(5))
        mark.lineTo(right + off(6) * 0.5f, (top + bottom) / 2)
        mark.lineTo(right + off(7), bottom + off(8))
        mark.lineTo(left + (right - left) * 0.6f, bottom + off(9) * 0.6f)
        mark.lineTo(left + off(10), bottom + off(11))
        mark.close()
        shape.color = Color.BLACK
        shape.alpha = (90 * alpha).toInt()
        shape.maskFilter = BlurMaskFilter(l.size * 0.06f, BlurMaskFilter.Blur.NORMAL)
        canvas.save()
        canvas.translate(l.size * 0.03f, l.size * 0.05f)
        canvas.drawPath(mark, shape)
        canvas.restore()
        shape.maskFilter = null
        shape.color = color
        shape.alpha = (255 * alpha).toInt()
        canvas.drawPath(mark, shape)
    }

    /** A band of light that runs over the letters once, across the whole caption. */
    private fun shine(canvas: Canvas, word: Placed, l: Layout, t: Float, alpha: Float) {
        if (t <= 0 || t >= 1) return
        val band = l.size * 0.9f
        val x = -l.width / 2 - band + (l.width + 2 * band) * t - word.left
        val both = fill.shader
        fill.shader = LinearGradient(x - band / 2, 0f, x + band / 2, band * 0.35f, intArrayOf(0x00FFFFFF, -1, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        fill.alpha = (255 * alpha).toInt()
        canvas.save()
        canvas.translate(word.left, word.baseline)
        canvas.drawText(word.text, 0f, 0f, fill)
        canvas.restore()
        fill.shader = both
    }

    /** The letters of one word while they come in one after the other, counted over the whole caption. */
    private fun letters(canvas: Canvas, cue: Cue, i: Int, word: Placed, l: Layout, style: Style, ink: Int, timeMs: Long, alpha: Float) {
        val ends = cue.words.map { pieces(it.text) }
        val before = ends.take(i).sumOf { it.size }
        val step = min(30f, LETTERS_MS / ends.sumOf { it.size }.toFloat())
        val both = fill.shader
        // Outlines first, so that no letter covers the one before it.
        for (round in 0..1) ends[i].forEachIndexed { k, end ->
            val start = if (k == 0) 0 else ends[i][k - 1]
            val t = ((timeMs - cue.startMs - (before + k) * step) / LETTER_MS).coerceIn(0f, 1f)
            if (t <= 0) return@forEachIndexed
            val near = 1 - (1 - t).pow(3)
            val piece = word.text.substring(start, end)
            val x = word.left + fill.measureText(word.text, 0, start)
            val y = word.baseline + (1 - near) * min(l.size * 0.4f, l.size * 0.06f - word.up * 0.2f)
            val a = alpha * near
            if (round == 0) {
                if (style.shadow) {
                    glow.color = Color.BLACK
                    glow.alpha = (170 * a).toInt()
                    glow.maskFilter = BlurMaskFilter(l.size * 0.09f, BlurMaskFilter.Blur.NORMAL)
                    canvas.drawText(piece, x, y + l.size * 0.04f, glow)
                }
                if (style.outline > 0) { edge.color = style.outlineColor; edge.alpha = (255 * a).toInt(); canvas.drawText(piece, x, y, edge) }
            } else {
                fill.shader = null
                fill.color = mix(if (style.highlight == Highlight.NONE && style.strongFont.isEmpty()) style.highlightColor else ink, ink, near)
                fill.alpha = (255 * a).toInt()
                canvas.drawText(piece, x, y, fill)
            }
        }
        fill.shader = both
    }

    /** The light of SWEEP: a bright line with a coloured tail to its left. */
    private fun sweep(canvas: Canvas, word: Placed, l: Layout, x: Float, color: Int, alpha: Float, lineToo: Boolean) {
        val top = word.baseline + word.up * 0.92f
        val bottom = word.baseline + word.down * 0.8f
        val from = max(word.left - l.size * 0.1f, x - l.size * 2.2f)
        if (x - from > 1) {
            shape.shader = LinearGradient(from, 0f, x, 0f, color and 0xFFFFFF, color, Shader.TileMode.CLAMP)
            shape.alpha = (110 * alpha).toInt()
            shape.maskFilter = BlurMaskFilter(l.size * 0.25f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawRect(from, top, x, bottom, shape)
            shape.maskFilter = null
            shape.alpha = (235 * alpha).toInt()
            canvas.drawRect(from, top, x, bottom, shape)
            shape.shader = null
        }
        if (lineToo) {
            shape.color = mix(color, Color.WHITE, 0.75f)
            shape.alpha = (255 * alpha).toInt()
            canvas.drawRect(x - l.size * 0.05f, top, x, bottom, shape)
        }
    }

    /** A box with a point on each corner. It opens from the middle of the word. */
    private fun frame(canvas: Canvas, word: Placed, l: Layout, color: Int, alpha: Float, open: Float) {
        val middle = word.left + word.width / 2
        val half = (word.width / 2 + l.size * 0.16f) * (0.3f + 0.7f * open)
        val top = word.baseline + word.up
        val bottom = word.baseline + word.down
        line.color = color
        line.alpha = (255 * alpha * open).toInt()
        line.strokeWidth = l.size * 0.035f
        canvas.drawRect(middle - half, top, middle + half, bottom, line)
        val r = l.size * 0.075f
        shape.color = Color.WHITE
        shape.alpha = line.alpha
        for (x in listOf(middle - half, middle + half)) for (y in listOf(top, bottom)) { canvas.drawCircle(x, y, r, shape); canvas.drawCircle(x, y, r, line) }
    }

    /** The araliya, the temple flower: five white petals that turn yellow in the middle. */
    private fun araliya(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float) {
        if (size <= 1) return
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(-14f)
        repeat(5) {
            star.reset()
            star.moveTo(0f, 0f)
            // Each petal leans a little to one side, which is what makes this flower easy to recognise.
            star.cubicTo(-size * 0.62f, -size * 0.35f, -size * 0.45f, -size * 1.05f, size * 0.08f, -size)
            star.cubicTo(size * 0.42f, -size * 0.9f, size * 0.36f, -size * 0.35f, 0f, 0f)
            shape.shader = RadialGradient(0f, 0f, size, intArrayOf(0xFFFFB300.toInt(), 0xFFFFE07A.toInt(), Color.WHITE), floatArrayOf(0.1f, 0.42f, 0.72f), Shader.TileMode.CLAMP)
            shape.alpha = (255 * alpha).toInt()
            canvas.drawPath(star, shape)
            shape.shader = null
            line.color = 0xFFD9B36A.toInt()
            line.alpha = (150 * alpha).toInt()
            line.strokeWidth = size * 0.035f
            canvas.drawPath(star, line)
            canvas.rotate(72f)
        }
        canvas.restore()
    }

    /** Four-pointed stars around the caption that grow and shrink in turn. */
    private fun stars(canvas: Canvas, l: Layout, color: Int, timeMs: Long, alpha: Float, cx: Float, cy: Float, width: Int, height: Int) {
        for ((i, spot) in STARS.withIndex()) {
            val (sx, sy, big) = spot
            val wave = 0.55f + 0.45f * cos((timeMs / 900f + i * 0.37f) * 2 * PI.toFloat())
            val r = l.size * 0.24f * big * (0.45f + 0.55f * wave)
            val x = (sx * (l.width / 2 + l.size * 0.42f)).coerceIn(r - cx, width - r - cx)
            val y = (sy * (l.height / 2 + l.size * 0.05f)).coerceIn(r - cy, height - r - cy)
            star.reset()
            star.moveTo(x, y - r)
            star.quadTo(x, y, x + r, y); star.quadTo(x, y, x, y + r); star.quadTo(x, y, x - r, y); star.quadTo(x, y, x, y - r)
            shape.color = if (i % 2 == 0) color else Color.WHITE
            shape.alpha = (255 * alpha * (0.35f + 0.65f * wave)).toInt()
            canvas.drawPath(star, shape)
        }
    }

    /** Short lines that burst from the right end of the spoken word and then stay as a small mark. */
    private fun rays(canvas: Canvas, word: Placed, l: Layout, color: Int, t: Float, alpha: Float) {
        if (t < 0) return
        val out = overshoot(min(1f, t))
        val x = word.left + word.width
        val y = word.baseline + word.up * 0.72f
        line.color = color
        line.alpha = (255 * alpha * min(1f, t * 4)).toInt()
        line.strokeWidth = l.size * 0.085f
        for (angle in listOf(-80f, -42f, -4f)) {
            val a = angle / 180f * PI.toFloat()
            val from = l.size * 0.2f * out
            val to = l.size * (if (angle == -42f) 0.52f else 0.44f) * out
            canvas.drawLine(x + cos(a) * from, y + sin(a) * from, x + cos(a) * to, y + sin(a) * to, line)
        }
    }

    private fun lightFor(l: Layout, style: Style, count: Int): Bitmap {
        val wanted = listOf(l, style.textColor, count)
        light?.let { if (lightKey == wanted) return it }
        val margin = l.size * GLOW_MARGIN
        val made = Bitmap.createBitmap(max(1, ((l.width + 2 * margin) / 4).toInt()), max(1, ((l.height + 2 * margin) / 4).toInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(made)
        c.scale(made.width / (l.width + 2 * margin), made.height / (l.height + 2 * margin))
        c.translate(l.width / 2 + margin, l.height / 2 + margin)
        // A dark haze first, so the light also shows on bright videos. Then a wide glow and a tight, strong one.
        for ((color, strength, blur) in listOf(Triple(Color.BLACK, 150, 0.5f), Triple(style.textColor, 200, 0.55f), Triple(style.textColor, 230, 0.26f), Triple(style.textColor, 170, 0.1f))) {
            glow.color = color
            glow.alpha = strength
            glow.maskFilter = BlurMaskFilter(l.size * blur, BlurMaskFilter.Blur.NORMAL)
            l.words.take(count).forEach { glow.textSize = l.size * it.scale; glow.typeface = fonts.typeface(it.font); c.drawText(it.text, it.left, it.baseline, glow) }
        }
        light = made
        lightKey = wanted
        return made
    }

    /** The emoji of the word that was spoken last, above the caption, or below it when there is no room above. */
    private fun emoji(canvas: Canvas, cue: Cue, active: Int, timeMs: Long, l: Layout, middle: Float, above: Float, below: Float, alpha: Float) {
        val word = cue.words.take(active + 1).lastOrNull { it.emoji.isNotEmpty() && timeMs >= it.startMs } ?: return
        val t = ((timeMs - word.startMs) / EMOJI_MS.toFloat()).coerceIn(0f, 1f)
        face.textSize = l.size * EMOJI_SIZE
        face.alpha = (255 * alpha * min(1f, t * 3)).toInt()
        val tall = face.textSize * 1.15f
        val y = if (middle - above - tall > 0) -above - tall / 2 else below + tall / 2
        val scale = 0.4f + 0.6f * overshoot(t)
        canvas.save()
        canvas.translate(0f, y)
        canvas.scale(scale, scale)
        canvas.drawText(word.emoji, 0f, -(face.ascent() + face.descent()) / 2, face)
        canvas.restore()
    }

    private fun english(canvas: Canvas, e: Second, style: Style, middle: Float, top: Float) {
        for (paint in listOf(fill, edge, glow)) { paint.typeface = fonts.typeface(style.font); paint.textSize = e.size; paint.maskFilter = null }
        fill.shader = null
        fill.color = style.englishColor
        // An outline of its own, so it can be read on every video and with every look.
        edge.color = readableOn(style.englishColor)
        edge.strokeWidth = e.size * 0.16f
        val row = e.height / e.rows.size
        e.rows.forEachIndexed { i, text ->
            val y = top + row * i + row * 0.76f
            for (paint in listOf(edge, fill)) {
                var x = middle - length(text) / 2
                for (word in text.split(' ')) { canvas.drawText(word, x, y, paint); x += fill.measureText(word) + space() }
            }
        }
    }

    /** Some of the Sinhala fonts have almost no space between English words. */
    private fun space() = max(fill.measureText(" "), fill.textSize * 0.24f)
    private fun length(text: String) = text.split(' ').let { all -> all.sumOf { fill.measureText(it).toDouble() }.toFloat() + space() * (all.size - 1) }

    /** Breaks the English sentence into rows of about the same length, and makes it smaller if it needs more than two. */
    private fun englishFor(text: String, style: Style, width: Int, height: Int, unit: Int): Second {
        val wanted = listOf(text, style.font, style.size, width, height, unit)
        second?.let { if (secondKey == wanted) return it }
        fill.typeface = fonts.typeface(style.font)
        val room = width * 0.88f
        val words = text.split(' ')
        // Big looks would make the English too big, and quiet ones too small to read.
        var size = unit * (style.size * 0.6f).coerceIn(0.036f, 0.05f)
        var rows: List<String>
        while (true) {
            fill.textSize = size
            val whole = length(text)
            val count = if (whole <= room) 1 else 2
            rows = if (count == 1) listOf(text) else {
                val cut = (1 until words.size).minByOrNull { max(length(words.take(it).joinToString(" ")), length(words.drop(it).joinToString(" "))) }
                if (cut == null) listOf(text) else listOf(words.take(cut).joinToString(" "), words.drop(cut).joinToString(" "))
            }
            val widest = rows.maxOf { length(it) }
            if (widest <= room) break
            size *= min(0.97f, room / widest)
        }
        return Second(size, rows, rows.maxOf { length(it) }, size * 1.25f * rows.size).also { second = it; secondKey = wanted }
    }

    private fun text(canvas: Canvas, word: Placed, letters: String, color: Int, alpha: Float, oneColour: Boolean = false) {
        val both = fill.shader
        if (oneColour) fill.shader = null
        fill.color = color
        fill.alpha = (Color.alpha(color) * alpha).toInt()
        // A shader is placed from the top of the drawing, so the line is moved there instead of the letters.
        canvas.save()
        canvas.translate(word.left, word.baseline)
        canvas.drawText(letters, 0f, 0f, fill)
        canvas.restore()
        fill.shader = both
    }

    /** Places the words around the middle of the caption, on as many rows as they need. */
    private fun layoutFor(cue: Cue, style: Style, width: Int, height: Int, unit: Int): Layout {
        val wanted = Key(cue.words.map { it.text }, style.keyWords(cue.words), style.font, style.size, style.outline, gap(style), air(style), style.strongFont, style.strong, style.stack && cue.words.size <= 4, side(style), width, height, unit)
        layout?.let { if (key == wanted) return it }
        fill.typeface = fonts.typeface(style.font)
        val full = unit * style.size
        var made = place(wanted, full, style)
        // Many rows of big words on a wide video can be taller than the picture.
        if (made.height > height * 0.9f) made = place(wanted, full * height * 0.9f / made.height, style)
        return made.also { layout = it; key = wanted }
    }

    private fun place(wanted: Key, size: Float, style: Style): Layout {
        fill.textSize = size
        val room = max(wanted.width * 0.5f, min(wanted.width * 0.88f, wanted.width * 0.97f - 2 * wanted.side * size))
        val own = wanted.words.indices.map { if (wanted.strong[it] && wanted.strongFont.isNotEmpty()) wanted.strongFont else wanted.font }
        // Some letters reach past the space that the font keeps for them.
        val ink = Rect()
        val lengths = wanted.words.mapIndexed { i, word -> fill.typeface = fonts.typeface(own[i]); fill.measureText(word) }
        val overs = wanted.words.mapIndexed { i, word ->
            fill.typeface = fonts.typeface(own[i])
            fill.getTextBounds(word, 0, word.length, ink)
            maxOf(0f, -ink.left.toFloat(), ink.right - lengths[i])
        }
        // A word that is too long becomes smaller by itself. The other words keep their size.
        val scales = wanted.words.indices.map { i -> min(if (wanted.strong[i] && wanted.grown) strongSize(style) * (if (own[i] == wanted.font) 1f else (fonts.letter(wanted.font) / fonts.letter(own[i])).coerceIn(0.8f, EVEN)) else 1f, room / max(1f, lengths[i] + 2 * overs[i])) }
        val over = overs.indices.maxOf { overs[it] * scales[it] }

        // Some fonts have a very narrow space, which makes Sinhala words run together.
        fill.typeface = fonts.typeface(wanted.font)
        val space = maxOf(fill.measureText(" "), size * 0.24f).coerceAtMost(size * 0.36f) + size * style.outline * 0.6f + size * wanted.gap
        val rows = mutableListOf(mutableListOf<Int>())
        var used = 0f
        val widths = wanted.words.indices.map { lengths[it] * scales[it] }
        widths.forEachIndexed { i, w ->
            if (used > 0 && (wanted.stack || used + space + w > room)) { rows += mutableListOf<Int>(); used = 0f }
            used += if (used > 0) space + w else w
            rows.last() += i
        }
        // Real letter heights, because Sinhala signs reach further up and down than Latin letters.
        val reach = own.map { font -> fonts.heights(font).let { (above, below) -> size * max(above, -1.15f) to size * min(below, 0.42f) } }
        val (ascent, descent) = fonts.heights(wanted.font).let { (above, below) -> size * max(above, -1.15f) to size * min(below, 0.42f) }
        // A row with a bigger word is as tall as that word.
        val rowUps = rows.map { row -> row.minOf { reach[it].first * scales[it] } }
        val rowHeights = rows.mapIndexed { r, row -> (row.maxOf { reach[it].second * scales[it] } - rowUps[r]) * 1.04f * (1 + wanted.air) }
        val totalHeight = rowHeights.sum()
        val rowTops = rowHeights.runningFold(0f) { a, b -> a + b }
        val rowWidths = rows.map { row -> row.sumOf { widths[it].toDouble() }.toFloat() + space * (row.size - 1) }
        val placed = rows.flatMapIndexed { r, row ->
            var x = -rowWidths[r] / 2
            row.map { i ->
                Placed(wanted.words[i], x, -totalHeight / 2 + rowTops[r] + rowHeights[r] * wanted.air / 2 - rowUps[r], widths[i], scales[i], reach[i].first * scales[i], reach[i].second * scales[i], own[i])
                    .also { x += widths[i] + space }
            }
        }
        return Layout(size, placed, rowWidths.max(), totalHeight, ascent, descent, over)
    }

    companion object {
        private const val ENTER_MS = 280
        private const val WORD_MS = 130
        private const val WORD_POP_MS = 190
        private const val STAGGER_MS = 70
        private const val EMOJI_MS = 260
        private const val LEAVE_MS = 130
        private const val SWEEP_MS = 420f
        private const val HEAT_MS = 520f
        private const val DROP_MS = 420f
        private const val ZOOM_MS = 260f
        private const val RAYS_MS = 260f
        private const val LIGHT_MS = 280f
        /** Where the stars are, as shares of half the caption, and how big each is. */
        private val STARS = listOf(Triple(-1f, -0.7f, 1f), Triple(0.95f, -0.95f, 0.75f), Triple(1.05f, 0.35f, 1.1f), Triple(-0.95f, 0.8f, 0.6f), Triple(0.7f, 1.08f, 0.55f))

        /** The box of FLASH blinks twice and then goes away. */
        private fun flash(ms: Float): Float = when {
            ms < 70 -> 1f
            ms < 120 -> 0.15f
            ms < 380 -> 1f
            else -> (1 - (ms - 380) / 160f).coerceAtLeast(0f)
        }
        const val EMOJI_SIZE = 1.55f
        /** How much bigger important words are. */
        private const val STRONG = 1.28f

        /** With a font of their own, key words are much bigger than the rest, like a title in a magazine. */
        fun strongSize(style: Style) = if (!style.strong) 1f else if (style.strongFont.isNotEmpty()) 1.6f else STRONG

        /** More room between the words for looks that draw something around them. */
        private fun gap(style: Style) = max(
            if (style.highlight in listOf(Highlight.MARKER, Highlight.FLASH, Highlight.FRAME, Highlight.GLIDE)) 0.12f else 0f,
            when (style.decor) { Decor.CIRCLE -> 0.22f; Decor.PAPER -> 0.32f; Decor.PEN -> 0.12f; else -> 0f },
        )

        /** More room between the rows, as a share of a row. */
        private fun air(style: Style) = when (style.decor) { Decor.CIRCLE -> 0.12f; Decor.PAPER -> 0.08f; else -> 0f }
        /** Fonts draw their letters at different sizes. At most this much is evened out. */
        const val EVEN = 1.5f
        private const val TAIL = 0.42f
        private const val GLIDE_MS = 190f
        private const val REVEAL_MS = 420f
        private const val REVEAL_STEP_MS = 60L
        private const val LETTER_MS = 300f
        private const val LETTERS_MS = 420f
        private const val JELLY_MS = 520f
        private const val PEN_MS = 380f
        private const val SHINE_WAIT_MS = 260L
        private const val SHINE_MS = 750f
        private const val SIGNAL_STEP_MS = 45L
        /** How far the two colours are from the letters in each step of SIGNAL, across and down. */
        private val SIGNAL = listOf(0.13f to 0.03f, -0.1f to 0f, 0.07f to -0.02f, -0.04f to 0f, 0.028f to 0f)
        private val TILTS = listOf(-2.2f, 1.6f, -0.9f, 2.4f, -1.5f)

        /** Where each letter of a word ends, together with its signs. */
        private fun pieces(text: String): List<Int> {
            val ends = mutableListOf<Int>()
            val letters = BreakIterator.getCharacterInstance().apply { setText(text) }
            while (letters.next() != BreakIterator.DONE) if (text[letters.current() - 1] !in "\u200D\u0DCA" || letters.current() == text.length) ends += letters.current()
            return ends
        }

        /** The part of a word that has been typed. Letters stay together with their signs, so Sinhala never looks broken. */
        fun typed(text: String, word: Word, timeMs: Long): String {
            val part = (timeMs - word.startMs) / max(1f, (word.endMs - word.startMs) * 0.7f)
            val ends = pieces(text)
            return if (part >= 1 || ends.isEmpty()) text else text.substring(0, ends[(part * ends.size).toInt().coerceIn(ends.indices)])
        }

        private const val GLOW_MARGIN = 1.3f

        /**
         * How bright a neon light is while it comes on. It swells once and then stays on: captions change every second
         * or so, and a light that flashes or fades each time looks broken.
         */
        fun glowLevel(cue: Cue, timeMs: Long, style: Style): Float {
            if (style.glow <= 0 || style.motion != Motion.FLICKER) return 1f
            return 0.55f + 0.45f * lightUp(timeMs - cue.startMs)
        }

        private fun lightUp(ms: Long): Float = 1 - (1 - (ms / LIGHT_MS).coerceIn(0f, 1f)).pow(2)

        /** True while something in the caption is moving, so the next frame will look different. */
        fun moving(cue: Cue, timeMs: Long, style: Style): Boolean {
            if (style.highlight == Highlight.FILL || style.decor == Decor.STARS) return true
            if (style.leave && cue.endMs - timeMs <= LEAVE_MS) return true
            if (style.emojis && cue.words.any { it.emoji.isNotEmpty() && timeMs - it.startMs in 0..EMOJI_MS + 40L }) return true
            if (style.motion == Motion.FLICKER && timeMs - cue.startMs <= 400) return true
            val spoken = cue.words[cue.activeWord(timeMs)]
            val since = timeMs - cue.startMs
            when (style.motion) {
                Motion.NONE -> Unit
                Motion.TYPE -> if (timeMs <= spoken.endMs) return true
                Motion.WORDS -> if (timeMs - spoken.startMs <= WORD_POP_MS + 40) return true
                Motion.SWEEP, Motion.HEAT, Motion.DROP, Motion.ZOOM -> if (timeMs - spoken.startMs <= 700) return true
                Motion.JELLY -> if (timeMs - spoken.startMs <= JELLY_MS + 40) return true
                Motion.REVEAL -> if (since <= REVEAL_MS + REVEAL_STEP_MS * cue.words.size + 40) return true
                Motion.LETTERS -> if (since <= LETTERS_MS + LETTER_MS + 40) return true
                Motion.BLUR, Motion.SLIDE -> if (since <= ENTER_MS + STAGGER_MS * cue.words.size + 40) return true
                else -> if (since <= ENTER_MS + 40) return true
            }
            if (style.decor == Decor.FLOWER && since <= 450) return true
            if ((style.decor == Decor.RAYS || style.highlight == Highlight.FLASH) && timeMs - spoken.startMs <= 600) return true
            if (style.decor == Decor.SHINE && since <= SHINE_WAIT_MS + SHINE_MS + 40) return true
            if (style.decor == Decor.CIRCLE || style.decor == Decor.PEN) if (cue.words.any { timeMs - it.startMs in 0..PEN_MS.toLong() + 40 }) return true
            if (style.highlight == Highlight.GLIDE && timeMs - spoken.startMs <= GLIDE_MS + 40) return true
            return style.highlight != Highlight.NONE && timeMs - cue.words[cue.activeWord(timeMs)].startMs <= WORD_MS
        }

        private fun overshoot(t: Float): Float { val u = t - 1; return 1 + 2.7f * u * u * u + 1.7f * u * u }
        private fun spring(t: Float): Float = if (t >= 1) 1f else 1 - exp(-5 * t) * cos(t * 3.2f * PI.toFloat())

        fun mix(a: Int, b: Int, t: Float): Int {
            fun c(x: Int, y: Int) = (x + (y - x) * t).toInt()
            return Color.argb(c(Color.alpha(a), Color.alpha(b)), c(Color.red(a), Color.red(b)), c(Color.green(a), Color.green(b)), c(Color.blue(a), Color.blue(b)))
        }

        fun readableOn(color: Int): Int = if (Color.luminance(color) > 0.4f) Color.rgb(20, 16, 14) else Color.WHITE
    }
}
