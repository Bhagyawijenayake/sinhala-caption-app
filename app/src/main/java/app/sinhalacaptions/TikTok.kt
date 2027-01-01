package app.sinhalacaptions

import android.graphics.RectF
import kotlin.math.min

/**
 * Where TikTok puts its own buttons and text on a full-screen video. Measured on the For You screen of the Android app in
 * December 2026 (a 1080 pixel wide phone). TikTok keeps its buttons at a fixed distance from the bottom of the video,
 * so everything is counted from there, in units of 1/[WIDE] of the width of the video. Other phones differ a little.
 */
object TikTok {
    const val WIDE = 1162f

    /** The places in a video of this size that TikTok covers, in pixels of the video. */
    fun zones(width: Float, height: Float): List<RectF> {
        val u = width / WIDE
        return listOf(
            RectF(width - 190 * u, height - 1030 * u, width, height),
            RectF(0f, height - 230 * u, width - 190 * u, height),
            RectF(0f, 0f, width, 235 * u),
        )
    }

    fun covers(c: RectF, width: Int, height: Int) = zones(width.toFloat(), height.toFloat()).any { RectF.intersects(it, c) }
    fun fits(width: Int, height: Int) = height > width * 1.5f

    /**
     * The part of the video where a caption stays clear of all that. Above the buttons the whole width is free. Beside
     * them the free part is as wide on the left as on the right of the caption, so every caption has the same middle.
     */
    fun free(width: Float, height: Float, across: Float, position: Float): RectF {
        val u = width / WIDE
        val buttons = height - 1030 * u
        val above = position * height < buttons
        val right = if (above) width else width - 190 * u
        val middle = (across * width).coerceIn(width * 0.3f, right - width * 0.3f)
        val half = min(middle, right - middle)
        return RectF(middle - half, 235 * u, middle + half, if (above) buttons else height - 230 * u)
    }
}
