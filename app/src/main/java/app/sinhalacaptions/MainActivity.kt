package app.sinhalacaptions

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.sinhalacaptions.core.Audio
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Gemini
import app.sinhalacaptions.core.Piece
import app.sinhalacaptions.core.Timing
import app.sinhalacaptions.core.Topic
import kotlin.math.min

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private lateinit var player: ExoPlayer
    private lateinit var preview: CaptionPreview
    private lateinit var playerView: PlayerView
    private lateinit var keyBox: EditText
    private lateinit var modelBox: Spinner
    private lateinit var hintBox: EditText
    private lateinit var topicBox: EditText
    private lateinit var wordsBox: EditText
    private lateinit var topicCard: LinearLayout
    private lateinit var linesCard: LinearLayout
    private lateinit var lineList: LinearLayout
    private lateinit var linesTitle: TextView
    private lateinit var status: TextView
    private lateinit var pickButton: Button
    private lateinit var listenButton: Button
    private lateinit var checkButton: Button
    private lateinit var exportButton: Button
    private lateinit var stopButton: Button

    private var video: Uri? = null
    private var info: VideoInfo? = null
    private var pcm: ShortArray? = null
    /** Captions grouped by the piece of sound they came from, so each piece can be checked again. */
    private var pieces: List<Pair<Piece, List<Caption>>> = emptyList()
    private var captions: MutableList<Caption> = mutableListOf()
    private var worker: Thread? = null
    private var exporter: VideoExporter? = null

    private val picker = registerForActivityResult(PickVisualMedia()) { uri -> uri?.let(::openVideo) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build()
        setContentView(buildScreen())
        val tick = object : Runnable {
            override fun run() {
                if (isDestroyed) return
                preview.show(captions, player.currentPosition)
                preview.postDelayed(this, 33)
            }
        }
        preview.post(tick)
        refresh()
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        worker?.interrupt()
        exporter?.cancel()
        player.release()
        super.onDestroy()
    }

    // ---- Steps ----

    internal fun openVideo(uri: Uri) = work("Opening the video…") {
        val read = VideoInfo.read(this, uri)
        runOnUiThread {
            video = uri
            info = read
            pcm = null
            pieces = emptyList()
            captions = mutableListOf()
            topicBox.setText("")
            wordsBox.setText("")
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            say("Video: ${read.width} × ${read.height}, ${read.durationMs / 1000} seconds." +
                if (read.hdr) " This is an HDR video. The export will use standard colours." else "")
        }
    }

    private fun listen() {
        val uri = video ?: return
        val gemini = gemini() ?: return
        val hint = hintBox.text.toString()
        work("Reading the sound…") {
            val sound = pcm ?: SpeechReader.read(this, uri)
            val parts = Audio.split(sound)
            val found = parts.mapIndexed { i, piece ->
                say("Listening to part ${i + 1} of ${parts.size}…")
                piece to Timing.place(gemini.listen(Audio.wav(sound, piece), hint), piece.offsetMs, piece.lengthMs)
            }
            val all = found.flatMap { it.second }
            if (all.isEmpty()) throw CaptionException("No speech was found in this video.")
            runOnUiThread { pcm = sound; pieces = found; setCaptions(all) }
            say("Finding the topic…")
            val topic = gemini.findTopic(all.joinToString("\n") { it.text }, hint)
            runOnUiThread {
                topicBox.setText(topic.summary)
                wordsBox.setText(topic.words.joinToString(", "))
            }
            say("First captions are ready. Look at the topic and word list, fix any names, then tap Check and fix.")
        }
    }

    private fun check() {
        val sound = pcm ?: return
        val gemini = gemini() ?: return
        val topic = Topic(
            topicBox.text.toString().trim(),
            wordsBox.text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() },
        )
        // Use the lines as they are now, so corrections made by hand are what gets checked.
        var next = 0
        val current = pieces.map { (piece, lines) -> piece to lines.map { captions[next++] } }
        work("Checking…") {
            val checked = current.mapIndexed { i, (piece, lines) ->
                say("Checking part ${i + 1} of ${current.size}…")
                piece to gemini.check(Audio.wav(sound, piece), lines, topic)
            }
            val all = checked.flatMap { it.second }
            runOnUiThread { pieces = checked; setCaptions(all) }
            val changed = all.count { it.text != it.heard }
            say("Checked. $changed of ${all.size} lines changed, and ${all.count { it.doubts.isNotEmpty() }} have words to look at. Fix anything that is wrong, then export.")
        }
    }

    private fun export(shortSide: Int? = null) {
        val uri = video ?: return
        val source = info ?: return
        player.pause()
        val started = System.currentTimeMillis()
        exporter = VideoExporter(
            this,
            onProgress = { say("Exporting… $it%. Keep the app open.") },
            onDone = { saved, result ->
                exporter = null
                refresh()
                val seconds = (System.currentTimeMillis() - started) / 1000
                say("Saved to your gallery in Movies / Sinhala Captions.\nOriginal: ${source.width} × ${source.height}. " +
                    "Export: ${result.width} × ${result.height}. It took $seconds seconds.")
                AlertDialog.Builder(this).setTitle("Your video is saved")
                    .setPositiveButton("Play") { _, _ ->
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(saved, "video/mp4")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure { say("The video is saved, but no app could open it from here. Look in your gallery.") }
                    }
                    .setNegativeButton("Close", null).show()
            },
            onError = { message ->
                exporter = null
                refresh()
                say("The export did not work. $message")
                if (shortSide == null) offerSmaller(source)
            },
        )
        refresh()
        say("Exporting…")
        runCatching { exporter?.start(uri, source, captions.toList(), shortSide) }.onFailure {
            exporter = null
            refresh()
            say("The export did not start. ${it.message}")
        }
    }

    private fun offerSmaller(source: VideoInfo) {
        val sizes = listOf(1080, 720).filter { it <= min(source.width, source.height) }
        if (sizes.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("This phone could not export at ${source.width} × ${source.height}")
            .setItems(sizes.map { "Try ${it}p instead" }.toTypedArray()) { _, i -> export(sizes[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- Helpers ----

    private fun gemini(): Gemini? {
        val key = keyBox.text.toString().trim()
        if (key.isEmpty()) {
            say("Paste your free Gemini key first.")
            keyBox.requestFocus()
            return null
        }
        prefs.edit().putString("key", key).putInt("model", modelBox.selectedItemPosition).apply()
        return Gemini(key, MODELS[modelBox.selectedItemPosition].first, onWait = ::say)
    }

    private fun work(first: String, job: () -> Unit) {
        if (worker != null || exporter != null) return
        say(first)
        worker = Thread {
            val problem = try {
                job()
                null
            } catch (e: InterruptedException) {
                "Stopped."
            } catch (e: CaptionException) {
                e.message
            } catch (e: Exception) {
                "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                worker = null
                if (isDestroyed) return@runOnUiThread
                if (problem != null) say(problem)
                refresh()
            }
        }.also { it.start() }
        refresh()
    }

    private fun stop() {
        worker?.let { it.interrupt(); say("Stopping…") }
        exporter?.let { it.cancel(); exporter = null; say("Export stopped."); refresh() }
    }

    private fun say(text: String?) = runOnUiThread { status.text = text }

    private fun refresh() {
        val busy = worker != null || exporter != null
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pickButton.isEnabled = !busy
        listenButton.isEnabled = !busy && video != null
        checkButton.isEnabled = !busy && captions.isNotEmpty()
        exportButton.isEnabled = !busy && captions.isNotEmpty()
        stopButton.visibility = if (busy) View.VISIBLE else View.GONE
        playerView.visibility = if (video != null) View.VISIBLE else View.GONE
        topicCard.visibility = if (captions.isNotEmpty()) View.VISIBLE else View.GONE
        linesCard.visibility = if (captions.isNotEmpty()) View.VISIBLE else View.GONE
        for (i in 0 until lineList.childCount) lineList.getChildAt(i).findViewWithTag<View>("text").isEnabled = !busy
    }

    internal fun setCaptions(all: List<Caption>) {
        captions = all.toMutableList()
        linesTitle.text = "3. Captions (${all.size} lines)"
        lineList.removeAllViews()
        all.forEachIndexed { i, _ -> lineList.addView(lineRow(i)) }
        refresh()
    }

    private fun lineRow(index: Int): View {
        val line = captions[index]
        val row = column().apply { setPadding(0, dp(10), 0, dp(4)) }
        val time = "%d:%04.1f".format(line.startMs / 60_000, line.startMs % 60_000 / 1000.0)
        row.addView(label("▶  $time").apply {
            setPadding(0, dp(8), dp(24), dp(8))
            setTextColor(TEAL)
            contentDescription = "Play from $time"
            setOnClickListener { player.seekTo(captions[index].startMs); player.play() }
        })
        row.addView(input("Caption", lines = 1).apply {
            tag = "text"
            setText(line.text)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { captions[index] = captions[index].copy(text = s.toString()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            })
        })
        if (line.text != line.heard) row.addView(label("Before the check: ${line.heard}"))
        if (line.doubts.isNotEmpty()) row.addView(label("Not sure about: ${line.doubts.joinToString(", ")}").apply { setTextColor(AMBER) })
        return row
    }

    // ---- Screen ----

    private fun buildScreen(): View {
        val page = column().apply { setPadding(dp(16), dp(12), dp(16), dp(32)) }
        page.addView(title("Sinhala Captions", 24f))
        page.addView(label("Test version. It checks accuracy, timing and video quality on your phone."))

        val setup = card(page, "1. Key and video")
        keyBox = input("Paste your free Gemini key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.DEFAULT
            setText(prefs.getString("key", ""))
        }
        setup.addView(keyBox)
        setup.addView(label("The key is saved only in this app and sent only to Google. On the free tier, Google may use your audio to improve its products."))
        modelBox = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, MODELS.map { it.second })
            setSelection(prefs.getInt("model", 0).coerceIn(MODELS.indices))
            contentDescription = "Gemini model"
        }
        setup.addView(modelBox, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
        pickButton = button("Choose a video", false) { picker.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
        setup.addView(pickButton, wide())

        preview = CaptionPreview(this)
        playerView = PlayerView(this).apply {
            player = this@MainActivity.player
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShowNextButton(false)
            setShowPreviousButton(false)
            // Inside the content frame, the preview always has the same shape as the video.
            findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                .addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setup.addView(playerView, LinearLayout.LayoutParams(MATCH_PARENT, dp(360)).apply { topMargin = dp(12) })

        hintBox = input("Topic, names or special words (optional)", lines = 2)
        setup.addView(hintBox)
        listenButton = button("Make captions", true) { listen() }
        setup.addView(listenButton, wide())

        topicCard = card(page, "2. Topic check")
        topicCard.addView(label("What the video is about"))
        topicBox = input("Topic", lines = 2)
        topicCard.addView(topicBox)
        topicCard.addView(label("Names and words, separated by commas"))
        wordsBox = input("Names and words", lines = 3)
        topicCard.addView(wordsBox)
        checkButton = button("Check and fix", true) { check() }
        topicCard.addView(checkButton, wide())

        linesCard = card(page, "3. Captions")
        linesTitle = linesCard.getChildAt(0) as TextView
        exportButton = button("Export at original quality", true) { export() }
        linesCard.addView(exportButton, wide())
        lineList = column()
        linesCard.addView(lineList)

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(Color.WHITE)
            elevation = dp(8).toFloat()
        }
        status = label("Paste your key and choose a short video to begin.").apply { setTextColor(INK); setTextIsSelectable(true) }
        bar.addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        stopButton = button("Stop", false) { stop() }
        bar.addView(stopButton)

        return column().apply {
            addView(ScrollView(context).apply { addView(page) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, insets ->
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                    v.setPadding(i.left, i.top, i.right, i.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun wide() = LinearLayout.LayoutParams(MATCH_PARENT, dp(52)).apply { topMargin = dp(10) }

    private fun box(fill: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(12).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun card(page: LinearLayout, heading: String): LinearLayout = column().apply {
        background = box(Color.WHITE, LINE)
        setPadding(dp(16), dp(14), dp(16), dp(16))
        addView(title(heading, 18f))
        page.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
    }

    private fun title(value: String, sp: Float) = TextView(this).apply {
        text = value; textSize = sp; setTextColor(INK); typeface = Typeface.DEFAULT_BOLD
    }

    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 14f; setTextColor(MUTED); setPadding(0, dp(6), 0, dp(2))
    }

    private fun input(hintText: String, lines: Int = 1) = EditText(this).apply {
        hint = hintText
        textSize = 16f
        setTextColor(INK)
        background = box(Color.WHITE, Color.rgb(148, 163, 158))
        setPadding(dp(12), dp(12), dp(12), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        minLines = lines
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private fun button(value: String, main: Boolean, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 16f
        stateListAnimator = null
        val on = android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            if (main) intArrayOf(Color.rgb(222, 228, 225), TEAL) else intArrayOf(Color.rgb(240, 243, 241), Color.rgb(222, 240, 236)),
        )
        background = box(Color.WHITE).apply { color = on }
        setTextColor(android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Color.rgb(100, 112, 107), if (main) Color.WHITE else TEAL),
        ))
        setOnClickListener { action() }
    }

    companion object {
        /** Models with a free tier. Each has its own free limit, so switching helps when one runs out. */
        val MODELS = listOf(
            "gemini-3.8-flash" to "Gemini 3.8 Flash (best first choice)",
            "gemini-3.6-flash" to "Gemini 3.6 Flash",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Flash-Lite (faster)",
        )
        private val INK = Color.rgb(24, 38, 34)
        private val MUTED = Color.rgb(84, 99, 93)
        private val LINE = Color.rgb(222, 228, 225)
        private val TEAL = Color.rgb(15, 118, 110)
        private val AMBER = Color.rgb(154, 82, 0)
    }
}
