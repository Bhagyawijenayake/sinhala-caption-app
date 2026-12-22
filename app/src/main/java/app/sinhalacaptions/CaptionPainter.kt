package app.sinhalacaptions

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.Timing
import kotlin.math.min

/** Draws a caption. The preview and the exported video both use this, so they look the same. */
class CaptionPainter(context: Context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.createFromAsset(context.assets, "fonts/NotoSansSinhala.ttf")
        fontVariationSettings = "'wght' 800"
    }
    private val outline = Paint(fill).apply {
        fontVariationSettings = "'wght' 800"
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }

    /** Draws centred on [centerY] for a video that is [videoWidth] by [videoHeight]. */
    fun draw(canvas: Canvas, caption: Caption, activeWord: Int, videoWidth: Int, videoHeight: Int, centerY: Float) {
        val words = caption.words
        if (words.isEmpty()) return
        var size = min(videoWidth, videoHeight) * 0.068f
        setSize(size)
        val room = videoWidth * 0.88f
        val widest = words.maxOf { fill.measureText(it) }
        if (widest > room) { size *= room / widest; setSize(size) }

        val space = fill.measureText(" ")
        val rows = mutableListOf(mutableListOf<Int>())
        var width = 0f
        words.forEachIndexed { i, word ->
            val w = fill.measureText(word)
            if (width > 0 && width + space + w > room) { rows += mutableListOf<Int>(); width = 0f }
            width += if (width > 0) space + w else w
            rows.last() += i
        }

        val rowHeight = size * 1.45f
        var baseline = centerY - rowHeight * rows.size / 2 + size * 1.05f
        for (row in rows) {
            var x = (videoWidth - row.sumOf { fill.measureText(words[it]).toDouble() }.toFloat() - space * (row.size - 1)) / 2
            for (i in row) {
                canvas.drawText(words[i], x, baseline, outline)
                fill.color = if (i == activeWord) HIGHLIGHT else Color.WHITE
                canvas.drawText(words[i], x, baseline, fill)
                x += fill.measureText(words[i]) + space
            }
            baseline += rowHeight
        }
    }

    private fun setSize(size: Float) {
        fill.textSize = size
        outline.textSize = size
        outline.strokeWidth = size * 0.16f
    }

    companion object {
        val HIGHLIGHT = Color.rgb(255, 210, 63)
        /** How far down the video the middle of the caption sits. */
        const val POSITION = 0.76f
        /** Height of the strip that holds the caption in the exported video. */
        const val STRIP = 0.4f
    }
}

/** What is on screen at a moment. Two equal frames look the same, so they are drawn only once. */
data class CaptionFrame(val caption: Caption, val activeWord: Int) {
    companion object {
        fun at(captions: List<Caption>, timeMs: Long) =
            Timing.at(captions, timeMs)?.let { CaptionFrame(it, Timing.activeWord(it, timeMs)) }
    }
}
