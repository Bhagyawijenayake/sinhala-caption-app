package app.sinhalacaptions

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.sinhalacaptions.core.Audio
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Draft
import app.sinhalacaptions.core.Gemini
import app.sinhalacaptions.core.Piece
import app.sinhalacaptions.core.Release
import app.sinhalacaptions.core.Timing
import app.sinhalacaptions.core.Topic
import app.sinhalacaptions.core.Updates
import java.io.File
import kotlin.math.min

/** The steps, in order. Only one is shown at a time. */
enum class Step { KEY, VIDEO, WORDS, EDIT }

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val draftFile by lazy { File(filesDir, "draft.json") }
    private val look by lazy { Look(this) }
    private lateinit var player: ExoPlayer
    private lateinit var preview: CaptionPreview
    private lateinit var playerView: PlayerView
    private lateinit var pages: Map<Step, View>
    private lateinit var scroll: ScrollView
    private lateinit var backLink: TextView
    private lateinit var keyBox: EditText
    private lateinit var hintBox: EditText
    private lateinit var topicBox: EditText
    private lateinit var wordsBox: EditText
    private lateinit var lineList: LinearLayout
    private lateinit var editNote: TextView
    private lateinit var pickButton: Button
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var stopButton: Button
    private lateinit var skipButton: Button
    private lateinit var mainButton: Button

    private var step = Step.VIDEO
    private var typing = false
    private var video: Uri? = null
    private var info: VideoInfo? = null
    private var pcm: ShortArray? = null
    private var pieces: List<Piece> = emptyList()
    /** How many captions belong to each piece, so each piece can be checked against its own sound. */
    private var counts: List<Int> = emptyList()
    private var captions: MutableList<Caption> = mutableListOf()
    private var worker: Thread? = null
    private var exporter: VideoExporter? = null
    private var waitingUpdate: File? = null
    internal val hasVideo get() = video != null

    private val picker = registerForActivityResult(PickVisualMedia()) { uri -> uri?.let(::openVideo) }
    private val installPermission = registerForActivityResult(StartActivityForResult()) {
        val file = waitingUpdate
        if (file != null && packageManager.canRequestPackageInstalls()) install(file)
        else say("The update needs that permission. You can try again from Settings.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build()
        setContentView(buildScreen())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!goBack()) finish() }
        })
        val tick = object : Runnable {
            override fun run() {
                if (isDestroyed) return
                preview.show(captions, player.currentPosition)
                preview.postDelayed(this, 33)
            }
        }
        preview.post(tick)
        restore()
        if (key().isEmpty()) show(Step.KEY)
        checkForUpdate(asked = false)
    }

    override fun onStop() {
        super.onStop()
        player.pause()
        save()
    }

    override fun onDestroy() {
        worker?.interrupt()
        exporter?.cancel()
        player.release()
        super.onDestroy()
    }

    // ---- Key ----

    private fun key() = prefs.getString("key", "").orEmpty()

    private fun pasteKey() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return say("Nothing is copied yet. Copy your key on Google's page first.")
        keyBox.setText(text)
        saveKey()
    }

    private fun saveKey() {
        val key = keyBox.text.toString().trim()
        if (key.isEmpty()) return say("Paste your key first.")
        if (key.any { it.isWhitespace() || it.code > 126 }) return say("That does not look like a key. Copy only the key and paste it again.")
        work("Checking your key with Google…") {
            Gemini(key, model()).checkKey()
            runOnUiThread {
                prefs.edit().putString("key", key).apply()
                show(if (captions.isEmpty()) Step.VIDEO else Step.EDIT)
                say("Your key works. Now choose a video.".takeIf { video == null } ?: "Your key works.")
            }
        }
    }

    // ---- Captions ----

    private fun model() = MODELS[prefs.getInt("model", 0).coerceIn(MODELS.indices)].first
    private fun gemini() = Gemini(key(), model(), onWait = ::say)

    internal fun openVideo(uri: Uri) = work("Opening the video…") {
        val read = VideoInfo.read(this, uri)
        // Keeps access to this video after the app is closed, so the work can be continued later.
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runOnUiThread {
            pcm = null
            pieces = emptyList()
            counts = emptyList()
            setCaptions(emptyList())
            topicBox.setText("")
            wordsBox.setText("")
            play(uri, read)
            say(if (read.hdr) "This is an HDR video. The export will use standard colours." else "")
        }
    }

    private fun play(uri: Uri, read: VideoInfo) {
        video = uri
        info = read
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        refresh()
    }

    private fun makeCaptions() {
        val uri = video ?: return
        val gemini = gemini()
        val hint = hintBox.text.toString()
        player.pause()
        work("Reading the sound…") {
            val sound = pcm ?: SpeechReader.read(this, uri)
            val parts = Audio.split(sound)
            val found = parts.mapIndexed { i, piece ->
                say("Listening to the speech… part ${i + 1} of ${parts.size}")
                Timing.place(gemini.listen(Audio.wav(sound, piece), hint), piece.offsetMs, piece.lengthMs)
            }
            val all = found.flatten()
            if (all.isEmpty()) throw CaptionException("No speech was found in this video.")
            runOnUiThread { pcm = sound; pieces = parts; counts = found.map { it.size }; setCaptions(all) }
            say("Finding the topic…")
            val topic = gemini.findTopic(all.joinToString("\n") { it.text }, hint)
            runOnUiThread {
                topicBox.setText(topic.summary)
                wordsBox.setText(topic.words.joinToString(", "))
                show(Step.WORDS)
                say("")
            }
        }
    }

    private fun check() {
        val uri = video ?: return
        val gemini = gemini()
        val topic = Topic(
            topicBox.text.toString().trim(),
            wordsBox.text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() },
        )
        // Use the lines as they are now, so corrections made by hand are what gets checked.
        var next = 0
        val current = counts.map { n -> captions.subList(next, next + n).toList().also { next += n } }
        player.pause()
        work("Checking the words…") {
            val sound = pcm ?: SpeechReader.read(this, uri)
            val all = current.flatMapIndexed { i, lines ->
                say("Checking the words… part ${i + 1} of ${current.size}")
                gemini.check(Audio.wav(sound, pieces[i]), lines, topic)
            }
            runOnUiThread { pcm = sound; setCaptions(all); show(Step.EDIT); say("") }
        }
    }

    private fun export(shortSide: Int? = null) {
        val uri = video ?: return
        val source = info ?: return
        player.pause()
        exporter = VideoExporter(
            this,
            onProgress = { say("Making your video… $it%\nKeep the app open."); progress.isIndeterminate = false; progress.progress = it },
            onDone = { saved, result ->
                exporter = null
                refresh()
                say("Saved in your gallery, in Movies / Sinhala Captions.")
                AlertDialog.Builder(this).setTitle("Your video is ready")
                    .setMessage("It is in your gallery at ${result.width} × ${result.height}. Your original was ${source.width} × ${source.height}.")
                    .setPositiveButton("Share") { _, _ ->
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4")
                            .putExtra(Intent.EXTRA_STREAM, saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                    }
                    .setNeutralButton("Play") { _, _ ->
                        openPage(Intent(Intent.ACTION_VIEW).setDataAndType(saved, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                    .setNegativeButton("Close", null).show()
            },
            onError = { message ->
                exporter = null
                refresh()
                say("The video could not be made. $message")
                if (shortSide == null) offerSmaller(source)
            },
        )
        refresh()
        say("Making your video…")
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

    // ---- Updates ----

    /** Runs quietly when the app opens. Problems are only mentioned when the person [asked]. */
    internal fun checkForUpdate(asked: Boolean) {
        if (asked) say("Looking for a new version…")
        Thread {
            val result = runCatching { Updates.newer(BuildConfig.UPDATE_URL, BuildConfig.VERSION_CODE) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                when {
                    release != null -> { if (asked) say(""); offerUpdate(release) }
                    asked -> say(result.exceptionOrNull()?.let { it.message ?: "The update check did not work." }
                        ?: "You have the newest version (${BuildConfig.VERSION_NAME}).")
                }
            }
        }.start()
    }

    private fun offerUpdate(release: Release) {
        AlertDialog.Builder(this).setTitle("Version ${release.name} is ready")
            .setMessage((release.notes + "\n\nYour captions stay saved.").trim())
            .setPositiveButton("Update") { _, _ -> download(release) }
            .setNegativeButton("Later", null).show()
    }

    internal fun download(release: Release) = work("Downloading the update…") {
        val file = File(cacheDir, "update.apk")
        Updates.download(release, file) { say("Downloading the update… $it%") }
        runOnUiThread { say(""); install(file) }
    }

    private fun install(file: File) {
        waitingUpdate = file
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this).setTitle("Allow updates once")
                .setMessage("Android will open a settings page. Turn on \"Allow from this source\", then come back.")
                .setPositiveButton("Open settings") { _, _ ->
                    installPermission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Later", null).show()
            return
        }
        save()
        work("Starting the update…") {
            Installer.install(this, file)
            say("Tap Update when Android asks. Then open the app again.")
        }
    }

    private fun openSettings() {
        val model = MODELS[prefs.getInt("model", 0).coerceIn(MODELS.indices)].second
        val items = arrayOf("Change my Gemini key", "Gemini model: $model", "Look for a new version")
        AlertDialog.Builder(this).setTitle("Settings · version ${BuildConfig.VERSION_NAME}").setItems(items) { _, i ->
            when (i) {
                0 -> show(Step.KEY)
                1 -> AlertDialog.Builder(this).setTitle("Gemini model")
                    .setSingleChoiceItems(MODELS.map { it.second }.toTypedArray(), prefs.getInt("model", 0)) { d, m ->
                        prefs.edit().putInt("model", m).apply()
                        d.dismiss()
                    }.show()
                2 -> checkForUpdate(asked = true)
            }
        }.setNegativeButton("Close", null).show()
    }

    // ---- Saved work ----

    internal fun save() {
        val uri = video ?: return
        val draft = Draft(uri.toString(), hintBox.text.toString(), topicBox.text.toString(), wordsBox.text.toString(),
            pieces, counts, captions.toList())
        runCatching { draftFile.writeText(draft.toJson()) }
    }

    private fun restore() {
        val draft = runCatching { Draft.fromJson(draftFile.readText()) }.getOrNull() ?: return
        val uri = Uri.parse(draft.video)
        work("Opening your last video…") {
            val read = runCatching { VideoInfo.read(this, uri) }.getOrNull()
            if (read == null) {
                draftFile.delete()
                throw CaptionException("Your last video is no longer on this phone. Choose another one.")
            }
            runOnUiThread {
                pieces = draft.pieces
                counts = draft.counts
                hintBox.setText(draft.hint)
                topicBox.setText(draft.topic)
                wordsBox.setText(draft.words)
                setCaptions(draft.captions)
                play(uri, read)
                if (step != Step.KEY && captions.isNotEmpty()) show(Step.EDIT)
                say("")
            }
        }
    }

    // ---- Running work ----

    private fun busy() = worker != null || exporter != null

    private fun work(first: String, job: () -> Unit) {
        if (exporter != null) return
        val before = worker
        val thread = Thread {
            val problem = try {
                before?.join()
                job()
                null
            } catch (e: InterruptedException) {
                "Stopped."
            } catch (e: CaptionException) {
                e.message
            } catch (e: Exception) {
                "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            }
            val self = Thread.currentThread()
            runOnUiThread { finished(self, problem) }
        }
        worker = thread
        say(first)
        refresh()
        thread.start()
    }

    private fun finished(thread: Thread, problem: String?) {
        // A newer job may already have started, such as the install that follows a download.
        if (isDestroyed || worker !== thread) return
        worker = null
        if (problem != null) say(problem)
        refresh()
    }

    private fun stop() {
        worker?.let { say("Stopping…"); it.interrupt() }
        exporter?.let { it.cancel(); exporter = null; say("Stopped."); refresh() }
    }

    private fun say(text: String?) = runOnUiThread {
        status.text = text
        status.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    // ---- Screen ----

    internal fun show(next: Step) {
        step = next
        if (next == Step.KEY) keyBox.setText(key())
        say("")
        refresh()
        scroll.scrollTo(0, 0)
    }

    private fun goBack(): Boolean {
        if (busy()) return true
        when (step) {
            Step.KEY -> if (key().isEmpty()) return false else show(if (captions.isEmpty()) Step.VIDEO else Step.EDIT)
            Step.VIDEO -> return false
            Step.WORDS -> show(Step.VIDEO)
            Step.EDIT -> show(Step.WORDS)
        }
        return true
    }

    private fun refresh() {
        val busy = busy()
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pages.forEach { (s, page) -> page.visibility = if (s == step) View.VISIBLE else View.GONE }
        backLink.visibility = if (step == Step.VIDEO || step == Step.KEY && key().isEmpty()) View.GONE else View.VISIBLE
        // The video makes room for the keyboard while the person is typing.
        playerView.visibility = if (step != Step.KEY && video != null && !typing) View.VISIBLE else View.GONE
        pickButton.text = if (video == null) "Choose a video" else "Choose another video"
        pickButton.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        if (exporter == null) progress.isIndeterminate = true
        stopButton.visibility = if (busy) View.VISIBLE else View.GONE
        skipButton.visibility = if (step == Step.WORDS && !busy) View.VISIBLE else View.GONE
        mainButton.visibility = if (busy || step == Step.VIDEO && video == null) View.GONE else View.VISIBLE
        mainButton.text = when (step) {
            Step.KEY -> "Check my key"
            Step.VIDEO -> if (captions.isEmpty()) "Make captions" else "Make captions again"
            Step.WORDS -> "Check and fix the captions"
            Step.EDIT -> "Export video"
        }
        for (box in listOf(keyBox, hintBox, topicBox, wordsBox)) box.isEnabled = !busy
        for (i in 0 until lineList.childCount) lineList.getChildAt(i).findViewWithTag<View>("text").isEnabled = !busy
    }

    private fun mainAction() {
        when (step) {
            Step.KEY -> saveKey()
            Step.VIDEO -> if (captions.isEmpty()) makeCaptions() else AlertDialog.Builder(this)
                .setTitle("Make new captions?").setMessage("This replaces the captions you have now, with your corrections.")
                .setPositiveButton("Replace") { _, _ -> makeCaptions() }.setNegativeButton("Keep mine") { _, _ -> show(Step.EDIT) }.show()
            Step.WORDS -> check()
            Step.EDIT -> export()
        }
    }

    internal fun setCaptions(all: List<Caption>) {
        captions = all.toMutableList()
        val unsure = all.count { it.doubts.isNotEmpty() }
        editNote.text = "Tap a time to hear that line, and tap the words to change them." +
            if (unsure > 0) "\n$unsure of ${all.size} lines have words to look at, shown in orange." else ""
        lineList.removeAllViews()
        all.indices.forEach { lineList.addView(lineRow(it)) }
        refresh()
    }

    private fun lineRow(index: Int): View {
        val line = captions[index]
        val row = look.column().apply { setPadding(0, look.dp(8), 0, 0) }
        val time = "%d:%04.1f".format(line.startMs / 60_000, line.startMs % 60_000 / 1000.0)
        row.addView(look.link("▶  $time") { player.seekTo(captions[index].startMs); player.play() }
            .apply { contentDescription = "Play from $time" })
        row.addView(look.input("Caption").apply {
            tag = "text"
            setText(line.text)
            (layoutParams as LinearLayout.LayoutParams).topMargin = 0
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { captions[index] = captions[index].copy(text = s.toString()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            })
        })
        if (line.doubts.isNotEmpty()) row.addView(look.text("Not sure about: ${line.doubts.joinToString(", ")}", look.amber, 15f))
        if (line.text != line.heard) row.addView(look.text("Before the check: ${line.heard}", size = 14f))
        return row
    }

    private fun openPage(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { say("No app on this phone could open that.") }
    }

    private fun openWeb(url: String) = openPage(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun keyPage() = look.column().apply {
        addView(look.title("Connect your free Gemini key"))
        addView(look.text("Gemini is Google's AI. It listens to your video and writes the captions. You only do this once."))
        addView(look.text("1.  Open Google's key page and sign in with your Google account.", look.ink, 17f).apply { setPadding(0, look.dp(20), 0, 0) })
        addView(look.button("Open Google's key page", true) { openWeb("https://aistudio.google.com/apikey") }, look.wide())
        addView(look.text("2.  Copy the key shown there. If there is none, tap Create API key first.", look.ink, 17f).apply { setPadding(0, look.dp(20), 0, 0) })
        addView(look.text("3.  Come back to this app and paste it.", look.ink, 17f).apply { setPadding(0, look.dp(20), 0, 0) })
        addView(look.button("Paste my key", true) { pasteKey() }, look.wide())
        keyBox = look.input("Your key appears here").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.DEFAULT
        }
        addView(keyBox)
        addView(look.text("The key is saved only on this phone and sent only to Google. Don't share it with anyone. On the free tier, Google may use the sound of your videos to improve its products.", size = 14f))
        addView(look.link("Need help? Open Google's guide to keys") { openWeb("https://ai.google.dev/gemini-api/docs/api-key") })
    }

    private fun videoPage() = look.column().apply {
        addView(look.title("1. Choose a video"))
        addView(look.text("Pick a video where someone speaks Sinhala, up to 15 minutes long."))
        pickButton = look.button("Choose a video", false) { picker.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
        addView(pickButton, look.wide())
        addView(look.text("What is it about? (optional)", look.ink).apply { setPadding(0, look.dp(18), 0, 0) })
        hintBox = look.input("For example: a review of a Sinhala film, with the actors' names", lines = 2)
        addView(hintBox)
    }

    private fun wordsPage() = look.column().apply {
        addView(look.title("2. Check the names"))
        addView(look.text("Fix names here first. The app uses them to correct the captions."))
        addView(look.text("What the video is about", look.ink).apply { setPadding(0, look.dp(16), 0, 0) })
        topicBox = look.input("Topic", lines = 2)
        addView(topicBox)
        addView(look.text("Names and special words, with commas between them", look.ink).apply { setPadding(0, look.dp(16), 0, 0) })
        wordsBox = look.input("Names and words", lines = 3)
        addView(wordsBox)
    }

    private fun editPage() = look.column().apply {
        addView(look.title("3. Fix and export"))
        editNote = look.text("")
        addView(editNote)
        lineList = look.column()
        addView(lineList)
    }

    private fun buildScreen(): View {
        val top = look.row().apply {
            setPadding(look.dp(16), 0, look.dp(16), 0)
            backLink = look.link("‹ Back") { goBack() }
            addView(backLink, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = look.dp(16) })
            addView(look.text("Sinhala Captions", look.ink, 17f).apply { setPadding(0, 0, 0, 0); typeface = Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(look.link("Settings") { if (!busy()) openSettings() })
        }

        preview = CaptionPreview(this)
        playerView = PlayerView(this).apply {
            player = this@MainActivity.player
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerAutoShow = false
            // Inside the content frame, the preview always has the same shape as the video.
            findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                .addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        pages = linkedMapOf(Step.KEY to keyPage(), Step.VIDEO to videoPage(), Step.WORDS to wordsPage(), Step.EDIT to editPage())
        val page = look.column().apply { setPadding(look.dp(16), look.dp(16), look.dp(16), look.dp(24)) }
        pages.values.forEach { page.addView(it) }
        scroll = ScrollView(this).apply { addView(page) }

        val bottom = look.column().apply {
            setPadding(look.dp(16), look.dp(10), look.dp(16), look.dp(10))
            setBackgroundColor(Color.WHITE)
            elevation = look.dp(8).toFloat()
            val line = look.row()
            status = look.text("", look.ink, 15f).apply { setPadding(0, 0, look.dp(12), 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            line.addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            stopButton = look.button("Stop", false) { stop() }
            line.addView(stopButton)
            addView(line)
            progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
            addView(progress)
            mainButton = look.button("", true) { mainAction() }
            addView(mainButton, look.wide(8))
            skipButton = look.button("Skip this and edit myself", false) { show(Step.EDIT) }
            addView(skipButton, look.wide(8, 48))
        }

        return look.column().apply {
            addView(top)
            addView(playerView, LinearLayout.LayoutParams(MATCH_PARENT, look.dp(250)))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bottom)
            setOnApplyWindowInsetsListener { v, insets ->
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                    v.setPadding(i.left, i.top, i.right, i.bottom)
                    val open = insets.isVisible(WindowInsets.Type.ime())
                    if (open != typing) { typing = open; v.post { refresh() } }
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
    }

    companion object {
        /** Models with a free tier. Each has its own free limit, so switching helps when one runs out. */
        val MODELS = listOf(
            "gemini-3.8-flash" to "3.8 Flash (best first choice)",
            "gemini-3.6-flash" to "3.6 Flash",
            "gemini-3.5-flash-lite" to "3.5 Flash-Lite (faster)",
        )
    }
}
