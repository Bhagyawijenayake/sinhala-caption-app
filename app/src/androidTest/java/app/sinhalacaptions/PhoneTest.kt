package app.sinhalacaptions

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Motion
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Word
import app.sinhalacaptions.core.Words
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.sinhalacaptions.ui.Tab
import app.sinhalacaptions.ui.tikTokGuide
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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

    private val fonts by lazy { Fonts(context) }
    private fun cue(text: String) = Words.split(text).mapIndexed { i, w -> Word(w, i * 500L, i * 500L + 500, 0) }.let { Cue(0, it, it.size * 500L) }

    /** One picture of all styles and fonts, drawn by the same code as the preview and the export. */
    @Test fun drawsEveryStyleAndFont() {
        val w = 1080; val cell = 540; val high = 330; val rows = (Style.PRESETS.size + 1) / 2
        val fontsTop = 150 + rows * high + 110
        val b = Bitmap.createBitmap(w, fontsTop + (Fonts.BUILT_IN.size + 2) / 3 * 190 + 30, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF14100E.toInt()) }
        val c = Canvas(b)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.typeface("GoogleSans"); color = 0xFFFFF3DC.toInt(); textSize = 54f }
        c.drawText("Caption styles", 30f, 95f, label)
        val card = Paint(Paint.ANTI_ALIAS_FLAG)
        val painter = CaptionPainter(fonts)
        Style.PRESETS.forEachIndexed { i, style ->
            val x = i % 2 * cell + 15f; val y = 150f + i / 2 * high
            card.shader = LinearGradient(x, y, x + cell, y + high, 0xFF3B4A52.toInt(), 0xFF6B5648.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(x, y, x + cell - 30, y + high - 30, 28f, 28f, card)
            val text = when (style.wordsPerCue) { 1 -> "ලස්සන"; 2 -> "පට්ට ලස්සනයි"; 3 -> "ලස්සන video එකක්"; else -> "අද අපි ලස්සන video එකක් බලමු" }
            val before = b.copy(Bitmap.Config.ARGB_8888, false)
            c.save(); c.clipRect(x, y, x + cell - 30, y + high - 30); c.translate(x, y)
            painter.draw(c, cue(text), when { style.wordsPerCue == 1 -> 400L; style.motion == Motion.TYPE -> 1700L; style.motion == Motion.WORDS -> 1400L; else -> 900L }, style.copy(position = 0.42f, size = style.size * if (style.wordsPerCue in 1..3) 1.7f else 1.4f), cell - 30, high - 30)
            c.restore()
            assertFalse("${style.preset} draws something", before.sameAs(b))
            label.textSize = 30f
            c.drawText(style.preset, x + 24, y + high - 55, label)
        }
        label.textSize = 54f
        c.drawText("Sinhala fonts", 30f, fontsTop - 35f, label)
        card.shader = null; card.color = 0xFF332A25.toInt()
        Fonts.BUILT_IN.forEachIndexed { i, font ->
            val x = i % 3 * 360 + 15f; val y = fontsTop + i / 3 * 190f
            c.drawRoundRect(x, y, x + 330, y + 170, 28f, 28f, card)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.typeface(font.id); color = Color.WHITE; textSize = 62f; textAlign = Paint.Align.CENTER }
            c.drawText("සිංහල අකුරු", x + 165, y + 85, p.apply { textSize *= minOf(1f, 290 / measureText("සිංහල අකුරු")) })
            label.textSize = 28f
            c.drawText(font.name, x + 165 - label.measureText(font.name) / 2, y + 140, label)
        }
        save(b, "styles")
    }

    /** Each way of coming in, at a few moments. */
    @Test fun drawsTheNewAnimations() {
        val kinds = listOf(Motion.WORDS, Motion.SLAM, Motion.BLUR, Motion.SLIDE, Motion.TYPE)
        val times = listOf(40L, 120, 260, 620, 1400)
        val b = Bitmap.createBitmap(times.size * 420, kinds.size * 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF33414A.toInt()) }
        val painter = CaptionPainter(fonts)
        kinds.forEachIndexed { r, kind -> times.forEachIndexed { c, t ->
            Canvas(b).apply { translate(c * 420f, r * 200f); clipRect(0, 0, 420, 200)
                painter.draw(this, cue("ශ්‍රී ලංකාවේ ක්‍රීඩා"), t, Style(motion = kind, font = "Montserrat", size = 0.24f, position = 0.5f), 420, 200) }
        } }
        save(b, "motions")
        assertEquals("ක්‍රී", CaptionPainter.typed("ක්‍රීඩා", Word("", 0, 1000, 0), 10))
    }

    /** The looks of the first group, moment by moment. */
    @Test fun drawsTheMovingLooks() {
        val times = listOf(60L, 180, 330, 620, 1090, 1250, 1450, 1930)
        for (group in listOf("Moving", "New")) {
        val looks = Style.GROUPS.toMap().getValue(group)
        val b = Bitmap.createBitmap(times.size * 250, looks.size * 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4A5A55.toInt()) }
        looks.forEachIndexed { r, look -> val painter = CaptionPainter(fonts); times.forEachIndexed { c, t ->
            val all = listOf("අද", "ලස්සන", "video", "එකක්").mapIndexed { i, w -> Word(w, i * 500L, i * 500L + 500, 0) }
            val cue = Words.at(Words.group(all, look.wordsPerCue), t)!!
            Canvas(b).apply { translate(c * 250f, r * 200f); clipRect(0, 0, 246, 196); painter.draw(this, cue, t, look.copy(size = look.size * 2.3f, position = 0.5f), 246, 196) }
        } }
        save(b, if (group == "Moving") "moving" else "new")
        }
    }

    /** The new looks in the app itself, and a light switch between them on a project that has an older look. */
    @Test fun showsTheNewLooks() {
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openSample() }
        waitFor("the sample is open") { studio.info != null && studio.cues.isNotEmpty() }
        for (name in listOf("Magazine", "Glider")) {
            ui { studio.restyle { it.withPreset(Style.PRESETS.first { s -> s.preset == name }) }; studio.player.pause(); studio.player.seekTo(4200) }
            SystemClock.sleep(3000)
            a.photo("7-$name")
        }
        ui { studio.leave() }
    }

    /** Long words, big text and captions dragged to a side must never be cut off, in any look and at any moment. */
    @Test fun longWordsStayInsideTheVideo() {
        val w = 180; val h = 320; val edge = 120
        val b = Bitmap.createBitmap(w + 2 * edge, h + 2 * edge, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(b.width * b.height)
        val problems = mutableListOf<String>()
        val texts = listOf("විශ්වවිද්‍යාලයේදී ප්‍රජාතන්ත්‍රවාදීකරණයෙන් congratulations", "අද internationalization එක")
        // For a quick check of some looks: am instrument -e looks "Rocket,Pebble"
        val only = InstrumentationRegistry.getArguments().getString("looks")?.split(",")
        for (look in Style.PRESETS.filter { only == null || it.preset in only }) {
            var worst = 0; var why = ""
            for (size in listOf(look.size, 0.16f)) for ((across, down) in listOf(0.5f to 0.5f, 0.05f to 0.02f, 0.95f to 0.98f)) for (strong in listOf(false, true)) for (text in texts) {
                val painter = CaptionPainter(fonts)
                val style = look.copy(size = size, across = across, position = down)
                val words = cue(text).words.map { it.copy(strong = strong) }
                for (one in Words.group(words, look.wordsPerCue)) for (at in listOf(20L, 80, 160, 300, 480, 540, 700, 1080, 1300)) {
                    if (one.startMs + at >= one.endMs) continue
                    b.eraseColor(0)
                    painter.draw(Canvas(b).apply { translate(edge.toFloat(), edge.toFloat()) }, one, one.startMs + at, style, w, h)
                    // Soft light and shadow may fade out over the side, solid letters may not.
                    var out = 0
                    fun look(left: Int, top: Int, wide: Int, high: Int, far: (Int, Int) -> Int) {
                        b.getPixels(pixels, 0, wide, left, top, wide, high)
                        for (y in 0 until high step 2) for (x in 0 until wide step 2) if (pixels[y * wide + x] ushr 24 > 150) out = maxOf(out, far(x, y))
                    }
                    look(0, 0, edge, b.height) { x, _ -> edge - x }
                    look(edge + w, 0, edge, b.height) { x, _ -> x + 1 }
                    look(edge, 0, w, edge) { _, y -> edge - y }
                    look(edge, edge + h, w, edge) { _, y -> y + 1 }
                    if (out > worst) { worst = out; why = "size $size across $across down $down strong $strong at $at '${one.text}'" }
                }
            }
            println("OUTSIDE ${look.preset}: $worst px $why")
            if (worst > 0) problems += "${look.preset}: $worst px, $why"
        }
        assertTrue("${problems.size} looks go outside: ${problems.joinToString()}", problems.isEmpty())
    }

    /** The guide on a 9:16 and on a taller video. The numbers were measured on a real TikTok screen. */
    @Test fun drawsTheTikTokGuide() {
        for ((name, h) in listOf("tiktok" to 2066, "tiktok-tall" to 2340)) {
            val w = if (h == 2066) 1162 else 1080
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF5A6B66.toInt()) }
            val c = Canvas(b)
            CaptionPainter(fonts).draw(c, cue("අද අපි ලස්සන"), 900, Style.USUAL.copy(position = 0.45f), w, h)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(w.toFloat(), h.toFloat())) { tikTokGuide(warn = h != 2066) }
            save(b, name)
        }
        fun covers(x: Float, y: Float) = TikTok.covers(RectF(x - 5, y - 5, x + 5, y + 5), 1162, 2066)
        for (y in listOf(1102f, 1279f, 1446f, 1615f, 1784f, 1975f)) assertTrue("button at $y", covers(1035f, y))
        assertTrue("name", covers(200f, 1890f))
        assertTrue("tabs", covers(865f, 172f))
        for ((x, y) in listOf(581f to 1033f, 581f to 1700f, 1035f to 900f)) assertFalse("free at $x, $y", covers(x, y))
    }

    /** With "Keep clear of TikTok's buttons" on, no look may reach under them, wherever the caption was put. */
    @Test fun captionsStayClearOfTikTok() {
        val w = 232; val h = 412
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val zones = TikTok.zones(w.toFloat(), h.toFloat()).map { android.graphics.Rect().apply { it.round(this) } }
        val pixels = IntArray(w * h)
        val problems = sortedSetOf<String>()
        val sheet = Bitmap.createBitmap(6 * (w + 8), 2 * (h + 8), Bitmap.Config.ARGB_8888); var cell = 0
        Style.PRESETS.forEachIndexed { n, look ->
            val painter = CaptionPainter(fonts)
            for ((across, down) in listOf(0.5f to 0.72f, 0.5f to 0.5f, 0.95f to 0.98f, 0.05f to 0.02f)) {
                val style = look.copy(across = across, position = down, clear = true, english = down == 0.72f, emojis = true)
                val words = cue("අද විශ්වවිද්\u200dයාලයේදී congratulations").words.mapIndexed { i, it -> it.copy(strong = i == 1, emoji = if (i == 1) "🎓" else "") }
                val one = Words.group(words, look.wordsPerCue).last().copy(english = "Today at the university, congratulations")
                for (at in listOf(160L, 540, 1080)) {
                    if (one.startMs + at >= one.endMs) continue
                    b.eraseColor(0)
                    val where = painter.draw(Canvas(b), one, one.startMs + at, style, w, h)
                    if (TikTok.covers(where, w, h)) problems += "${look.preset} bounds at $across $down"
                    for (z in zones) {
                        b.getPixels(pixels, 0, z.width(), z.left, z.top, z.width(), z.height())
                        // The first two lines beside the edge are left out, because the edges of the letters are soft.
                        for (y in 2 until z.height() - 2) for (x in (if (z.left > 0) 2 else 0) until z.width()) if (pixels[y * z.width() + x] ushr 24 > 150) problems += "${look.preset} at $across $down"
                    }
                }
                if (n in listOf(0, 1, 5, 13, 18, 25) && (down == 0.72f || down == 0.5f)) {
                    val c = Canvas(sheet); val k = cell / 2 + cell % 2 * 6; cell++
                    c.translate((k % 6) * (w + 8f), (k / 6) * (h + 8f)); c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = Color.rgb(80, 100, 110) })
                    painter.draw(c, one, minOf(one.endMs - 1, one.words.last().startMs + 400), style, w, h)
                    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(w.toFloat(), h.toFloat())) { tikTokGuide(warn = false) }
                }
            }
        }
        save(sheet, "clear")
        assertTrue("${problems.size}: $problems", problems.isEmpty())
    }

    /** Captions that moved away from a face are saved where the preview shows them, one high and one low. */
    @Test fun exportFollowsThePlaces() {
        val info = VideoInfo.read(context, clip)
        val cues = Words.group(Words.fromLines(listOf(Caption(0, 900, "internationalization"), Caption(900, 1800, "internationalization."))), 1).mapIndexed { i, c -> c.copy(place = if (i == 0) 0.1f else 0.9f) }
        val done = CountDownLatch(1)
        var saved: Uri? = null
        tools.runOnMainSync { VideoExporter(context, fonts, {}, { u, _ -> saved = u; done.countDown() }, { done.countDown() }).start(clip, info, cues, Style.USUAL, null, bank = SoundBank(context)) }
        assertTrue("export finished in time", done.await(9, TimeUnit.MINUTES))
        fun yellowRows(of: Uri, ms: Long) = android.media.MediaMetadataRetriever().run { setDataSource(context, of); getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }.let { f ->
            val line = IntArray(1080)
            IntArray(1920) { y -> f.getPixels(line, 0, 1080, 0, y, 1080, 1); line.count { Color.red(it) > 200 && Color.green(it) in 150..240 && Color.blue(it) < 120 } }
        }
        for ((ms, place) in listOf(600L to 0.1f, 1500L to 0.9f)) {
            val rows = yellowRows(saved!!, ms).zip(yellowRows(clip, ms)) { a, b -> maxOf(0, a - b) }
            val near = rows.withIndex().filter { (y, _) -> kotlin.math.abs(y / 1920f - place) < 0.06f }.sumOf { it.value }
            assertTrue("at $ms ms: $near of ${rows.sum()} near $place", near > 3000 && near > rows.sum() * 0.8f)
        }
        context.contentResolver.delete(saved!!, null, null)
    }

    /** The saved video has the caption in the same free place as the preview. */
    @Test fun exportStaysClearOfTikTok() {
        val info = VideoInfo.read(context, clip)
        val style = Style.USUAL.copy(position = 0.98f, across = 0.95f, clear = true)
        val cues = Words.group(Words.fromLines(listOf(Caption(0, 1800, "අද internationalization"))), 3)
        val done = CountDownLatch(1)
        var saved: Uri? = null
        tools.runOnMainSync { VideoExporter(context, fonts, {}, { u, _ -> saved = u; done.countDown() }, { done.countDown() }).start(clip, info, cues, style, null, bank = SoundBank(context)) }
        assertTrue("export finished in time", done.await(9, TimeUnit.MINUTES))
        fun pixels(of: Uri) = android.media.MediaMetadataRetriever().run { setDataSource(context, of); getFrameAtTime(1_500_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }
            .let { f -> IntArray(1080 * 1920).also { f.getPixels(it, 0, 1080, 0, 0, 1080, 1920) } }
        val before = pixels(clip); val after = pixels(saved!!)
        context.contentResolver.delete(saved!!, null, null)
        val free = TikTok.free(1080f, 1920f, style.across, style.position)
        fun yellow(c: Int) = Color.red(c) > 200 && Color.green(c) in 150..240 && Color.blue(c) < 120
        // The test video has some yellow of its own.
        val (inside, outside) = after.indices.filter { yellow(after[it]) && !yellow(before[it]) }.partition { free.contains((it % 1080).toFloat(), (it / 1080).toFloat()) }
        assertTrue("the word is whole: ${inside.size} inside, ${outside.size} outside", inside.size > 3000 && outside.size < 600)
    }

    /** The English line below captions with different heights, near the bottom, and with a long sentence. */
    @Test fun drawsTheEnglishLine() {
        val b = Bitmap.createBitmap(1620, 4 * 480, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF33414A.toInt()) }
        listOf(Style.PRESETS.first { it.preset == "Word pop" }, Style.PRESETS.first { it.preset == "Araliya" }, Style.PRESETS.first { it.preset == "Neon pink" }, Style.PRESETS.first { it.preset == "Quiet" }).forEachIndexed { r, look ->
            val painter = CaptionPainter(fonts)
            listOf(Triple(false, 0.4f, "Today we are watching a lovely video"), Triple(true, 0.4f, "Today we are watching a lovely video"), Triple(true, 0.95f, "Today we are watching a very lovely video together with all of my friends")).forEachIndexed { c, (strong, place, text) ->
                val words = cue("අද ලස්සන video").words.mapIndexed { i, w -> w.copy(strong = strong && i == 1, emoji = if (i == 1) "😍" else "") }
                Canvas(b).apply { translate(c * 540f, r * 480f); clipRect(0, 0, 530, 470)
                    val where = painter.draw(this, Cue(0, words, 1500, text), 1300, look.copy(english = true, emojis = true, position = place), 530, 470)
                    assertTrue("inside the picture: $where", where.top >= -1 && where.bottom <= 471) }
            }
        }
        save(b, "english")
    }

    /** The neon start and glow over a dark picture, moment by moment. */
    @Test fun drawsTheNeonAnimation() {
        val style = Style.PRESETS.first { it.preset == "Neon cyan" }.copy(position = 0.5f)
        val b = Bitmap.createBitmap(1080, 6 * 260, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2A1D22.toInt()) }
        val painter = CaptionPainter(fonts)
        listOf(30L, 100, 180, 250, 700, 1400).forEachIndexed { i, t ->
            Canvas(b).apply { translate(0f, i * 260f); clipRect(0, 0, 1080, 260); painter.draw(this, cue("යාලුකම් පැත්තකින් තියන්න"), t, style.copy(size = 0.33f), 1080, 260) }
        }
        fun light(row: Int) = IntArray(1080 * 260).also { b.getPixels(it, 0, 1080, 0, row * 260, 1080, 260) }.sumOf { Color.green(it).toLong() }
        for (i in 1..5) assertTrue("the light never goes down again, row $i", light(i) >= light(i - 1))
        assertEquals("then it stays the same", light(4), light(5))
        save(b, "neon")
    }

    @Test fun exportKeepsTheOriginalSizeLengthAndSound() {
        val info = VideoInfo.read(context, clip)
        assertEquals(1080 to 1920, info.width to info.height)
        val done = CountDownLatch(1)
        var error: String? = null
        var saved: Pair<Uri, VideoInfo>? = null
        val started = SystemClock.elapsedRealtime()
        tools.runOnMainSync {
            VideoExporter(context, fonts, {}, { u, i -> saved = u to i; done.countDown() }, { error = it; done.countDown() }).start(
                clip, info, Words.group(Words.fromLines(listOf(Caption(0, 1000, "අද උදේ ඉඳන්"), Caption(1000, 1800, "වෙච්ච video මං"))), 3),
                Style.PRESETS.first { it.preset == "Neon cyan" }.copy(position = 0.3f, across = 0.45f), null, bank = SoundBank(context),
            )
        }
        assertTrue("export finished in time", done.await(9, TimeUnit.MINUTES))
        assertNull(error)
        val (uri, out) = saved!!
        println("export took ${SystemClock.elapsedRealtime() - started} ms: $out")
        context.contentResolver.openInputStream(uri)!!.use { i ->
            File(context.getExternalFilesDir(null), "export.mp4").outputStream().use { i.copyTo(it) }
        }
        // The neon light must make the picture around the words brighter in its own colour, not darker.
        val frame = android.media.MediaMetadataRetriever().run { setDataSource(context, uri); getFrameAtTime(1_500_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!.also { release() } }
        val near = IntArray(500 * 130).also { frame.getPixels(it, 0, 500, 200, 500, 500, 130) }.count { Color.green(it) in 60..200 }
        assertTrue("the glow is in the video ($near)", near > 11_000)
        context.contentResolver.delete(uri, null, null)
        assertEquals(info.width to info.height, out.width to out.height)
        assertEquals(info.durationMs.toDouble(), out.durationMs.toDouble(), 150.0)
        assertEquals(info.fps, out.fps, 1f)
    }

    /** Important words and emojis in several looks, with captions near the edges too. */
    @Test fun drawsImportantWordsAndEmojis() {
        val b = Bitmap.createBitmap(1080, 4 * 420, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF33414A.toInt()) }
        val painter = CaptionPainter(fonts)
        val words = cue("අද ලස්සන video එකක්").words.mapIndexed { i, w -> w.copy(strong = i == 1, emoji = if (i == 1) "😍" else "") }
        val cue = Cue(0, words, 2000)
        listOf(Style.PRESETS[0], Style.PRESETS.first { it.preset == "Neon cyan" }, Style.PRESETS[5], Style.PRESETS[9]).forEachIndexed { r, look ->
            listOf(0.6f, 0.05f).forEachIndexed { c, place ->
                Canvas(b).apply { translate(c * 540f, r * 420f); clipRect(0, 0, 530, 410)
                    painter.draw(this, cue, 900, look.copy(size = 0.13f, position = place, emojis = true), 530, 410) }
            }
        }
        save(b, "strong")
    }

    private fun level(samples: ShortArray, from: Double, to: Double) =
        samples.toList().subList((from * 16000).toInt(), minOf(samples.size, (to * 16000).toInt())).let { l -> kotlin.math.sqrt(l.sumOf { it.toDouble() * it } / l.size) }

    /** Adds sounds the way a person does, plays them, and finds them in the saved video. */
    @Test fun addsSoundsAndExportsThem() {
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openWith(clip, lines); studio.addEffect(app.sinhalacaptions.core.Effects.byId.getValue("tada"), 900); studio.tab = Tab.SOUNDS }
        val own = File(context.cacheDir, "My ding.ogg")
        context.assets.open("sounds/ding.ogg").use { i -> own.outputStream().use { i.copyTo(it) } }
        ui { studio.addOwnSound(Uri.fromFile(own), 300) }
        waitFor("the own sound is added") { studio.project!!.sounds.size == 2 }
        val mine = studio.project!!.sounds.first()
        assertTrue(mine.own && mine.atMs == 300L)
        a.photo("7-sounds")
        ui { studio.player.seekTo(0); studio.player.play() }
        SystemClock.sleep(6_000)
        ui { studio.player.pause(); studio.changeSound(mine.id) { it.copy(atMs = 400) }; studio.removeSound(mine.id) }
        assertEquals("tada", studio.project!!.sounds.single().effect)
        val before = SpeechReader.read(context, clip)
        // The look with the most drawing, and an English line.
        ui {
            studio.restyle { it.withPreset(Style.PRESETS.first { s -> s.preset == "Night sky" }).copy(english = true) }
            studio.editEnglish(studio.cues.first(), "This is my new video")
        }
        ui { studio.export(720) }
        waitFor("the export finishes", 500) { studio.export !is Export.Running }
        val done = studio.export as? Export.Done ?: throw AssertionError("${studio.export}")
        val after = SpeechReader.read(context, done.video)
        println("levels before ${level(before, 0.1, 0.7)} ${level(before, 1.1, 1.7)} after ${level(after, 0.1, 0.7)} ${level(after, 1.1, 1.7)}")
        assertEquals("the voice stays as loud", level(before, 0.1, 0.7), level(after, 0.1, 0.7), level(before, 0.1, 0.7) * 0.15)
        assertTrue("the sound is in the video", level(after, 1.1, 1.7) > level(before, 1.1, 1.7) * 1.05)
        assertEquals(2000.0, done.info.durationMs.toDouble(), 200.0)
        context.contentResolver.openInputStream(done.video)!!.use { i -> File(context.getExternalFilesDir(null), "sounds.mp4").outputStream().use { i.copyTo(it) } }
        context.contentResolver.delete(done.video, null, null)
        reset(studio)
    }

    /** A video without any sound of its own can still get sound effects. */
    @Test fun addsSoundsToASilentVideo() {
        val silent = Uri.fromFile(File(context.cacheDir, "silent.mp4").also { f -> tools.context.assets.open("silent.mp4").use { i -> f.outputStream().use { i.copyTo(it) } } })
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openWith(silent, lines); studio.addEffect(app.sinhalacaptions.core.Effects.byId.getValue("tada"), 900); studio.export(720) }
        waitFor("the export finishes", 500) { studio.export !is Export.Running }
        val done = studio.export as? Export.Done ?: throw AssertionError("${studio.export}")
        val after = SpeechReader.read(context, done.video)
        println("silent levels ${level(after, 0.1, 0.6)} ${level(after, 1.0, 1.7)} ${done.info}")
        assertTrue(level(after, 0.1, 0.6) < 30 && level(after, 1.0, 1.7) > 300)
        assertEquals(2000.0, done.info.durationMs.toDouble(), 200.0)
        context.contentResolver.delete(done.video, null, null)
        reset(studio)
    }

    /** The usual way to open a screen waits until nothing moves, which never happens with running caption samples. */
    private fun open(): MainActivity {
        context.startActivity(android.content.Intent(context, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var found: MainActivity? = null
        waitFor("the app opens") {
            tools.runOnMainSync {
                found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
            }
            found != null
        }
        return found!!
    }

    /** Waits for a few drawn frames first, because a slow emulator can be seconds behind. */
    private fun MainActivity.photo(name: String) {
        val frames = CountDownLatch(8)
        tools.runOnMainSync {
            android.view.Choreographer.getInstance().postFrameCallback(object : android.view.Choreographer.FrameCallback {
                override fun doFrame(at: Long) { frames.countDown(); if (frames.count > 0) android.view.Choreographer.getInstance().postFrameCallback(this) }
            })
        }
        assertTrue("the screen is drawn", frames.await(90, TimeUnit.SECONDS))
        tools.runOnMainSync { save(picture(window.decorView), name) }
    }

    private fun waitFor(what: String, seconds: Int = 90, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!ready()) { assertTrue(what, SystemClock.elapsedRealtime() < end); SystemClock.sleep(500) }
    }

    private fun prefs() = context.getSharedPreferences("settings", 0)
    private fun ui(step: () -> Unit) = tools.runOnMainSync(step)
    private val lines = listOf(Caption(0, 1000, "අද උදේ ඉඳන්"), Caption(1000, 1800, "වෙච්ච video මං", doubts = listOf("මං")))

    private fun reset(studio: Studio) = ui {
        studio.stopWork()
        studio.disagree()
        prefs().edit().remove("agreed").commit()
        studio.closeExport()
        studio.notice = null
        if (studio.project != null) studio.leave()
        studio.delete(studio.projects.map { it.id }.toSet())
        studio.keys.forEach { studio.removeKey(it) }
        studio.myStyles.forEach { studio.removeMyStyle(it) }
        studio.goHome()
    }

    /** What a new person sees, from the first screen to the key. */
    @Test fun aNewPersonCanTryEverythingBeforeAddingAKey() {
        val a = open()
        val studio = a.studio
        reset(studio)
        a.photo("1-first")
        ui { studio.openSample() }
        waitFor("the sample opens") { studio.screen == Screen.EDITOR }
        SystemClock.sleep(3_000); a.photo("2-sample")
        ui { studio.restyle { it.withPreset(Style.PRESETS.first { s -> s.preset == "Neon cyan" }) }; studio.saveMyStyle() }
        assertEquals("My look 1", studio.project!!.style.preset)
        ui { studio.leave(); studio.startNew(clip) }
        waitFor("the video opens") { studio.screen == Screen.SETUP }
        assertEquals("new videos start with the saved look", "My look 1", studio.project!!.style.preset)
        a.photo("3-setup")
        // Nothing goes to Google before the person agrees.
        ui { studio.makeCaptions() }
        assertNotNull("the person is asked first", studio.consent)
        a.photo("4-consent")
        ui { studio.disagree() }
        assertEquals("not agreeing changes nothing", Screen.SETUP, studio.screen)
        ui { studio.makeCaptions(); studio.agree() }
        assertEquals(Screen.KEY, studio.screen)
        a.photo("4-key")
        ui { studio.closeKeys() }
        assertEquals(Screen.SETUP, studio.screen)
        reset(studio)
    }

    /** A face is low in the picture for two seconds and high for two seconds. The captions go where it is not. */
    @Test fun keepsCaptionsOffFaces() {
        val a = open()
        val studio = a.studio
        reset(studio)
        // The portrait is a NASA photo in the public domain.
        val f = File(context.cacheDir, "face.mp4")
        tools.context.assets.open("face.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        ui {
            studio.openWith(Uri.fromFile(f), listOf(Caption(0, 1000, "අද උදේ ඉඳන්"), Caption(1000, 1900, "වෙච්ච video මං"), Caption(2200, 3000, "ලස්සන video එකක්"), Caption(3000, 3900, "අපි බලමු දැන්")), "Face")
            studio.restyle { it.copy(position = 0.72f) }
            studio.avoidFaces(true); studio.tab = Tab.TEXT
        }
        waitFor("the faces are found", 300) { studio.faceSearch == null }
        assertNull(studio.notice, studio.notice)
        val faces = studio.project!!.faces!!
        println("FACES ${faces.map { "${it.person}@${it.atMs} ${it.box}" }}")
        assertTrue("low, then high", faces.first().box.top > 0.5f && faces.last().box.bottom < 0.5f)
        fun covered(i: Int): Boolean {
            val cue = studio.cues[i]
            val info = studio.info!!
            val r = CaptionPainter(fonts).measure(cue, studio.project!!.style, info.width, info.height, cue.place ?: 0.72f)
            return faces.filter { it.atMs in cue.startMs..cue.endMs }.any { val b = it.box; r.intersects(b.left * info.width, b.top * info.height, b.right * info.width, b.bottom * info.height) }
        }
        ui { studio.followFaces(true) }
        waitFor("the captions moved") { studio.cues.first().place != null && studio.cues.indices.none(::covered) }
        println("PLACES ${studio.cues.map { it.place }}")
        a.photo("6-face-low")
        ui { studio.player.seekTo(3200) }
        a.photo("6-face-high")
        // With a trailer at the top, all captions share one place below it.
        ui { studio.followFaces(false); studio.close(app.sinhalacaptions.core.Box(0f, 0f, 1f, 0.32f)); studio.restyle { it.copy(position = 0.1f) } }
        fun top(i: Int) = studio.info!!.let { CaptionPainter(fonts).measure(studio.cues[i], studio.project!!.style, it.width, it.height, studio.cues[i].place ?: 0.1f).top / it.height }
        SystemClock.sleep(2000)
        waitFor("one place below the trailer") { studio.cues.all { it.place != null } && studio.cues.map { it.place }.toSet().size == 1 && studio.cues.indices.all { top(it) >= 0.319f } }
        println("STEADY ${studio.cues.map { it.place }}")
        ui { studio.player.pause() }
        a.photo("6-trailer")
        ui { studio.close(null); studio.restyle { it.copy(position = 0.72f) } }
        // A face that is left out may be covered again.
        ui { faces.map { it.person }.toSet().forEach(studio::toggleFace) }
        waitFor("the captions went back") { studio.cues.all { it.place == null } }
        a.photo("6-face-ignored")
        ui { studio.avoidFaces(false); studio.leave() }
    }

    @Test fun theClosedPartCanBeDragged() {
        val a = open()
        val studio = a.studio
        reset(studio)
        val f = File(context.cacheDir, "face.mp4")
        tools.context.assets.open("face.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        ui {
            studio.openWith(Uri.fromFile(f), listOf(Caption(0, 3900, "අද උදේ ඉඳන්")), "Trailer")
            studio.restyle { it.copy(position = 0.1f) }
            studio.tab = Tab.TEXT
            studio.close(app.sinhalacaptions.core.Box(0f, 0f, 1f, 0.32f))
        }
        waitFor("the captions left the trailer") { studio.cues.first().place != null }
        println("LEFT ${studio.cues.first().place}")
        SystemClock.sleep(4000)
        a.photo("6-closed")
        fun swipe(from: Int, to: Int) = android.os.ParcelFileDescriptor.AutoCloseInputStream(tools.uiAutomation.executeShellCommand("input swipe 360 $from 360 $to 1500")).use { println("SWIPE ${String(it.readBytes())}") }
        // Pulls the lower edge of the red part down.
        swipe(296, 400)
        SystemClock.sleep(3000)
        println("CLOSED ${studio.project!!.closed} position ${studio.project!!.style.position}")
        a.photo("6-closed-bigger")
        assertTrue("the red part is bigger", studio.project!!.closed!!.bottom > 0.4f)
        assertEquals("the caption itself was not dragged", 0.1f, studio.project!!.style.position)
        ui { studio.close(null); studio.leave() }
    }

    /** Opens the editor, then goes away and starts again as if Android had closed the app. */
    @Test fun comesBackToTheProject() {
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openWith(clip, lines, "Film review"); studio.showTikTokGuide(true); studio.tab = Tab.TEXT }
        a.photo("5-text")
        ui { studio.keepClear(true) }
        a.photo("5-clear")
        assertTrue("the fix is kept with the project", studio.project!!.style.clear)
        ui { studio.restyle { it.copy(position = 0.4f) } }
        val id = studio.project!!.id
        ui { a.moveTaskToBack(true) }
        waitFor("the work is saved") { prefs().getString("open", null) == id }
        assertNotNull("the project stays open in the background", studio.project)
        lateinit var fresh: Studio
        ui { studio.saveNow(); fresh = Studio(context.applicationContext as android.app.Application) }
        waitFor("a new start opens the same project") { fresh.project?.id == id && fresh.screen == Screen.EDITOR }
        assertEquals(0.4f, fresh.project!!.style.position)
        ui { fresh.player.release(); studio.showTikTokGuide(false); studio.leave() }
        assertNull(prefs().getString("open", null))
        ui { studio.delete(setOf(id)) }
        assertTrue(studio.projects.none { it.id == id })
        assertTrue("the video itself is not touched", File(clip.path!!).exists())
    }

    private fun videosInGallery() = context.contentResolver.query(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), null, null, null)!!.use { it.count }

    /** Stop has to work at once while Google has not answered, and during a wait. */
    @Test fun stopEndsTheWorkAtOnce() {
        val a = open()
        val studio = a.studio
        reset(studio)
        // Takes requests and never answers them. With [busy] set, it says that Google is busy.
        val asked = java.util.concurrent.atomic.AtomicInteger()
        var busy = false
        val kept = mutableListOf<java.net.Socket>()
        val server = java.net.ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching {
                val s = server.accept()
                asked.incrementAndGet()
                kept += s
                if (busy) s.getOutputStream().apply { write("HTTP/1.0 503 X\r\nContent-Length: 2\r\n\r\n{}".toByteArray()); flush(); s.shutdownOutput() }
            }
        }
        prefs().edit().putString("task", null).putBoolean("agreed", true).commit()
        ui { studio.keys = listOf("test"); studio.geminiUrl = "http://127.0.0.1:${server.localPort}"; studio.startNew(clip) }
        waitFor("the video opens") { studio.screen == Screen.SETUP }

        fun stopNow(what: String) {
            val from = SystemClock.elapsedRealtime()
            ui { studio.stopWork(); assertEquals(Screen.SETUP, studio.screen); assertNull(studio.busy) }
            println("$what stopped in ${SystemClock.elapsedRealtime() - from} ms")
            waitFor("the service stops: $what") { !service() }
            val before = asked.get()
            SystemClock.sleep(8_000)
            assertEquals("no more requests: $what", before, asked.get())
            assertEquals(Screen.SETUP, studio.screen)
            assertNull(studio.notice)
            assertNull("it must not go on when the app is opened again", prefs().getString("task", null))
        }
        ui { studio.makeCaptions() }
        waitFor("Google is asked", 200) { asked.get() >= 1 }
        stopNow("unanswered request")

        busy = true
        // Changing one's mind quickly must not upset Android's background service.
        repeat(6) { ui { studio.makeCaptions() }; ui { studio.stopWork() } }
        ui { studio.makeCaptions() }
        waitFor("the app waits to try again") { studio.waiting != null }
        stopNow("wait")

        // The captions exist already when emojis and sounds are asked for, so a stop goes back to them.
        ui { studio.leave(); studio.openWith(clip, lines); studio.useEmojis(true) }
        waitFor("emojis are asked for") { studio.waiting != null }
        assertEquals(app.sinhalacaptions.Stage.EXTRAS, studio.stage)
        ui { studio.stopWork(); assertEquals(Screen.EDITOR, studio.screen); assertEquals(6, studio.project!!.words.size) }
        a.photo("8-stopped")

        ui { studio.geminiUrl = app.sinhalacaptions.core.Gemini.GOOGLE }
        reset(studio)
    }

    @Test fun exportsAgainAfterAStop() {
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openWith(clip, lines); studio.export(null) }
        val videos = videosInGallery()
        SystemClock.sleep(4_000)
        ui {
            assertTrue(studio.export is Export.Running)
            val from = SystemClock.elapsedRealtime()
            studio.closeExport()
            println("export stopped in ${SystemClock.elapsedRealtime() - from} ms")
            assertNull(studio.export)
        }
        SystemClock.sleep(10_000)
        assertNull(studio.export)
        assertEquals("no video is saved after a stop", videos, videosInGallery())
        // The phone's encoder is free again.
        ui { studio.export(null) }
        waitFor("a new export finishes", 500) { println("export: ${studio.export}"); studio.export !is Export.Running }
        assertTrue("${studio.export}", studio.export is Export.Done)
        reset(studio)
    }

    /** Works on videos that were captioned before, and without a key. */
    @Test fun matchesTheWordsToTheVoice() {
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.openWith(clip, lines); studio.matchToVoice(); assertEquals(Screen.WORKING, studio.screen) }
        waitFor("the words are matched", 200) { studio.screen == Screen.EDITOR }
        assertEquals("The words now follow the voice.", studio.notice)
        assertEquals(Words.fromLines(lines).map { it.text }, studio.project!!.words.map { it.text })
        val first = studio.project!!.words[1].startMs
        ui { studio.shift(100); studio.tab = Tab.WORDS }
        assertEquals(first + 100, studio.project!!.words[1].startMs)
        a.photo("6-words")
        reset(studio)
    }

    /** Google is busy at first. The person leaves the app, and the captions are made anyway. */
    @Test fun waitsForGoogleAndMakesCaptionsInTheBackground() {
        fun answer(text: String) = org.json.JSONObject().put("candidates", org.json.JSONArray().put(org.json.JSONObject().put("content",
            org.json.JSONObject().put("parts", org.json.JSONArray().put(org.json.JSONObject().put("text", text)))))).toString()
        val replies = java.util.concurrent.ConcurrentLinkedQueue(listOf(
            200 to "{}", // The key is checked first.
            503 to "{}", 503 to "{}",
            200 to answer("""{"lines":[{"start":0.1,"end":1.6,"text":"මේ film එක පට්ට"}]}"""),
            200 to answer("""{"topic":"A film","words":["Film"]}"""),
            200 to answer("""{"lines":[{"id":0,"text":"මේ film එක පට්ට ලස්සනයි","doubts":[]}]}"""),
            200 to answer("""{"strong":[3],"emojis":[{"id":1,"emoji":"🎬"}],"sounds":[{"id":3,"sound":"tada"}]}"""),
            200 to answer("""{"subtitles":[{"from":0,"to":0,"text":"This film is great"}]}"""),
        ))
        val server = java.net.ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use { s ->
                    val input = java.io.DataInputStream(s.getInputStream())
                    var size = 0
                    while (true) {
                        @Suppress("DEPRECATION") val line = input.readLine().orEmpty()
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length", true)) size = line.substringAfter(':').trim().toInt()
                    }
                    input.readFully(ByteArray(size))
                    val (code, body) = replies.poll() ?: (400 to "{}")
                    s.getOutputStream().apply { write("HTTP/1.0 $code X\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body".toByteArray()); flush() }
                }
            }
        }
        val a = open()
        val studio = a.studio
        reset(studio)
        ui { studio.geminiUrl = "http://127.0.0.1:${server.localPort}"; studio.startNew(clip) }
        waitFor("the video opens") { studio.screen == Screen.SETUP }
        ui { studio.restyle { it.copy(english = true) }; studio.makeCaptions(); studio.agree() }
        assertEquals("the key is asked for first", Screen.KEY, studio.screen)
        // The work starts by itself once the key is accepted.
        ui { studio.saveKey("test-key") }
        waitFor("the app says that Google is busy", 200) { studio.stageNote.startsWith("Google is busy. Trying again by itself in") }
        a.photo("3-busy")
        ui { a.finishAndRemoveTask() }
        waitFor("the captions are made", 180) { studio.screen == Screen.EDITOR }
        assertEquals("මේ film එක පට්ට ලස්සනයි", studio.project!!.words.joinToString(" ") { it.text })
        assertEquals("A film", studio.project!!.topic)
        assertTrue("important word", studio.project!!.words[3].strong)
        assertEquals("🎬", studio.project!!.words[1].emoji)
        assertEquals("tada", studio.project!!.sounds.single().effect)
        waitFor("the English line is there") { studio.cues.all { it.english == "This film is great" } }
        // A corrected word is remembered, and a filler can be removed and put back.
        ui {
            studio.corrections.forEach(studio::forgetCorrection)
            studio.editCue(studio.cues.first(), studio.cues.first().text.replace("film", "Movie"))
            assertEquals(listOf("film" to "Movie"), studio.corrections.map { it.heard to it.right })
            studio.editCue(studio.cues.first(), studio.cues.first().text.replace("Movie", "film"))
            assertTrue("changed back, so nothing to remember", studio.corrections.isEmpty())
            studio.editCue(studio.cues.last(), studio.cues.last().text + " umm")
            assertEquals(1, studio.fillers)
            studio.removeFillers()
            assertEquals(0 to 1, studio.fillers to studio.fillersRemoved)
            studio.undoFillers()
            assertEquals(1, studio.fillers)
            studio.removeFillers()
        }
        assertTrue("sounds stay off until they are wanted", studio.project!!.heard.isEmpty())
        waitFor("the service stops") { !service() }
        ui { val id = studio.project!!.id; studio.geminiUrl = app.sinhalacaptions.core.Gemini.GOOGLE; studio.leave(); studio.delete(setOf(id)) }
    }

    /** Leaves the app during an export, and expects it to finish anyway. */
    @Test fun exportGoesOnInTheBackground() {
        val a = open()
        val studio = a.studio
        ui { studio.openWith(clip, lines); studio.export(720) }
        SystemClock.sleep(1_500)
        ui { a.finishAndRemoveTask() }
        waitFor("the service runs", 200) { service() }
        waitFor("the export finishes", 500) { studio.export !is Export.Running }
        val done = studio.export as Export.Done
        assertEquals(720, done.info.width)
        context.contentResolver.delete(done.video, null, null)
        waitFor("the service stops") { !service() }
        ui { studio.closeExport(); studio.leave() }
    }

    @Suppress("DEPRECATION") private fun service() = context.getSystemService(android.app.ActivityManager::class.java)
        .getRunningServices(20).any { it.service.className == WorkService::class.java.name && it.foreground }

    /** Android often keeps an app open for days, so coming back to it has to be enough to hear about an update. */
    @Test fun offersAnUpdateWhenThePersonComesBack() {
        val json = """{"versionCode":99,"versionName":"9.9","notes":"Test notes","apk":"new.apk","sha256":"00"}""".toByteArray()
        val server = java.net.ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching { server.accept().use { s ->
                s.getInputStream().bufferedReader().readLine()
                s.getOutputStream().apply { write("HTTP/1.0 200 OK\r\nContent-Length: ${json.size}\r\n\r\n".toByteArray()); write(json); flush() }
            } }
        }
        val a = open()
        val studio = a.studio
        reset(studio)
        SystemClock.sleep(5_000)
        ui { studio.closeUpdate(); studio.updateUrl = "http://127.0.0.1:${server.localPort}/latest.json"; studio.lookedAt = 0; a.moveTaskToBack(true) }
        SystemClock.sleep(3_000)
        assertNull(studio.update)
        context.startActivity(android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        waitFor("the update is offered") { studio.update is Update.Ready }
        ui { studio.closeUpdate() }
        assertEquals("the home screen still shows it after Later", "9.9", studio.newVersion?.name)
        a.photo("9-update")
        ui { studio.lookedAt = 0; studio.lookForUpdate(asked = false) }
        waitFor("it is looked for again") { studio.lookedAt != 0L }
        assertNull("the same version does not ask twice", studio.update)
    }

    /** Serves a newer version from this phone and checks that it is downloaded and handed to Android. */
    @Test fun downloadsAnUpdateAndHandsItToAndroid() {
        val apk = File(context.packageCodePath).readBytes()
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
        val json = """{"versionCode":99,"versionName":"9.9","notes":"Test notes","apk":"new.apk","sha256":"$sha"}""".toByteArray()
        val server = java.net.ServerSocket(0)
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use { s ->
                    val path = s.getInputStream().bufferedReader().readLine().orEmpty()
                    val body = if ("new.apk" in path) apk else json
                    s.getOutputStream().apply {
                        write("HTTP/1.0 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            }
        }
        val url = "http://127.0.0.1:${server.localPort}/latest.json"
        val release = app.sinhalacaptions.core.Updates.newer(url, BuildConfig.VERSION_CODE)!!
        assertEquals("9.9", release.name)
        val file = File(context.cacheDir, "update.apk")
        app.sinhalacaptions.core.Updates.download(release, file) {}
        assertEquals(apk.size.toLong(), file.length())
        val before = context.packageManager.packageInstaller.mySessions.size
        Installer.install(context, file)
        waitFor("Android asks about the update") { context.packageManager.packageInstaller.mySessions.size > before }
        context.packageManager.packageInstaller.mySessions.forEach {
            runCatching { context.packageManager.packageInstaller.abandonSession(it.sessionId) }
        }
    }
}
