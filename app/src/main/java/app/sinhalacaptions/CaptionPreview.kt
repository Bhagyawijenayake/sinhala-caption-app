package app.sinhalacaptions

import android.content.Context
import android.graphics.Canvas
import android.view.View
import app.sinhalacaptions.core.Caption

/** Sits exactly over the picture of the playing video and draws the current caption. */
class CaptionPreview(context: Context) : View(context) {
    private val painter = CaptionPainter(context)
    private var frame: CaptionFrame? = null

    fun show(captions: List<Caption>, timeMs: Long) {
        val next = CaptionFrame.at(captions, timeMs)
        if (next != frame) { frame = next; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        frame?.let { painter.draw(canvas, it.caption, it.activeWord, width, height, height * CaptionPainter.POSITION) }
    }
}
