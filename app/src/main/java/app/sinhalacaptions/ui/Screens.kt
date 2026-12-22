package app.sinhalacaptions.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sinhalacaptions.BuildConfig
import app.sinhalacaptions.Stage
import app.sinhalacaptions.Studio
import app.sinhalacaptions.core.Project
import app.sinhalacaptions.core.Style
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

fun clock(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

@Composable
fun rememberVideoPicker(studio: Studio): () -> Unit {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(studio::startNew) }
    return { picker.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Cream) } else Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f).padding(horizontal = 4.dp), Cream, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        end()
    }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 1, secret: Boolean = false) {
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), placeholder = { Text(hint, color = Sand) }, minLines = lines, singleLine = secret,
        textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(16.dp),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Clay, focusedContainerColor = Clay, unfocusedBorderColor = Color(0xFF7D6D62)),
    )
}

// ---- Key ----

@Composable
fun KeyScreen(studio: Studio) {
    val context = LocalContext.current
    val web = LocalUriHandler.current
    var typed by remember { mutableStateOf(studio.key) }
    val back = { studio.goHome() }
    if (studio.key.isNotEmpty()) BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        TopBar("Gemini key", if (studio.key.isNotEmpty()) back else null)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            if (studio.key.isEmpty()) {
                Demo(studio, Modifier.fillMaxWidth().height(150.dp))
                Spacer(Modifier.height(20.dp))
            }
            Text("Connect your free Gemini key", style = MaterialTheme.typography.headlineSmall, color = Cream)
            Text("Gemini is Google's AI. It listens to your video and writes the captions. You only do this once.",
                Modifier.padding(top = 8.dp), Sand, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(20.dp))
            KeyStep(1, "Open Google's key page and sign in with your Google account.") {
                BigButton("Open the key page", quiet = true) { web.openUri("https://aistudio.google.com/apikey") }
            }
            KeyStep(2, "Copy the key shown there. If there is none, tap Create API key first.")
            KeyStep(3, "Come back here and paste it.") {
                BigButton("Paste my key", quiet = true, enabled = !studio.checkingKey) {
                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                    if (text.isEmpty()) studio.notice = "Nothing is copied yet. Copy your key on Google's page first."
                    else { typed = text; studio.saveKey(text) }
                }
                Spacer(Modifier.height(10.dp))
                Field(typed, { typed = it }, "Your key appears here", secret = true)
            }
            Text("The key is saved only on this phone and sent only to Google. Don't share it with anyone. On the free tier, Google may use the sound of your videos to improve its products.",
                color = Sand, style = MaterialTheme.typography.bodySmall)
            TextButton({ web.openUri("https://ai.google.dev/gemini-api/docs/api-key") }, contentPadding = PaddingValues(0.dp)) { Text("Need help? Open Google's guide") }
            Spacer(Modifier.height(12.dp))
        }
        BigButton(if (studio.checkingKey) "Checking with Google…" else "Check my key and start", Modifier.fillMaxWidth().padding(20.dp, 10.dp), enabled = !studio.checkingKey) { studio.saveKey(typed) }
    }
}

@Composable
private fun KeyStep(number: Int, text: String, content: @Composable ColumnScope.() -> Unit = {}) {
    Row(Modifier.padding(bottom = 18.dp)) {
        Box(Modifier.size(32.dp).background(Flame, CircleShape), Alignment.Center) { Text("$number", color = OnFlame, style = MaterialTheme.typography.titleSmall) }
        Column(Modifier.padding(start = 14.dp, top = 4.dp).weight(1f)) {
            Text(text, Modifier.padding(bottom = 10.dp), Cream, style = MaterialTheme.typography.bodyLarge)
            content()
        }
    }
}

/** Captions in a new style every few seconds. */
@Composable
private fun Demo(studio: Studio, modifier: Modifier = Modifier) {
    val clock = rememberClock()
    val index by produceState(0) { while (true) { delay(3000); value = (value + 1) % 6 } }
    Box(modifier.clip(RoundedCornerShape(24.dp)).background(Clay), Alignment.Center) {
        AnimatedContent(index, label = "demo") { StyleSample(Style.PRESETS[it], studio.fonts, clock, Modifier.fillMaxSize()) }
    }
}

// ---- Home ----

@Composable
fun HomeScreen(studio: Studio) {
    val pick = rememberVideoPicker(studio)
    var settings by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<Set<String>?>(null) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    val stopSelecting = { selecting = false; selected = emptySet() }
    BackHandler(selecting, stopSelecting)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(68.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).background(Flame, RoundedCornerShape(11.dp)), Alignment.Center) { Text("අ", color = OnFlame, style = MaterialTheme.typography.titleLarge) }
                Text("Akuru", Modifier.weight(1f).padding(start = 12.dp), Cream, style = MaterialTheme.typography.headlineSmall)
                IconButton({ settings = true }) { Icon(Icons.Filled.Settings, "Settings", tint = Cream) }
            }
            if (studio.projects.isEmpty()) Column(Modifier.weight(1f).padding(20.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Demo(studio, Modifier.fillMaxWidth().height(230.dp))
                Text("Put Sinhala captions on your videos", Modifier.padding(top = 28.dp), Cream, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
                Text("Choose a video. The captions are written for you, and you pick the style.", Modifier.padding(top = 10.dp), Sand, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(90.dp))
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selecting) "${selected.size} selected" else "Your projects", Modifier.weight(1f), Cream, style = MaterialTheme.typography.titleLarge)
                    if (selecting) {
                        TextButton({ selected = if (selected.size == studio.projects.size) emptySet() else studio.projects.map { it.id }.toSet() }) {
                            Text(if (selected.size == studio.projects.size) "Select none" else "Select all")
                        }
                        TextButton(stopSelecting) { Text("Done") }
                    } else TextButton({ selecting = true }) { Text("Select") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 110.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(studio.projects, key = { it.id }) { p ->
                        ProjectCard(studio, p, Modifier.animateItem(), if (selecting) p.id in selected else null, { renaming = p }, { deleting = setOf(p.id) }) {
                            if (selecting) selected = if (p.id in selected) selected - p.id else selected + p.id else studio.open(p)
                        }
                    }
                }
            }
        }
        AnimatedContent(selecting, Modifier.align(Alignment.BottomCenter).padding(20.dp), label = "action") { picking ->
            if (picking) BigButton("Delete ${selected.size}", icon = Icons.Filled.Delete, quiet = true, enabled = selected.isNotEmpty()) { deleting = selected }
            else BigButton("New video", icon = Icons.Filled.Add, onClick = pick)
        }
    }

    if (settings) SettingsSheet(studio) { settings = false }
    deleting?.let { ids ->
        val many = ids.size > 1
        AlertDialog({ deleting = null },
            title = { Text(if (many) "Delete ${ids.size} projects?" else "Delete this project?") },
            text = { Text("The captions and styles will be gone for good. The videos in your gallery are not touched.") },
            confirmButton = { TextButton({ studio.delete(ids); deleting = null; stopSelecting() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } })
    }
    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog({ renaming = null }, title = { Text("Rename") }, text = { Field(name, { name = it }, "Name") },
            confirmButton = { TextButton({ studio.rename(p.id, name); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } })
    }
}

@Composable
private fun ProjectCard(studio: Studio, p: Project, modifier: Modifier, picked: Boolean?, onRename: () -> Unit, onDelete: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, p.id, studio.pictures) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(studio.thumbnail(p.id).path)?.asImageBitmap() }
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (picked == true) ClayHigh else Clay)
            .then(if (picked == true) Modifier.border(2.dp, Flame, RoundedCornerShape(20.dp)) else Modifier)
            .clickable(role = if (picked == null) Role.Button else Role.Checkbox, onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(76.dp, 92.dp).clip(RoundedCornerShape(14.dp)).background(ClayHigh)) {
            image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(p.name, color = Cream, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.words.take(8).joinToString(" ") { it.text }.ifEmpty { "No captions yet" }, Modifier.padding(top = 2.dp), Sand, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${clock(p.durationMs)}  ·  ${DateUtils.getRelativeTimeSpanString(p.createdAt)}", Modifier.padding(top = 4.dp), Sand, style = MaterialTheme.typography.bodySmall)
        }
        if (picked != null) Box(Modifier.padding(12.dp).size(26.dp).background(if (picked) Flame else ClayHigh, CircleShape), Alignment.Center) {
            if (picked) Icon(Icons.Filled.Check, "Selected", Modifier.size(18.dp), OnFlame)
        } else Box {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${p.name}", tint = Sand) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Rename") }, { menu = false; onRename() })
                DropdownMenuItem({ Text("Delete") }, { menu = false; onDelete() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(studio: Studio, onClose: () -> Unit) {
    var models by remember { mutableStateOf(false) }
    ModalBottomSheet(onClose, containerColor = Clay) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Settings", Modifier.padding(bottom = 14.dp), Cream, style = MaterialTheme.typography.headlineSmall)
            SettingRow(Icons.Filled.Lock, Flame, "Gemini key", if (studio.key.isEmpty()) "Not added yet" else "Connected. Tap to change it") { onClose(); studio.screen = app.sinhalacaptions.Screen.KEY }
            SettingRow(Icons.Filled.Star, Sun, "Gemini model", Studio.MODELS[studio.model].second) { models = !models }
            AnimatedVisibility(models) {
                Column(Modifier.padding(start = 58.dp, bottom = 8.dp)) {
                    Text("Each model has its own free limit. Switch if one runs out.", Modifier.padding(bottom = 8.dp), Sand, style = MaterialTheme.typography.bodySmall)
                    Studio.MODELS.forEachIndexed { i, m -> Choice(m.second.removePrefix("Gemini "), i == studio.model, Modifier.padding(bottom = 8.dp)) { studio.chooseModel(i) } }
                }
            }
            SettingRow(Icons.Filled.Refresh, Color(0xFF3DF58C), "Updates", "Version ${BuildConfig.VERSION_NAME}. Tap to look for a new one") { onClose(); studio.lookForUpdate(asked = true) }
        }
    }
}

@Composable
private fun SettingRow(icon: ImageVector, tint: Color, title: String, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(tint, RoundedCornerShape(13.dp)), Alignment.Center) { Icon(icon, null, tint = OnFlame) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Cream, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = Sand, style = MaterialTheme.typography.bodyMedium)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Sand)
    }
}

// ---- Making captions ----

@Composable
fun SetupScreen(studio: Studio) {
    val p = studio.project ?: return
    val playback = rememberPlayback(studio)
    BackHandler { studio.leave() }
    Column(Modifier.fillMaxSize()) {
        TopBar("New video", { studio.leave() })
        VideoStage(studio, playback.playing, playback.time, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp))
        Column(Modifier.padding(20.dp)) {
            Text("What is it about?", color = Cream, style = MaterialTheme.typography.titleLarge)
            Text("Optional, but names of films, people and places help a lot.", Modifier.padding(top = 4.dp, bottom = 12.dp), Sand, style = MaterialTheme.typography.bodyMedium)
            Field(p.hint, studio::setHint, "For example: a review of a Sinhala film", lines = 2)
            Spacer(Modifier.height(14.dp))
            BigButton("Make captions", Modifier.fillMaxWidth(), Icons.Filled.Star) { studio.makeCaptions() }
        }
    }
}

@Composable
fun WorkingScreen(studio: Studio) {
    BackHandler { studio.stopWork() }
    val stages = if (studio.stage == Stage.CHECK || studio.project?.topic?.isNotEmpty() == true && studio.stage == Stage.SOUND)
        listOf(Stage.SOUND to "Reading the sound", Stage.CHECK to "Checking every word")
    else listOf(Stage.SOUND to "Reading the sound", Stage.LISTEN to "Writing what is said", Stage.TOPIC to "Finding the topic and names")
    val now = stages.indexOfFirst { it.first == studio.stage }
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Voice(Modifier.height(120.dp))
        Spacer(Modifier.height(36.dp))
        Column(Modifier.fillMaxWidth().background(Clay, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(18.dp)) {
            stages.forEachIndexed { i, (_, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).background(if (i < now) Flame else ClayHigh, CircleShape), Alignment.Center) {
                        if (i < now) Icon(Icons.Filled.Check, "Done", Modifier.size(18.dp), OnFlame)
                        if (i == now) CircularProgressIndicator(Modifier.size(28.dp), Flame, 3.dp)
                    }
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(label, color = if (i <= now) Cream else Sand, style = MaterialTheme.typography.titleMedium)
                        if (i == now && studio.stageNote.isNotEmpty()) Text(studio.stageNote, color = Sun, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Text("You can use other apps while this runs. A notification tells you when it is done.", Modifier.padding(top = 18.dp), Sand, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (studio.waiting != null) BigButton("Try now") { studio.tryNow() }
            BigButton("Stop", quiet = true) { studio.stopWork() }
        }
    }
}

/** Moving bars, like a voice being heard. */
@Composable
private fun Voice(modifier: Modifier) {
    val move = rememberInfiniteTransition(label = "voice")
    Row(modifier, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        repeat(9) { i ->
            val h by move.animateFloat(0.18f, 1f - 0.09f * kotlin.math.abs(i - 4),
                infiniteRepeatable(tween(420 + i * 37 % 160, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 90)), label = "bar")
            Box(Modifier.width(11.dp).height(120.dp * h).background(if (i == 4) Sun else Flame, CircleShape))
        }
    }
}

@Composable
fun NamesScreen(studio: Studio) {
    BackHandler { studio.screen = app.sinhalacaptions.Screen.EDITOR }
    Column(Modifier.fillMaxSize()) {
        TopBar("Check the names", { studio.screen = app.sinhalacaptions.Screen.EDITOR })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text("Did it get the topic right?", color = Cream, style = MaterialTheme.typography.headlineSmall)
            Text("Fix names here first. The next step uses them to correct the captions.", Modifier.padding(top = 6.dp, bottom = 18.dp), Sand, style = MaterialTheme.typography.bodyLarge)
            NamesFields(studio)
        }
        Column(Modifier.padding(20.dp, 10.dp)) {
            BigButton("Check and fix the captions", Modifier.fillMaxWidth(), Icons.Filled.Check) { studio.checkCaptions() }
            TextButton({ studio.screen = app.sinhalacaptions.Screen.EDITOR }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Skip and edit myself") }
        }
    }
}

@Composable
fun NamesFields(studio: Studio) {
    val p = studio.project ?: return
    Text("What the video is about", Modifier.padding(bottom = 8.dp), Cream, style = MaterialTheme.typography.titleSmall)
    Field(p.topic, studio::setTopic, "Topic", lines = 2)
    Text("Names and special words, with commas between them", Modifier.padding(top = 16.dp, bottom = 8.dp), Cream, style = MaterialTheme.typography.titleSmall)
    Field(p.names, studio::setNames, "Names and words", lines = 3)
}

@Composable
fun Tick(modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    val size by animateFloatAsState(if (shown) 1f else 0.2f, androidx.compose.animation.core.spring(0.45f, 300f), label = "tick")
    androidx.compose.runtime.LaunchedEffect(Unit) { shown = true }
    Box(modifier.scale(size).size(92.dp).background(Flame, CircleShape), Alignment.Center) { Icon(Icons.Filled.Check, null, Modifier.size(52.dp), OnFlame) }
}

fun Context.show(video: Uri, share: Boolean): Boolean = runCatching {
    startActivity(
        if (share) Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        else Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
}.isSuccess
