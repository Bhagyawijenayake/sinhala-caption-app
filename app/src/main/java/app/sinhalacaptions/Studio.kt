package app.sinhalacaptions

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.sinhalacaptions.core.Aligner
import app.sinhalacaptions.core.Audio
import app.sinhalacaptions.core.Caption
import app.sinhalacaptions.core.CaptionException
import app.sinhalacaptions.core.Box
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Faces
import app.sinhalacaptions.core.Correction
import app.sinhalacaptions.core.Corrections
import app.sinhalacaptions.core.English
import app.sinhalacaptions.core.Fillers
import app.sinhalacaptions.core.Singlish
import app.sinhalacaptions.core.Translation
import app.sinhalacaptions.core.Draft
import app.sinhalacaptions.core.Effect
import app.sinhalacaptions.core.Effects
import app.sinhalacaptions.core.Extras
import app.sinhalacaptions.core.Gemini
import app.sinhalacaptions.core.Parts
import app.sinhalacaptions.core.Piece
import app.sinhalacaptions.core.Project
import app.sinhalacaptions.core.Release
import app.sinhalacaptions.core.Sound
import app.sinhalacaptions.core.Spot
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Timing
import app.sinhalacaptions.core.Topic
import app.sinhalacaptions.core.Updates
import app.sinhalacaptions.core.Word
import app.sinhalacaptions.core.Words
import app.sinhalacaptions.ui.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID

enum class Screen { HOME, SETUP, KEY, WORKING, EDITOR }

/** The parts of the work, for the progress screen. */
enum class Stage { SOUND, LISTEN, TOPIC, CHECK, TIMING, EXTRAS, ENGLISH }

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
    private val bank = SoundBank(app)
    val effects = SoundPlayer(bank)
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
    /** The captions as they are shown. They keep the place that was found for them until the next one is ready. */
    val cues by derivedStateOf { plain.let { all -> if (places.size == all.size) all.mapIndexed { i, c -> places[i].let { c.copy(place = it.at, fit = it.fit) } } else all } }
    private val plain by derivedStateOf { project?.let { Words.group(it.words, it.style.wordsPerCue, if (it.style.english) it.english else emptyList()) }.orEmpty() }

    private var places by mutableStateOf(emptyList<Spot>())
    private var placing: Job? = null
    /** How much of the video has been searched for faces, or null when it is not being searched. */
    var faceSearch by mutableStateOf<Float?>(null)
        private set
    private var searching: Job? = null

    var stage by mutableStateOf(Stage.SOUND)
        private set
    /** The parts that the running work has. */
    var stages by mutableStateOf(emptyList<Stage>())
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

    /** The first key is used. The others are backups for when it stops working. */
    var keys by mutableStateOf((prefs.getString("keys", null) ?: prefs.getString("key", "").orEmpty()).split('\n').filter { it.isNotEmpty() })
        internal set
    /** Looks that the person saved, newest first. New videos start with the first. */
    var myStyles by mutableStateOf(runCatching { JSONArray(prefs.getString("styles", "[]")).let { a -> (0 until a.length()).map { Style.fromJson(a.getJSONObject(it)) } } }.getOrDefault(emptyList()))
        private set
    /** True until the person has moved a caption once. */
    var dragTip by mutableStateOf(!prefs.getBoolean("dragged", false))
        private set
    /** What the person wanted to do, while they are asked whether the sound and text may go to Google. */
    var consent by mutableStateOf<(() -> Unit)?>(null)
        private set
    /** Goes on with what the person wanted to do, once there is a key. */
    private var afterKey: (() -> Unit)? = null
    var model by mutableIntStateOf(prefs.getInt("model", 0).coerceIn(MODELS.indices))
        private set
    var tikTokGuide by mutableStateOf(prefs.getBoolean("tiktok", false))
        private set
    var singlish by mutableStateOf(prefs.getBoolean("singlish", true))
        private set
    /** Words that this person wants in English while typing Singlish, and ones they want in Sinhala after all. */
    private var ownEnglish = prefs.getStringSet("english", null).orEmpty().toSet()
    private var ownSinhala = prefs.getStringSet("sinhala", null).orEmpty().toSet()
    /** Words the person fixed, newest first. New videos get them right from the start. */
    var corrections by mutableStateOf(runCatching { Corrections.fromJson(prefs.getString("corrections", "[]")!!) }.getOrDefault(emptyList()))
        private set
    private var recentCorrections = emptySet<Correction>()

    private var job: Job? = null
    /** The one that may show its waiting on the screen. */
    @Volatile private var asking: Gemini? = null
    private var saving: Job? = null
    private var exporter: VideoExporter? = null
    private var sound: Pair<String, ShortArray>? = null

    init {
        player.repeatMode = Player.REPEAT_MODE_OFF
        moveOldDraft()
        loadProjects()
        bank.keepOnly(projects.flatMap { p -> p.sounds.filter { it.own }.map { it.effect } }.toSet())
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = followSounds(isPlaying)
        })
        // Finds new places whenever something changes that matters for them.
        scope.launch {
            snapshotFlow { project?.takeIf { info != null && (it.avoidFaces && it.faces != null || it.closed != null) }?.let { listOf(plain, it.style, it.avoidFaces, it.faces, it.ignored, it.follow, it.closed) } }
                .collect { placeAgain() }
        }
        // Looks for faces as soon as a video has its captions, also when the app was closed before the search ended.
        scope.launch {
            snapshotFlow { project?.takeIf { it.avoidFaces && it.faces == null && it.checked && it.words.isNotEmpty() && screen == Screen.EDITOR }?.id }
                .collect { if (it != null && faceSearch == null) findFaces(quiet = true) }
        }
        comeBack()
    }

    // ---- Faces ----

    private fun placeAgain() {
        placing?.cancel()
        val p = project
        val size = info
        val kept = p?.faces?.filter { p.avoidFaces && it.person !in p.ignored }.orEmpty()
        if (p == null || size == null || kept.isEmpty() && p.closed == null) { places = emptyList(); return }
        val all = plain
        placing = scope.launch {
            val found = withContext(Dispatchers.Default) {
                val painter = CaptionPainter(fonts)
                Faces.places(all, kept, FaceFinder.EVERY_MS, p.style.position, p.follow, p.closed) { cue, position, fit ->
                    ensureActive()
                    painter.measure(cue.copy(fit = fit), p.style, size.width, size.height, position).let { Box(it.left / size.width, it.top / size.height, it.right / size.width, it.bottom / size.height) }
                }
            }
            places = found
        }
    }

    /** Keeps captions off faces. The first time, it looks for the faces in the video. */
    fun avoidFaces(on: Boolean) {
        searching?.cancel()
        faceSearch = null
        prefs.edit().putBoolean("faces", on).apply()
        change { it.copy(avoidFaces = on) }
        if (on && project?.faces == null) findFaces()
    }

    /** Closes the top of the picture, where a trailer usually is. Nobody wants the captions on the face below it instead. */
    fun keepOffTrailer(on: Boolean) {
        close(if (on) Box(0f, 0f, 1f, 0.4f) else null)
        if (on && project?.avoidFaces == false) avoidFaces(true)
    }

    /** [quiet] when the person did not just ask for it. */
    private fun findFaces(quiet: Boolean = false) {
        val p = project ?: return
        faceSearch = 0f
        searching = scope.launch {
            val found = try {
                FaceFinder(context).find(Uri.parse(p.video), p.durationMs) { part -> scope.launch { if (faceSearch != null && project?.id == p.id) faceSearch = part } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Akuru", "Looking for faces failed", e)
                null
            }
            if (project?.id != p.id) return@launch
            faceSearch = null
            if (found.isNullOrEmpty()) {
                if (!quiet) notice = if (found == null) "The faces in this video could not be found." else "No face was found in this video."
                change { it.copy(avoidFaces = false) }
            } else change { it.copy(faces = found, ignored = emptySet()) }
        }
    }

    /** Lets captions move during the video, or keeps them all in one place. */
    fun followFaces(on: Boolean) = change { it.copy(follow = on) }

    /** Closes a part of the picture for captions, or opens it again. New videos start with the same part. */
    fun close(part: Box?) {
        change { it.copy(closed = part) }
        prefs.edit().putString("closed", part?.toJson()?.toString()).apply()
    }

    /** Chooses whether captions may cover this face. */
    fun toggleFace(person: Int) {
        change { it.copy(ignored = if (person in it.ignored) it.ignored - person else it.ignored + person) }
        // A tap meant to play the video can land on a face.
        notice = if (person in project?.ignored.orEmpty()) "Captions may cover this face now. Tap it again to keep them off." else "Captions keep off this face."
    }

    fun keepOffAllFaces() = change { it.copy(ignored = emptySet()) }

    // ---- Sounds ----

    private var following: Job? = null

    /** Plays the sounds at their moments while the video plays. */
    private fun followSounds(playing: Boolean) {
        following?.cancel()
        effects.stop()
        if (!playing) return
        project?.heard?.map { it.effect }?.distinct()?.let { all -> scope.launch(Dispatchers.IO) { all.forEach { runCatching { bank.load(it) } } } }
        following = scope.launch {
            // Below any real time, so sounds that have already begun are joined in the middle.
            var last = Long.MIN_VALUE
            while (true) {
                // A sound needs a moment to come out of the speaker.
                val now = player.currentPosition + SOUND_LEAD_MS
                val jumped = last == Long.MIN_VALUE || now < last || now - last > 700
                if (jumped) effects.stop()
                for (s in project?.heard.orEmpty()) {
                    if (if (jumped) now in s.startMs until s.endMs else s.startMs in (last + 1)..now) effects.play(s.effect, s.volume, now - s.startMs)
                }
                last = now
                delay(12)
            }
        }
    }

    /** Adds a sound of the app at [atMs] and lets it be heard. */
    fun addEffect(effect: Effect, atMs: Long) {
        place(Sound(0, effect.id, effect.label, atMs, Effects.OWN_VOLUME, effect.lengthMs, false))
        effects.stop()
        effects.play(effect.id, Effects.OWN_VOLUME)
    }

    /** Adds a sound file from the phone at [atMs]. */
    fun addOwnSound(uri: Uri, atMs: Long) {
        val id = project?.id ?: return
        scope.launch {
            try {
                val (path, name, length) = withContext(Dispatchers.IO) { bank.add(uri) }
                if (project?.id != id) return@launch
                place(Sound(0, path, name, atMs, Effects.OWN_VOLUME, length, false))
                if (length >= SoundBank.MAX_SECONDS * 1000 - 50) notice = "Only the first ${SoundBank.MAX_SECONDS} seconds of this sound are used."
            } catch (e: CaptionException) {
                notice = e.message
            }
        }
    }

    private fun place(sound: Sound) = change { p ->
        p.copy(sounds = (p.sounds + sound.copy(id = (p.sounds.maxOfOrNull { it.id } ?: 0) + 1)).sortedBy { it.atMs })
    }

    fun changeSound(id: Long, edit: (Sound) -> Sound) = change { p -> p.copy(sounds = p.sounds.map { if (it.id == id) edit(it) else it }.sortedBy { it.atMs }) }
    fun removeSound(id: Long) = change { p -> p.copy(sounds = p.sounds.filter { it.id != id }) }

    /** Switches the sounds for the words on or off. The first time, it asks Gemini which ones fit. */
    fun useAutoSounds(on: Boolean) { change { it.copy(autoSounds = on) }; if (on) decorateOnce() }
    fun useEmojis(on: Boolean) { restyle { it.copy(emojis = on) }; if (on) decorateOnce() }
    fun useStrongWords(on: Boolean) { restyle { it.copy(strong = on) }; if (on) decorateOnce() }
    private fun decorateOnce() { if (project?.decorated == false) decorate() }

    /** Asks for new important words, emojis and sounds for the captions as they are now. */
    fun decorate() {
        // The sample brings its own, so it can be tried without a key.
        if (project?.id == SAMPLE && project?.words?.size == SAMPLE_WORDS) return change { Effects.apply(it, SAMPLE_EXTRAS) }
        work("extras", listOf(Stage.EXTRAS)) { p ->
            suggest(p, gemini(patient = true))
            screen = Screen.EDITOR
            notice = "Important words, emojis and sounds are ready."
        }
    }

    // ---- English line ----

    fun useEnglish(on: Boolean) { restyle { it.copy(english = on) }; if (on && project?.english.isNullOrEmpty()) translate() }

    /** Writes the English line for the captions as they are now. */
    fun translate() {
        if (project?.id == SAMPLE) return change { it.copy(english = SAMPLE_ENGLISH) }
        work("english", listOf(Stage.ENGLISH)) { p ->
            translate(p, gemini())
            screen = Screen.EDITOR
            notice = if (project?.english.isNullOrEmpty()) "These captions are already in English." else "The English line is ready."
            tell("The English line is ready.")
        }
    }

    private suspend fun translate(p: Project, gemini: Gemini) {
        stage = Stage.ENGLISH
        stageNote = ""
        val english = runInterruptible(Dispatchers.IO) { gemini.english(p.words, topicOf(p)) }
        change { it.copy(english = english) }
    }

    fun englishOf(cue: Cue): String = project?.english?.find { cue.words.first().line in it }?.text.orEmpty()
    fun editEnglish(cue: Cue, text: String) = change { it.copy(english = Translation.edit(it.english, cue.words.first().line, text)) }

    // ---- Filler words ----

    /** The words before and after fillers were removed. Undo is offered until the words change again. */
    private var withFillers by mutableStateOf<Pair<List<Word>, List<Word>>?>(null)
    val fillers by derivedStateOf { project?.let { Fillers.count(it.words) } ?: 0 }
    val fillersRemoved by derivedStateOf { withFillers?.let { (before, after) -> if (project?.words === after) before.size - after.size else 0 } ?: 0 }

    fun removeFillers() {
        val before = project?.words ?: return
        val after = Fillers.remove(before)
        if (after.isEmpty()) return
        change { it.copy(words = after) }
        withFillers = before to after
    }

    fun undoFillers() {
        val before = withFillers?.first ?: return
        if (fillersRemoved > 0) change { it.copy(words = before) }
        withFillers = null
    }

    private suspend fun suggest(p: Project, gemini: Gemini) {
        stage = Stage.EXTRAS
        stageNote = ""
        val extras = runInterruptible(Dispatchers.IO) { gemini.suggest(p.words, topicOf(p)) }
        // The person may have changed other things in the meantime, but not the words: the progress screen is open.
        change { Effects.apply(it, extras) }
    }

    private fun topicOf(p: Project) = Topic(p.topic.trim(), p.names.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() })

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
        if (project != null && export !is Export.Running && player.playbackState == Player.STATE_IDLE) player.prepare()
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
        val task = prefs.getString("task", null)
        val again = prefs.getInt("again", 0)
        remember(null)
        open(p) {
            // Twice is enough. Work that keeps closing the app would otherwise lock the person out.
            if (task == null || again >= 2) return@open prefs.edit().putInt("again", 0).apply()
            prefs.edit().putInt("again", again + 1).apply()
            when {
                task == "make" -> makeCaptions()
                task == "check" -> checkCaptions()
                task == "timing" -> matchToVoice()
                task == "extras" -> decorate()
                task == "english" -> translate()
                task.startsWith("export") -> export(task.substringAfter(' ').toIntOrNull())
            }
        }
    }

    // ---- Settings ----

    fun saveKey(text: String) {
        val typed = text.trim()
        if (typed.isEmpty()) { notice = "Paste your key first."; return }
        if (typed.any { it.isWhitespace() || it.code > 126 }) { notice = "That does not look like a key. Copy only the key and paste it again."; return }
        if (typed in keys) { notice = "This key is already saved."; return }
        if (checkingKey) return
        checkingKey = true
        scope.launch {
            try {
                runInterruptible(Dispatchers.IO) { Gemini(listOf(typed), listOf(MODELS[model].first), geminiUrl).checkKey() }
                storeKeys(keys + typed)
                val next = afterKey
                afterKey = null
                if (next != null) next() else notice = if (keys.size > 1) "Backup key saved." else "Your key works."
            } catch (e: CaptionException) {
                notice = e.message
            } finally {
                checkingKey = false
            }
        }
    }

    fun removeKey(key: String) = storeKeys(keys - key)

    private fun storeKeys(next: List<String>) {
        keys = next.take(MAX_KEYS)
        prefs.edit().putString("keys", keys.joinToString("\n")).remove("key").apply()
    }

    /** Nothing is sent to Google before the person has agreed once. */
    fun agree() {
        prefs.edit().putBoolean("agreed", true).apply()
        val next = consent
        consent = null
        next?.invoke()
    }
    fun disagree() { consent = null }

    fun openKeys() { screen = Screen.KEY }

    fun closeKeys() {
        afterKey = null
        screen = if (project == null) Screen.HOME else if (project!!.words.isEmpty()) Screen.SETUP else Screen.EDITOR
    }

    fun saveMyStyle() {
        val now = project?.style ?: return
        val number = (myStyles.mapNotNull { it.preset.removePrefix(MINE).toIntOrNull() }.maxOrNull() ?: 0) + 1
        val mine = now.copy(preset = "$MINE$number")
        storeStyles(listOf(mine) + myStyles)
        restyle { mine }
        notice = "Saved. New videos will start with this look."
    }

    fun removeMyStyle(style: Style) = storeStyles(myStyles.filter { it.preset != style.preset })

    private fun storeStyles(next: List<Style>) {
        myStyles = next
        prefs.edit().putString("styles", JSONArray(next.map { it.toJson() }).toString()).apply()
    }

    fun captionDragged() {
        if (dragTip) { dragTip = false; prefs.edit().putBoolean("dragged", true).apply() }
    }

    fun chooseModel(index: Int) { model = index; prefs.edit().putInt("model", index).apply() }
    fun showTikTokGuide(on: Boolean) { tikTokGuide = on; prefs.edit().putBoolean("tiktok", on).apply() }
    /** Fits all captions around TikTok's buttons. New videos start the way it was left. */
    fun keepClear(on: Boolean) { restyle { it.copy(clear = on) }; prefs.edit().putBoolean("clear", on).apply() }
    /** True when a word typed in Singlish should stay as it is. */
    fun staysEnglish(typed: String): Boolean {
        val word = typed.trimEnd('.', ',', '?', '!').lowercase()
        if (word in ownSinhala) return false
        if (Singlish.staysEnglish(word, ownEnglish)) return true
        val p = project ?: return false
        // Names and English words of this video.
        return (p.names.split(',', '\n', ' ') + p.words.map { it.text }).any { it.trim('.', ',', '?', '!', ' ').equals(word, ignoreCase = true) }
    }

    fun chooseSpelling(typed: String, english: Boolean) {
        val word = typed.trimEnd('.', ',', '?', '!').lowercase()
        ownEnglish = if (english) ownEnglish + word else ownEnglish - word
        ownSinhala = if (english) ownSinhala - word else ownSinhala + word
        prefs.edit().putStringSet("english", ownEnglish).putStringSet("sinhala", ownSinhala).apply()
    }

    fun forgetCorrection(c: Correction) = keep(corrections - c)
    fun alwaysCorrect(c: Correction, on: Boolean) = keep(corrections.map { if (it == c) it.copy(always = on) else it })
    private fun keep(all: List<Correction>) {
        corrections = all
        prefs.edit().putString("corrections", Corrections.toJson(all)).apply()
    }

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
    private fun parts(id: String) = File(folder, "$id.parts")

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
        prefs.edit().putString("open", p.id).apply()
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
        ids.forEach { file(it).delete(); thumbnail(it).delete(); parts(it).delete() }
        projects = projects.filter { it.id !in ids }
    }

    fun startNew(uri: Uri) {
        scope.launch {
            val read = runCatching { withContext(Dispatchers.IO) { VideoInfo.read(context, uri) } }.getOrNull()
            if (read == null || read.width == 0) { notice = "This video could not be opened."; return@launch }
            // Keeps access to the video after the app is closed, so the project can be opened again.
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val style = (myStyles.firstOrNull() ?: projects.firstOrNull { it.id != SAMPLE }?.style ?: Style.USUAL).copy(clear = prefs.getBoolean("clear", true))
            recentCorrections = emptySet()
            project = Project(UUID.randomUUID().toString(), nameOf(uri), uri.toString(), System.currentTimeMillis(), read.durationMs, style = style,
                // People often cut all their videos the same way.
                closed = prefs.getString("closed", null)?.takeIf { TikTok.fits(read.width, read.height) }?.let { runCatching { Box.fromJson(JSONArray(it)) }.getOrNull() },
                avoidFaces = prefs.getBoolean("faces", false))
            show(read)
            screen = Screen.SETUP
            saveNow()
            addPicture(uri, project!!.id)
        }
    }

    /** A short video that comes with the app, with captions already on it, for trying everything without a key. */
    fun openSample() {
        projects.find { it.id == SAMPLE }?.let { return open(if (it.decorated || it.words.size != SAMPLE_WORDS) it else Effects.apply(it, SAMPLE_EXTRAS)) }
        val lines = SAMPLE_LINES.mapIndexed { i, text -> Caption(200L + i * 2900, 2900L + i * 2900, text) }
        open(Effects.apply(Project(SAMPLE, "Sample video", "android.resource://${context.packageName}/raw/sample", System.currentTimeMillis(), 9000, checked = true,
            words = Words.fromLines(lines), style = Style.USUAL.copy(emojis = true), autoSounds = true, english = SAMPLE_ENGLISH), SAMPLE_EXTRAS))
    }

    fun open(p: Project, then: () -> Unit = {}) {
        scope.launch {
            val uri = Uri.parse(p.video)
            val read = runCatching { withContext(Dispatchers.IO) { VideoInfo.read(context, uri) } }.getOrNull()
            if (read == null || read.width == 0) { notice = "The video for this project is no longer on this phone."; return@launch }
            if (project?.id != p.id) recentCorrections = emptySet()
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
        prefs.edit().remove("open").apply()
        searching?.cancel()
        faceSearch = null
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
    fun editCue(cue: Cue, text: String) {
        change { it.copy(words = Words.edit(it.words, cue, text)) }
        if (project?.id == SAMPLE) return
        val made = Corrections.between(cue.words.map { it.text }, Words.split(text))
        if (made.isEmpty()) return
        val before = corrections
        keep(Corrections.learn(before, made, recentCorrections))
        recentCorrections = recentCorrections.intersect(corrections.toSet()) + (corrections - before.toSet())
        if (!prefs.getBoolean("corrected", false)) {
            prefs.edit().putBoolean("corrected", true).apply()
            notice = "Akuru remembers this for new videos. You can see your corrections in Settings."
        }
    }
    fun confirmCue(cue: Cue) = change { it.copy(words = Words.confirm(it.words, cue)) }

    /** Why the app is waiting before it asks Google again, or null when it is not waiting. */
    var waiting by mutableStateOf<String?>(null)
        private set
    /** Tests answer from this phone instead of asking Google. */
    internal var geminiUrl = Gemini.GOOGLE
    @Volatile private var hurry = false

    /** Ends the wait now. */
    fun tryNow() { hurry = true }

    private fun gemini(patient: Boolean = true): Gemini {
        var why = ""
        val chosen = MODELS[model].first
        // The smaller model makes more mistakes, so it is used only when the person chooses it.
        val others = MODELS.map { it.first }.filter { it != chosen && "lite" !in it }
        lateinit var made: Gemini
        made = Gemini(keys, listOf(chosen) + others, geminiUrl, patient = patient, onWait = { why = it }, onDeadKey = { dead ->
            scope.launch {
                notice = if (keys.size > 1) "One of your Gemini keys has stopped working. Going on with the next one." else null
                storeKeys(keys - dead)
            }
        }, onModel = { next ->
            val name = MODELS.first { it.first == next }.second
            scope.launch { notice = "Today's free limit for one model is used up. Going on with $name." }
        }, sleep = { ms ->
            val note = stageNote
            val end = SystemClock.elapsedRealtime() + ms
            hurry = false
            try {
                while (!hurry) {
                    val left = end - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    if (asking !== made) throw InterruptedException()
                    waiting = why
                    stageNote = "$why Trying again by itself in ${(left + 999) / 1000} s."
                    Thread.sleep(minOf(left, 1000))
                }
            } finally {
                // After a stop, the screen may already belong to other work.
                if (asking === made) {
                    waiting = null
                    stageNote = note
                }
            }
        })
        asking = made
        return made
    }

    private suspend fun soundOf(p: Project): ShortArray = sound?.takeIf { it.first == p.id }?.second
        ?: runInterruptible(Dispatchers.IO) { SpeechReader.read(context, Uri.parse(p.video)) }.also { sound = p.id to it }

    /** Everything from sound to checked captions, in one go. */
    fun makeCaptions() = work("make", withEnglish(Stage.entries - Stage.ENGLISH)) { p ->
        stage = Stage.SOUND
        val pcm = soundOf(p)
        stage = Stage.LISTEN
        val pieces = Audio.split(pcm)
        val gemini = gemini()
        val parts = Parts(parts(p.id))
        val lines = pieces.flatMapIndexed { i, piece ->
            stageNote = part(i, pieces)
            runInterruptible(Dispatchers.IO) {
                parts.lines("listen|${piece.from}|${piece.to}|${p.hint}") { Timing.place(gemini.listen(Audio.wav(pcm, piece), p.hint), piece.offsetMs, piece.lengthMs) }
            }
        }
        if (lines.isEmpty()) throw CaptionException("No speech was found in this video.")
        change { it.copy(words = Words.fromLines(lines), checked = false) }
        stage = Stage.TOPIC
        stageNote = ""
        val topic = runInterruptible(Dispatchers.IO) { parts.topic("topic|${p.hint}") { gemini.findTopic(lines.joinToString("\n") { it.text }, p.hint) } }
        change { it.copy(topic = topic.summary, names = topic.words.joinToString(", ")) }
        check(project!!, pcm, gemini, parts)
    }

    /** Moves the words to the moments they are said. This happens on the phone and needs no key. */
    fun matchToVoice() = work("timing", listOf(Stage.SOUND, Stage.TIMING)) { p ->
        stage = Stage.SOUND
        val words = timed(soundOf(p), p.words)
        change { it.copy(words = words, sounds = Effects.follow(it.sounds, it.words, words)) }
        screen = Screen.EDITOR
        notice = "The words now follow the voice."
        tell("The words now follow the voice.")
    }

    private suspend fun timed(pcm: ShortArray, words: List<Word>): List<Word> {
        stage = Stage.TIMING
        stageNote = ""
        return runInterruptible(Dispatchers.Default) { Aligner.align(pcm, words) }
    }

    /** Moves all captions a little earlier or later. */
    fun shift(ms: Long) = change { p ->
        val words = p.words.map { it.copy(startMs = maxOf(0, it.startMs + ms), endMs = maxOf(0, it.endMs + ms)) }
        p.copy(words = words, sounds = Effects.follow(p.sounds, p.words, words))
    }

    fun changeWord(index: Int, edit: (Word) -> Word) = change { it.copy(words = Words.change(it.words, index, edit)) }

    private fun withEnglish(parts: List<Stage>) = if (project?.style?.english == true) parts + Stage.ENGLISH else parts

    fun checkCaptions() = work("check", withEnglish(listOf(Stage.SOUND, Stage.CHECK, Stage.TIMING, Stage.EXTRAS))) { p ->
        stage = Stage.SOUND
        check(p, soundOf(p), gemini(), Parts(parts(p.id)))
    }

    private suspend fun check(p: Project, pcm: ShortArray, gemini: Gemini, parts: Parts) {
        stage = Stage.CHECK
        val pieces = Audio.split(pcm)
        val topic = topicOf(p)
        val lines = Words.toLines(p.words)
        val known = corrections
        val fixed = pieces.flatMapIndexed { i, piece ->
            stageNote = part(i, pieces)
            val end = if (i == pieces.lastIndex) Long.MAX_VALUE else piece.offsetMs + piece.lengthMs
            val own = lines.filter { it.startMs >= piece.offsetMs && it.startMs < end }
            runInterruptible(Dispatchers.IO) {
                parts.lines("check|${piece.from}|${piece.to}|$topic|${own.map { it.text }}") { gemini.check(Audio.wav(pcm, piece), own, topic, known) }
            }
        }.map { it.copy(text = Corrections.apply(it.text, known), doubts = it.doubts.map { d -> Corrections.apply(d, known) }) }
        val changed = fixed.zip(lines).count { (new, old) -> new.text != old.text }
        val words = timed(pcm, Words.fromLines(fixed))
        change { it.copy(words = words, checked = true, decorated = false, english = emptyList(), sounds = it.sounds.filter { s -> !s.auto }) }
        parts.clear()
        // The captions are finished. If this last step fails, only the touches are missing, and they can be asked for later.
        remember("extras")
        try {
            suggest(project!!, gemini(patient = false))
        } catch (_: CaptionException) {
        }
        if (project!!.style.english) {
            remember("english")
            try {
                translate(project!!, gemini(patient = false))
            } catch (_: CaptionException) {
            }
        }
        screen = Screen.EDITOR
        val unsure = fixed.count { it.doubts.isNotEmpty() }
        notice = "Your captions are ready. $changed of ${lines.size} lines were corrected." + if (unsure > 0) " $unsure have words for you to check." else ""
        tell("Your captions are ready.")
    }

    private fun part(i: Int, all: List<Piece>) = if (all.size > 1) "Part ${i + 1} of ${all.size}" else ""

    /** Runs a long step on the progress screen. If it fails or is stopped, captions made so far are kept. */
    private fun work(task: String, parts: List<Stage>, steps: suspend (Project) -> Unit) {
        val p = project ?: return
        if (job?.isActive == true) return
        val asksGoogle = Stage.CHECK in parts || Stage.EXTRAS in parts || Stage.ENGLISH in parts
        if (asksGoogle && !prefs.getBoolean("agreed", false)) {
            consent = { work(task, parts, steps) }
            return
        }
        if (keys.isEmpty() && asksGoogle) {
            afterKey = { work(task, parts, steps) }
            screen = Screen.KEY
            return
        }
        player.pause()
        stages = parts
        stage = Stage.SOUND
        stageNote = ""
        screen = Screen.WORKING
        remember(task)
        WorkService.start(context)
        job = scope.launch {
            val problem = try {
                steps(p)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: CaptionException) {
                e.message ?: "The captions could not be made."
            } catch (e: Exception) {
                "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            }
            // Nothing that ends after a stop may touch the screen any more.
            ensureActive()
            endWork()
            if (problem != null) {
                notice = problem
                goBack()
                tell(problem)
            }
        }
    }

    private fun goBack() { screen = if (project?.words.isNullOrEmpty()) Screen.SETUP else Screen.EDITOR }

    private fun endWork() {
        job = null
        asking = null
        waiting = null
        stageNote = ""
        remember(null)
        prefs.edit().putInt("again", 0).apply()
        saveNow()
    }

    /** Stops at once. It does not wait for Google's answer or for the sound to be read. */
    fun stopWork() {
        val running = job ?: return
        val request = asking
        endWork()
        running.cancel()
        goBack()
        if (request != null) scope.launch(Dispatchers.IO) { request.stop() }
    }

    // ---- Export ----

    fun export(shortSide: Int?) {
        val p = project ?: return
        val source = info ?: return
        player.pause()
        // Phones have few video decoders, and the export needs them more than the preview behind it.
        player.stop()
        export = Export.Running(0)
        saveNow()
        remember("export ${shortSide ?: ""}")
        WorkService.start(context)
        val e = VideoExporter(context, fonts,
            onProgress = { export = Export.Running(it) },
            onDone = { uri, result -> endExport(Export.Done(uri, result)); tell("Your video is ready.") },
            onError = { endExport(Export.Failed(it)); tell("The video could not be made.") })
        exporter = e
        scope.launch {
            // After a fresh start the places away from faces may not be known yet.
            searching?.join()
            placeAgain()
            placing?.join()
            if (exporter === e) e.start(Uri.parse(p.video), source, cues, p.style, shortSide, p.heard, bank)
        }
    }

    private fun endExport(result: Export?) {
        exporter = null
        export = result
        if (visible && project != null && player.playbackState == Player.STATE_IDLE) player.prepare()
        remember(null)
        prefs.edit().putInt("again", 0).apply()
    }

    fun closeExport() {
        exporter?.cancel()
        endExport(null)
    }

    // ---- Updates ----

    /** A newer version that can be installed. The home screen offers it until then. */
    var newVersion by mutableStateOf<Release?>(null)
        private set
    internal var updateUrl = BuildConfig.UPDATE_URL
    internal var lookedAt = 0L
    private var looking = false

    /**
     * Runs quietly every time the app comes to the front, because Android can keep it open for days.
     * Problems are only mentioned when the person [asked]. Otherwise it is tried again the next time.
     */
    fun lookForUpdate(asked: Boolean) {
        if (!BuildConfig.SELF_UPDATE) return
        val recently = lookedAt != 0L && SystemClock.elapsedRealtime() - lookedAt < UPDATE_PAUSE_MS
        if (!asked && (recently || looking)) return
        looking = true
        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { Updates.newer(updateUrl, BuildConfig.VERSION_CODE) }
                lookedAt = SystemClock.elapsedRealtime()
                // The question is asked once for each version. After "Later", the home screen still shows it.
                val fresh = release != null && release.code != newVersion?.code
                newVersion = release
                if (release != null && (asked || fresh) && update == null) update = Update.Ready(release)
                else if (release == null && asked) notice = "You have the newest version (${BuildConfig.VERSION_NAME})."
            } catch (e: CaptionException) {
                if (asked) notice = e.message
            } finally {
                looking = false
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

    fun offerUpdate(release: Release) { update = Update.Ready(release) }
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
        const val MAX_KEYS = 3
        private const val SOUND_LEAD_MS = 40L
        private const val UPDATE_PAUSE_MS = 10 * 60_000L
        const val MINE = "My look "
        const val SAMPLE = "sample"

        /** The captions of the sample video. They also explain what to try. */
        private val SAMPLE_LINES = listOf("ආයුබෝවන්! මේක තමයි Akuru app එක", "මේ වචන ඇදලා ඕන තැනකට තියන්න", "දැන් style එකක් තෝරලා බලන්න")

        private const val SAMPLE_WORDS = 17
        private val SAMPLE_ENGLISH = listOf(English(0, 0, "Hello! This is the Akuru app"), English(1, 1, "Drag these words anywhere you like"), English(2, 2, "Now pick a style and have a look"))
        private val SAMPLE_EXTRAS = Extras(setOf(3, 8, 13), mapOf(0 to "👋", 8 to "👆", 13 to "🎨"), mapOf(3 to "tada", 8 to "whoosh", 13 to "sparkle"))

        /** Models with a free tier. Each has its own free limit, so switching helps when one runs out. */
        val MODELS = listOf(
            "gemini-3.8-flash" to "Gemini 3.8 Flash",
            "gemini-3.6-flash" to "Gemini 3.6 Flash",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Flash-Lite",
        )
    }
}
