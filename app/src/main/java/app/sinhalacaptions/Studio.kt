package app.sinhalacaptions

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.sinhalacaptions.core.Audio
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Draft
import app.sinhalacaptions.core.Gemini
import app.sinhalacaptions.core.Piece
import app.sinhalacaptions.core.Project
import app.sinhalacaptions.core.Release
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Timing
import app.sinhalacaptions.core.Topic
import app.sinhalacaptions.core.Updates
import app.sinhalacaptions.core.Words
import app.sinhalacaptions.ui.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class Screen { KEY, HOME, SETUP, WORKING, NAMES, EDITOR }

/** The part of the work that Gemini is doing, for the progress screen. */
enum class Stage { SOUND, LISTEN, TOPIC, CHECK }

sealed interface Export {
    data class Running(val percent: Int) : Export
    data class Done(val video: Uri, val info: VideoInfo) : Export
    data class Failed(val reason: String) : Export
}

sealed interface Update {
    data class Ready(val release: Release) : Update
    data class Downloading(val percent: Int) : Update
    data class Install(val file: File) : Update
}

/** Everything the app knows and does. The screens only show this and call it. */
@OptIn(UnstableApi::class)
class Studio(app: Application) {
    private val context: Context = app
    private val scope = MainScope()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val folder = File(app.filesDir, "projects").apply { mkdirs() }
    val fonts = Fonts(app)
    val player: ExoPlayer = ExoPlayer.Builder(app).build()

    var screen by mutableStateOf(Screen.HOME)
        internal set
    /** The open part of the editor. */
    var tab by mutableStateOf(Tab.STYLE)
    var notice by mutableStateOf<String?>(null)
    var projects by mutableStateOf(emptyList<Project>())
        private set
    var project by mutableStateOf<Project?>(null)
        private set
    var info by mutableStateOf<VideoInfo?>(null)
        private set
    /** Goes up when a project picture has been made, so the list shows it. */
    var pictures by mutableIntStateOf(0)
        private set
    val cues by derivedStateOf { project?.let { Words.group(it.words, it.style.wordsPerCue) }.orEmpty() }

    var stage by mutableStateOf(Stage.SOUND)
        private set
    var stageNote by mutableStateOf("")
        private set
    var checkingKey by mutableStateOf(false)
        private set
    var export by mutableStateOf<Export?>(null)
        private set
    var update by mutableStateOf<Update?>(null)
        private set
    var fontList by mutableStateOf(fonts.all())
        private set

    var key by mutableStateOf(prefs.getString("key", "").orEmpty())
        private set
    var model by mutableIntStateOf(prefs.getInt("model", 0).coerceIn(MODELS.indices))
        private set
    var tikTokGuide by mutableStateOf(prefs.getBoolean("tiktok", false))
        private set
    var singlish by mutableStateOf(prefs.getBoolean("singlish", false))
        private set

    private var job: Job? = null
    private var saving: Job? = null
    private var exporter: VideoExporter? = null
    private var sound: Pair<String, ShortArray>? = null

    init {
        if (key.isEmpty()) screen = Screen.KEY
        player.repeatMode = Player.REPEAT_MODE_OFF
        moveOldDraft()
        loadProjects()
        comeBack()
    }

    // ---- In the background ----

    /** What is being worked on right now, or null. */
    val busy: Busy? by derivedStateOf {
        val exporting = export as? Export.Running
        when {
            exporting != null -> Busy("Making your video, ${exporting.percent}%", exporting.percent)
            screen == Screen.WORKING -> Busy(stageNote.ifEmpty { "Making your captions" }, null)
            else -> null
        }
    }
    private var visible = false

    fun onShown() {
        visible = true
        Notices.clear(context)
        if (project != null && player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    /** Gives the video decoder back to the phone, so other apps and the export can use it. */
    fun onHidden() {
        visible = false
        player.pause()
        player.stop()
        saveNow()
    }

    private fun tell(text: String) { if (!visible) Notices.finished(context, text) }

    /** Remembers unfinished work, so that it can go on if Android closes the app. */
    private fun remember(task: String?) = prefs.edit().putString("task", task).apply()

    /** Opens the project that was open when Android closed the app, and continues what was running. */
    private fun comeBack() {
        val p = projects.find { it.id == prefs.getString("open", null) } ?: return
        val names = prefs.getBoolean("naming", false)
        val task = prefs.getString("task", null)
        val again = prefs.getInt("again", 0)
        remember(null)
        if (key.isEmpty()) return
        open(p) {
            if (names && p.words.isNotEmpty()) screen = Screen.NAMES
            // Twice is enough. Work that keeps closing the app would otherwise lock the person out.
            if (task == null || again >= 2) return@open prefs.edit().putInt("again", 0).apply()
            prefs.edit().putInt("again", again + 1).apply()
            when {
                task == "make" -> makeCaptions()
                task == "check" -> checkCaptions()
                task.startsWith("export") -> export(task.substringAfter(' ').toIntOrNull())
            }
        }
    }

    // ---- Settings ----

    fun saveKey(text: String) {
        val typed = text.trim()
        if (typed.isEmpty()) { notice = "Paste your key first."; return }
        if (typed.any { it.isWhitespace() || it.code > 126 }) { notice = "That does not look like a key. Copy only the key and paste it again."; return }
        if (checkingKey) return
        checkingKey = true
        scope.launch {
            try {
                runInterruptible(Dispatchers.IO) { Gemini(typed, MODELS[model].first).checkKey() }
                prefs.edit().putString("key", typed).apply()
                key = typed
                notice = "Your key works."
                screen = Screen.HOME
            } catch (e: CaptionException) {
                notice = e.message
            } finally {
                checkingKey = false
            }
        }
    }

    fun chooseModel(index: Int) { model = index; prefs.edit().putInt("model", index).apply() }
    fun showTikTokGuide(on: Boolean) { tikTokGuide = on; prefs.edit().putBoolean("tiktok", on).apply() }
    fun useSinglish(on: Boolean) { singlish = on; prefs.edit().putBoolean("singlish", on).apply() }

    fun addFont(uri: Uri) {
        scope.launch {
            val font = try {
                withContext(Dispatchers.IO) { fonts.add(uri) }
            } catch (e: Exception) {
                notice = (e as? CaptionException)?.message ?: "This font could not be added."
                return@launch
            }
            fontList = fonts.all()
            restyle { it.copy(font = font.id) }
        }
    }

    fun removeFont(font: Fonts.Font) {
        fonts.remove(font)
        fontList = fonts.all()
        if (project?.style?.font == font.id) restyle { it.copy(font = Style().font) }
    }

    // ---- Projects ----

    private fun file(id: String) = File(folder, "$id.json")
    fun thumbnail(id: String) = File(folder, "$id.jpg")

    private fun loadProjects() {
        projects = folder.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { Project.fromJson(it.readText()) }.getOrNull() }.sortedByDescending { it.createdAt }
    }

    /** Version 0.2 kept a single piece of work in one file. */
    private fun moveOldDraft() {
        val old = File(context.filesDir, "draft.json")
        if (!old.exists()) return
        runCatching {
            val d = Draft.fromJson(old.readText())
            store(Project("draft", "Earlier video", d.video, old.lastModified(), d.captions.lastOrNull()?.endMs ?: 0, d.hint, d.topic, d.words,
                checked = true, words = Words.fromLines(d.captions)))
        }
        old.delete()
    }

    private fun store(p: Project) {
        // Written to the side first, so a crash in the middle never damages saved work.
        val temp = File(folder, "${p.id}.tmp")
        temp.writeText(p.toJson())
        temp.renameTo(file(p.id))
    }

    /** Changes the open project and saves it shortly after. */
    private fun change(edit: (Project) -> Project) {
        val next = project?.let(edit) ?: return
        project = next
        saving?.cancel()
        saving = scope.launch { delay(400); saveNow() }
    }

    fun saveNow() {
        val p = project ?: return
        prefs.edit().putString("open", p.id).putBoolean("naming", screen == Screen.NAMES).apply()
        runCatching { store(p) }.onFailure { notice = "Your work could not be saved. The phone may be full." }
        projects = (projects.filter { it.id != p.id } + p).sortedByDescending { it.createdAt }
    }

    fun rename(id: String, name: String) {
        val changed = projects.find { it.id == id }?.copy(name = name.trim().ifEmpty { return }) ?: return
        store(changed)
        projects = projects.map { if (it.id == id) changed else it }
    }

    /** Removes saved captions only. The videos in the gallery are never touched. */
    fun delete(ids: Set<String>) {
        ids.forEach { file(it).delete(); thumbnail(it).delete() }
        projects = projects.filter { it.id !in ids }
    }

    fun startNew(uri: Uri) {
        scope.launch {
            val read = runCatching { withContext(Dispatchers.IO) { VideoInfo.read(context, uri) } }.getOrNull()
            if (read == null || read.width == 0) { notice = "This video could not be opened."; return@launch }
            // Keeps access to the video after the app is closed, so the project can be opened again.
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val style = projects.firstOrNull()?.style ?: Style()
            project = Project(UUID.randomUUID().toString(), nameOf(uri), uri.toString(), System.currentTimeMillis(), read.durationMs, style = style)
            show(read)
            screen = Screen.SETUP
            saveNow()
            addPicture(uri, project!!.id)
        }
    }

    fun open(p: Project, then: () -> Unit = {}) {
        scope.launch {
            val uri = Uri.parse(p.video)
            val read = runCatching { withContext(Dispatchers.IO) { VideoInfo.read(context, uri) } }.getOrNull()
            if (read == null || read.width == 0) { notice = "The video for this project is no longer on this phone."; return@launch }
            project = p
            tab = Tab.STYLE
            show(read)
            screen = if (p.words.isEmpty()) Screen.SETUP else Screen.EDITOR
            saveNow()
            then()
            if (!thumbnail(p.id).exists()) addPicture(uri, p.id)
        }
    }

    private fun show(read: VideoInfo) {
        info = read
        export = null
        player.setMediaItem(MediaItem.fromUri(project!!.video))
        player.prepare()
    }

    fun leave() {
        player.pause()
        saving?.cancel()
        val p = project
        // A video without captions holds nothing worth keeping.
        if (p != null && p.words.isEmpty()) delete(setOf(p.id)) else saveNow()
        prefs.edit().remove("open").remove("naming").apply()
        project = null
        info = null
        sound = null
        screen = Screen.HOME
    }

    fun goHome() { screen = Screen.HOME }

    /** Plays the caption under the playhead from its start, or the next one. */
    fun replayCue() {
        val now = player.currentPosition
        val cue = Words.at(cues, now) ?: cues.firstOrNull { it.startMs >= now } ?: return
        player.seekTo(cue.startMs)
        player.play()
    }

    fun togglePlay() {
        if (player.isPlaying) return player.pause()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    private fun nameOf(uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.substringBeforeLast('.')
        // The photo picker often gives only a number, which says nothing to a person.
        return name?.takeIf { n -> n.any { it.isLetter() } } ?: "Video ${projects.size + 1}"
    }

    private suspend fun addPicture(uri: Uri, id: String) {
        withContext(Dispatchers.IO) { runCatching { makeThumbnail(uri, id) } }
        pictures++
    }

    private fun makeThumbnail(uri: Uri, id: String) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val frame = r.getScaledFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360) ?: return
            thumbnail(id).outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        } finally {
            r.release()
        }
    }

    // ---- Captions ----

    fun setHint(text: String) = change { it.copy(hint = text) }
    fun setTopic(text: String) = change { it.copy(topic = text) }
    fun setNames(text: String) = change { it.copy(names = text) }
    fun restyle(edit: (Style) -> Style) = change { it.copy(style = edit(it.style)) }
    fun editCue(cue: Cue, text: String) = change { it.copy(words = Words.edit(it.words, cue, text)) }
    fun confirmCue(cue: Cue) = change { it.copy(words = Words.confirm(it.words, cue)) }

    /** Why the app is waiting before it asks Google again, or null when it is not waiting. */
    var waiting by mutableStateOf<String?>(null)
        private set
    /** Tests answer from this phone instead of asking Google. */
    internal var geminiUrl = Gemini.GOOGLE
    @Volatile private var hurry = false

    /** Ends the wait now. */
    fun tryNow() { hurry = true }

    private fun gemini(): Gemini {
        var why = ""
        return Gemini(key, MODELS[model].first, geminiUrl, onWait = { why = it }, sleep = { ms ->
            val note = stageNote
            val end = SystemClock.elapsedRealtime() + ms
            hurry = false
            try {
                while (!hurry) {
                    val left = end - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    waiting = why
                    stageNote = "$why Trying again by itself in ${(left + 999) / 1000} s."
                    Thread.sleep(minOf(left, 1000))
                }
            } finally {
                waiting = null
                stageNote = note
            }
        })
    }

    private suspend fun soundOf(p: Project): ShortArray = sound?.takeIf { it.first == p.id }?.second
        ?: runInterruptible(Dispatchers.IO) { SpeechReader.read(context, Uri.parse(p.video)) }.also { sound = p.id to it }

    fun makeCaptions() = work("make", Screen.SETUP) { p ->
        stage = Stage.SOUND
        val pcm = soundOf(p)
        stage = Stage.LISTEN
        val pieces = Audio.split(pcm)
        val gemini = gemini()
        val lines = pieces.flatMapIndexed { i, piece ->
            stageNote = part(i, pieces)
            val heard = runInterruptible(Dispatchers.IO) { gemini.listen(Audio.wav(pcm, piece), p.hint) }
            Timing.place(heard, piece.offsetMs, piece.lengthMs)
        }
        if (lines.isEmpty()) throw CaptionException("No speech was found in this video.")
        change { it.copy(words = Words.fromLines(lines), checked = false) }
        stage = Stage.TOPIC
        stageNote = ""
        val topic = runInterruptible(Dispatchers.IO) { gemini.findTopic(lines.joinToString("\n") { it.text }, p.hint) }
        change { it.copy(topic = topic.summary, names = topic.words.joinToString(", ")) }
        screen = Screen.NAMES
        tell("Your captions are written. Check the names next.")
    }

    fun checkCaptions() = work("check", Screen.NAMES) { p ->
        stage = Stage.SOUND
        val pcm = soundOf(p)
        stage = Stage.CHECK
        val pieces = Audio.split(pcm)
        val gemini = gemini()
        val topic = Topic(p.topic.trim(), p.names.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() })
        val lines = Words.toLines(p.words)
        val fixed = pieces.flatMapIndexed { i, piece ->
            stageNote = part(i, pieces)
            val end = if (i == pieces.lastIndex) Long.MAX_VALUE else piece.offsetMs + piece.lengthMs
            val own = lines.filter { it.startMs >= piece.offsetMs && it.startMs < end }
            runInterruptible(Dispatchers.IO) { gemini.check(Audio.wav(pcm, piece), own, topic) }
        }
        val changed = fixed.zip(lines).count { (new, old) -> new.text != old.text }
        change { it.copy(words = Words.fromLines(fixed), checked = true) }
        screen = Screen.EDITOR
        val unsure = fixed.count { it.doubts.isNotEmpty() }
        notice = "Fixed $changed of ${lines.size} lines." + if (unsure > 0) " $unsure have words for you to check." else ""
        tell("Your captions are ready.")
    }

    private fun part(i: Int, all: List<Piece>) = if (all.size > 1) "Part ${i + 1} of ${all.size}" else ""

    /** Runs a long step on the progress screen. If it fails or is stopped, the person goes [back]. */
    private fun work(task: String, back: Screen, steps: suspend (Project) -> Unit) {
        val p = project ?: return
        if (job?.isActive == true) return
        player.pause()
        stageNote = ""
        screen = Screen.WORKING
        remember(task)
        WorkService.start(context)
        job = scope.launch {
            try {
                steps(p)
            } catch (e: CancellationException) {
                screen = back
                throw e
            } catch (e: CaptionException) {
                notice = e.message
                screen = back
                tell(e.message ?: "The captions could not be made.")
            } catch (e: Exception) {
                notice = "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
                screen = back
                tell("The captions could not be made.")
            } finally {
                remember(null)
                prefs.edit().putInt("again", 0).apply()
                saveNow()
            }
        }
    }

    fun stopWork() { job?.cancel() }

    // ---- Export ----

    fun export(shortSide: Int?) {
        val p = project ?: return
        val source = info ?: return
        player.pause()
        export = Export.Running(0)
        saveNow()
        remember("export ${shortSide ?: ""}")
        WorkService.start(context)
        val e = VideoExporter(context, fonts,
            onProgress = { export = Export.Running(it) },
            onDone = { uri, result -> endExport(Export.Done(uri, result)); tell("Your video is ready.") },
            onError = { endExport(Export.Failed(it)); tell("The video could not be made.") })
        exporter = e
        runCatching { e.start(Uri.parse(p.video), source, cues, p.style, shortSide) }.onFailure {
            endExport(Export.Failed(it.message ?: "It did not start."))
        }
    }

    private fun endExport(result: Export?) {
        exporter = null
        export = result
        remember(null)
        prefs.edit().putInt("again", 0).apply()
    }

    fun closeExport() {
        exporter?.cancel()
        endExport(null)
    }

    // ---- Updates ----

    /** Runs quietly when the app opens. Problems are only mentioned when the person [asked]. */
    fun lookForUpdate(asked: Boolean) {
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { Updates.newer(BuildConfig.UPDATE_URL, BuildConfig.VERSION_CODE) }
                if (release != null) update = Update.Ready(release)
                else if (asked) notice = "You have the newest version (${BuildConfig.VERSION_NAME})."
            } catch (e: CaptionException) {
                if (asked) notice = e.message
            }
        }
    }

    fun downloadUpdate(release: Release) {
        update = Update.Downloading(0)
        scope.launch {
            val apk = File(context.cacheDir, "update.apk")
            update = try {
                runInterruptible(Dispatchers.IO) { Updates.download(release, apk) { update = Update.Downloading(it) } }
                Update.Install(apk)
            } catch (e: CaptionException) {
                notice = e.message
                null
            }
        }
    }

    fun installUpdate(file: File) {
        update = null
        saveNow()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Installer.install(context, file) } }
                .onFailure { notice = "The update could not start. ${it.message.orEmpty()}" }
        }
    }

    fun closeUpdate() { update = null }

    /** For tests: a finished project without asking Gemini. */
    internal fun openWith(video: Uri, lines: List<Caption>, name: String = "Test") {
        project = Project(UUID.randomUUID().toString(), name, video.toString(), System.currentTimeMillis(), 0, checked = true, words = Words.fromLines(lines))
        show(VideoInfo.read(context, video))
        runCatching { makeThumbnail(video, project!!.id) }
        saveNow()
        screen = Screen.EDITOR
    }

    companion object {
        /** Models with a free tier. Each has its own free limit, so switching helps when one runs out. */
        val MODELS = listOf(
            "gemini-3.8-flash" to "Gemini 3.8 Flash",
            "gemini-3.6-flash" to "Gemini 3.6 Flash",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Flash-Lite",
        )
    }
}
