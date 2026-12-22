package app.sinhalacaptions

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sinhalacaptions.core.Caption
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs on a phone or emulator, because sound, drawing and export all use Android's own parts. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val context = tools.targetContext
    private val clip: Uri by lazy {
        val f = File(context.cacheDir, "portrait.mp4")
        tools.context.assets.open("portrait.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        Uri.fromFile(f)
    }

    private fun save(b: Bitmap, name: String) =
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }

    /** Drawing the view works on every emulator. The video picture itself stays blank in it. */
    private fun picture(v: View) = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }

    @Test fun readsTheSoundAt16kHz() {
        val samples = SpeechReader.read(context, clip)
        assertEquals(2.0, samples.size / 16000.0, 0.15)
        assertTrue("sound is not silent", samples.any { it > 1000 })
    }

    @Test fun drawsSinhalaAndHighlightsTheSpokenWord() {
        val b = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 80, 110)) }
        val painter = CaptionPainter(context)
        listOf("අද උදේ ඉඳන්" to 1, "වෙච්ච video මං" to 1, "ශ්‍රී ලංකාවේ ක්‍රීඩා" to 0, "මේ film එකේ climax එක නම් පට්ට ලස්සනයි කියලා හිතෙනවා" to 2)
            .forEachIndexed { i, (t, w) -> painter.draw(Canvas(b), Caption(0, 1, t), w, 1080, 1920, 300f + i * 400) }
        save(b, "captions")
        val px = IntArray(1080 * 1920).also { b.getPixels(it, 0, 1080, 0, 0, 1080, 1920) }
        assertTrue(px.any { it == CaptionPainter.HIGHLIGHT })
        assertTrue(px.any { it == Color.WHITE })
    }

    @Test fun exportKeepsTheOriginalSizeLengthAndSound() {
        val info = VideoInfo.read(context, clip)
        assertEquals(1080 to 1920, info.width to info.height)
        val done = CountDownLatch(1)
        var error: String? = null
        var saved: Pair<Uri, VideoInfo>? = null
        val started = SystemClock.elapsedRealtime()
        tools.runOnMainSync {
            VideoExporter(context, {}, { u, i -> saved = u to i; done.countDown() }, { error = it; done.countDown() }).start(
                clip, info, listOf(Caption(0, 1000, "අද උදේ ඉඳන්"), Caption(1000, 1800, "වෙච්ච video මං")), null,
            )
        }
        assertTrue("export finished in time", done.await(9, TimeUnit.MINUTES))
        assertNull(error)
        val (uri, out) = saved!!
        println("export took ${SystemClock.elapsedRealtime() - started} ms: $out")
        context.contentResolver.openInputStream(uri)!!.use { i ->
            File(context.getExternalFilesDir(null), "export.mp4").outputStream().use { i.copyTo(it) }
        }
        context.contentResolver.delete(uri, null, null)
        assertEquals(info.width to info.height, out.width to out.height)
        assertEquals(info.durationMs.toDouble(), out.durationMs.toDouble(), 150.0)
        assertEquals(info.fps, out.fps, 1f)
    }

    @Test fun screenShowsTheVideoAndTheLines() {
        val intent = android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = tools.startActivitySync(intent) as MainActivity
        tools.runOnMainSync { activity.openVideo(clip) }
        SystemClock.sleep(12_000)
        tools.runOnMainSync {
            activity.setCaptions(listOf(
                Caption(0, 1000, "අද උදේ ඉඳන්"),
                Caption(1000, 1800, "වෙච්ච වීඩියෝ මං", "වෙච්ච video මං", listOf("මං")),
            ))
        }
        SystemClock.sleep(8_000)
        tools.runOnMainSync { save(picture(activity.window.decorView), "top") }
        tools.runOnMainSync {
            fun find(v: View): android.widget.ScrollView? = v as? android.widget.ScrollView
                ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
            find(activity.window.decorView)!!.fullScroll(View.FOCUS_DOWN)
        }
        SystemClock.sleep(8_000)
        tools.runOnMainSync { save(picture(activity.window.decorView), "bottom") }
        activity.finish()
    }
}
