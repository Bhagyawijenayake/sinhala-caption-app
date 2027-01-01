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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import app.sinhalacaptions.R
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
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Edit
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

/** Asks for the key one small step at a time. Later it is the place to add backups. */
@Composable
fun KeyScreen(studio: Studio) {
    BackHandler { studio.closeKeys() }
    var adding by remember { mutableStateOf(studio.keys.isEmpty()) }
    // A new key was accepted, so its place in the list is shown.
    val count = studio.keys.size
    LaunchedEffect(count) { if (count > 0) adding = false }
    Column(Modifier.fillMaxSize()) {
        TopBar(if (adding) "Free Gemini key" else "Gemini keys", { if (adding && studio.keys.isNotEmpty()) adding = false else studio.closeKeys() })
        AnimatedContent(adding, Modifier.weight(1f), label = "keys") { if (it) AddKey(studio) else KeyList(studio) { adding = true } }
    }
}

@Composable
private fun AddKey(studio: Studio) {
    val context = LocalContext.current
    val web = LocalUriHandler.current
    var pasting by rememberSaveable { mutableStateOf(false) }
    val openPage = { pasting = true; web.openUri("https://aistudio.google.com/apikey") }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
            repeat(2) { i ->
                val fill by animateFloatAsState(if (i == 0 || pasting) 1f else 0f, label = "step")
                Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(ClayHigh)) { Box(Modifier.fillMaxWidth(fill).height(6.dp).background(Flame)) }
            }
        }
        AnimatedContent(pasting, Modifier.weight(1f), {
            val way = if (targetState) 1 else -1
            (slideInHorizontally { it / 3 * way } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 * way } + fadeOut())
        }, label = "key steps") { paste ->
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 28.dp)) {
                    if (!paste) {
                        Text("Get a free key from Google", color = Cream, style = MaterialTheme.typography.headlineLarge)
                        Text("Google's AI, called Gemini, listens to your video and writes the words. The key lets this app use it. You need it only once, and it costs nothing.",
                            Modifier.padding(top = 12.dp, bottom = 26.dp), Sand, style = MaterialTheme.typography.bodyLarge)
                        Column(Modifier.fillMaxWidth().background(Clay, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(20.dp)) {
                            Todo("Sign in with your Google account")
                            Todo("Tap", "Create API key")
                            Todo("Copy the key and come back here")
                        }
                    } else {
                        Text("Now paste your key", color = Cream, style = MaterialTheme.typography.headlineLarge)
                        Text("Did you copy the key on Google's page? Then tap below.", Modifier.padding(top = 12.dp, bottom = 26.dp), Sand, style = MaterialTheme.typography.bodyLarge)
                        val back by animateColorAsState(if (studio.checkingKey) ClayHigh else Clay, label = "paste")
                        Column(Modifier.fillMaxWidth().heightIn(min = 150.dp).clip(RoundedCornerShape(24.dp)).background(back).border(2.dp, Flame, RoundedCornerShape(24.dp))
                            .clickable(enabled = !studio.checkingKey, role = Role.Button) {
                                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                if (text.isEmpty()) studio.notice = "Nothing is copied yet. Copy your key on Google's page first." else studio.saveKey(text)
                            }.padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                            if (studio.checkingKey) CircularProgressIndicator(Modifier.size(34.dp), Flame) else Icon(Icons.Filled.Add, null, Modifier.size(34.dp), Flame)
                            Text(if (studio.checkingKey) "Checking with Google…" else "Tap to paste", Modifier.padding(top = 12.dp), Cream, style = MaterialTheme.typography.titleLarge)
                        }
                        Text("The key stays on this phone and is sent only to Google. Don't show it to anyone. On the free plan, Google may use the sound of your videos to improve its products.",
                            Modifier.padding(top = 20.dp), Sand, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (paste) {
                        BigButton("Open Google's page again", Modifier.fillMaxWidth(), quiet = true, onClick = openPage)
                        TextButton({ web.openUri("https://ai.google.dev/gemini-api/docs/api-key") }, Modifier.heightIn(min = 48.dp)) { Text("Need help? Read Google's guide") }
                    } else {
                        BigButton("Open Google's page", Modifier.fillMaxWidth(), onClick = openPage)
                        TextButton({ pasting = true }, Modifier.heightIn(min = 48.dp)) { Text("I already have a key") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Todo(text: String, button: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(Flame, CircleShape))
        Text(text, Modifier.padding(start = 16.dp), Cream, style = MaterialTheme.typography.titleMedium)
        // Looks like the button on Google's page, so it is easy to find there.
        if (button != null) Text(button, Modifier.padding(start = 10.dp).background(Cream, CircleShape).padding(14.dp, 7.dp), Night, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun KeyList(studio: Studio, onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp, 8.dp), Arrangement.spacedBy(12.dp)) {
        studio.keys.forEachIndexed { i, key ->
            Row(Modifier.fillMaxWidth().background(Clay, RoundedCornerShape(20.dp)).padding(18.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (i == 0) "Key in use" else "Backup key $i", color = Cream, style = MaterialTheme.typography.titleMedium)
                    Text("Ends with ${key.takeLast(4)}", color = Sand, style = MaterialTheme.typography.bodyMedium)
                }
                IconButton({ studio.removeKey(key) }) { Icon(Icons.Filled.Delete, "Remove this key", tint = Sand) }
            }
        }
        if (studio.keys.size < Studio.MAX_KEYS) BigButton(if (studio.keys.isEmpty()) "Add a key" else "Add a backup key", Modifier.fillMaxWidth(), Icons.Filled.Add, quiet = true, onClick = onAdd)
        Text("A backup key is used by itself if the key before it stops working, for example because it was deleted. It is not used when a free limit is reached.",
            Modifier.padding(top = 6.dp), Sand, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A picture from the sample video with captions that change their look every few seconds. */
@Composable
private fun Hero(studio: Studio, modifier: Modifier = Modifier) {
    val clock = rememberClock()
    val looks = remember { listOf("Word pop", "Neon cyan", "Slam", "Lyrics", "Sticker", "Dream", "Underline").map { n -> Style.PRESETS.first { it.preset == n } } }
    val index by produceState(0) { while (true) { delay(3200); value = (value + 1) % looks.size } }
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(Clay)) {
        Image(painterResource(R.drawable.scene), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Crossfade(index, Modifier.align(BiasAlignment(0f, 0.42f)), label = "hero") { StyleSample(looks[it], studio.fonts, clock, Modifier.fillMaxWidth().height(130.dp)) }
        Text(looks[index].preset, Modifier.align(Alignment.TopStart).padding(14.dp).background(Night.copy(alpha = 0.55f), CircleShape).padding(12.dp, 6.dp), Cream, style = MaterialTheme.typography.labelMedium)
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
            studio.newVersion?.let { new ->
                Row(Modifier.padding(20.dp, 0.dp, 20.dp, 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Sun)
                    .clickable(role = Role.Button) { studio.offerUpdate(new) }.padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Version ${new.name} is ready", Modifier.weight(1f), OnFlame, style = MaterialTheme.typography.titleSmall)
                    Text("Update", color = OnFlame, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (studio.projects.isEmpty()) Column(Modifier.weight(1f).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Hero(studio, Modifier.weight(1f).fillMaxWidth())
                Text("Sinhala captions that move with your voice", Modifier.padding(top = 20.dp), Cream, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
                BigButton("Choose a video", Modifier.fillMaxWidth().padding(top = 18.dp), Icons.Filled.Add, onClick = pick)
                BigButton("Try it with a sample video", Modifier.fillMaxWidth().padding(vertical = 12.dp), Icons.Filled.PlayArrow, quiet = true) { studio.openSample() }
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
        if (studio.projects.isNotEmpty()) AnimatedContent(selecting, Modifier.align(Alignment.BottomCenter).padding(20.dp), label = "action") { picking ->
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
    val web = LocalUriHandler.current
    var models by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf(false) }
    if (words) return CorrectionsSheet(studio, onClose)
    ModalBottomSheet(onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Clay) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Settings", Modifier.padding(bottom = 14.dp), Cream, style = MaterialTheme.typography.headlineSmall)
            SettingRow(Icons.Filled.Lock, Flame, "Gemini keys", when (val n = studio.keys.size) { 0 -> "Not added yet"; 1 -> "Working. You can add backup keys"; else -> "1 in use, ${n - 1} as backup" }) { onClose(); studio.openKeys() }
            SettingRow(Icons.Filled.Star, Sun, "Gemini model", Studio.MODELS[studio.model].second) { models = !models }
            AnimatedVisibility(models) {
                Column(Modifier.padding(start = 58.dp, bottom = 8.dp)) {
                    Text("Each model has its own free limit. If one runs out, the other Flash model goes on by itself. Flash-Lite makes more mistakes, so it is used only if you choose it.", Modifier.padding(bottom = 8.dp), Sand, style = MaterialTheme.typography.bodySmall)
                    Studio.MODELS.forEachIndexed { i, m -> Choice(m.second.removePrefix("Gemini "), i == studio.model, Modifier.padding(bottom = 8.dp)) { studio.chooseModel(i) } }
                }
            }
            SettingRow(Icons.Filled.Edit, Color(0xFFB98CFF), "My corrections", when (val n = studio.corrections.size) { 0 -> "Words you fix are remembered here"; 1 -> "1 word remembered"; else -> "$n words remembered" }) { words = true }
            SettingRow(Icons.Filled.PlayArrow, Color(0xFF6FC3FF), "Sample video", "Try the styles without using your own video") { onClose(); studio.openSample() }
            SettingRow(Icons.Filled.Info, Color(0xFFFF9EC4), "Privacy policy", "What stays on your phone and what goes to Google") { web.openUri(BuildConfig.PRIVACY_URL) }
            if (BuildConfig.SELF_UPDATE) SettingRow(Icons.Filled.Refresh, Color(0xFF3DF58C), "Updates", "Version ${BuildConfig.VERSION_NAME}. Tap to look for a new one") { onClose(); studio.lookForUpdate(asked = true) }
            else Text("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 10.dp), Sand, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The words that the person fixed before, and whether each one is always replaced. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CorrectionsSheet(studio: Studio, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Clay) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("My corrections", color = Cream, style = MaterialTheme.typography.headlineSmall)
            Text(if (studio.corrections.isEmpty()) "Fix a wrong word in your captions, and new videos will get it right." else "Google is told about these words in new videos. \"Always\" changes the word every time, even if Google gets it wrong again.",
                Modifier.padding(top = 6.dp, bottom = 14.dp), Sand, style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(studio.corrections, key = { it.heard }) { c ->
                    Row(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ClayHigh).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(c.right, color = Cream, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("not ${c.heard}", color = Sand, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilterChip(c.always, { studio.alwaysCorrect(c, !c.always) }, { Text("Always") })
                        IconButton({ studio.forgetCorrection(c) }) { Icon(Icons.Filled.Delete, "Forget ${c.right}", tint = Sand) }
                    }
                }
            }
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
    val clock = rememberClock()
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler { studio.leave() }
    Column(Modifier.fillMaxSize()) {
        TopBar("Pick a look", { studio.leave() })
        VideoStage(studio, playback.playing, playback.time, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp))
        AnimatedVisibility(!typing) {
            LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(studio.myStyles + Style.PRESETS, key = { it.preset }) { look ->
                    StyleCard(studio, look, p.style.preset == look.preset, clock, Modifier.width(132.dp), 64.dp)
                }
            }
        }
        Column(Modifier.padding(20.dp, 14.dp)) {
            Field(p.hint, studio::setHint, "What is it about? (optional)")
            Text("Names of films, people and places make the captions more accurate.", Modifier.padding(4.dp, 6.dp), Sand, style = MaterialTheme.typography.bodySmall)
            BigButton("Make captions", Modifier.fillMaxWidth().padding(top = 6.dp), Icons.Filled.Star) { studio.makeCaptions() }
        }
    }
}

@Composable
fun WorkingScreen(studio: Studio) {
    BackHandler { studio.stopWork() }
    val names = mapOf(Stage.SOUND to "Reading the sound", Stage.LISTEN to "Writing what is said", Stage.TOPIC to "Finding the topic and names",
        Stage.CHECK to "Fixing mistakes", Stage.TIMING to "Matching the words to the voice", Stage.EXTRAS to "Choosing important words, emojis and sounds", Stage.ENGLISH to "Writing the English line")
    val stages = studio.stages
    val now = stages.indexOf(studio.stage)
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Voice(Modifier.height(120.dp))
        Spacer(Modifier.height(36.dp))
        Column(Modifier.fillMaxWidth().background(Clay, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(18.dp)) {
            stages.forEachIndexed { i, part ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).background(if (i < now) Flame else ClayHigh, CircleShape), Alignment.Center) {
                        if (i < now) Icon(Icons.Filled.Check, "Done", Modifier.size(18.dp), OnFlame)
                        if (i == now) CircularProgressIndicator(Modifier.size(28.dp), Flame, 3.dp)
                    }
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(names.getValue(part), color = if (i <= now) Cream else Sand, style = MaterialTheme.typography.titleMedium)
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
    LaunchedEffect(Unit) { shown = true }
    Box(modifier.scale(size).size(92.dp).background(Flame, CircleShape), Alignment.Center) { Icon(Icons.Filled.Check, null, Modifier.size(52.dp), OnFlame) }
}

fun Context.show(video: Uri, share: Boolean): Boolean = runCatching {
    startActivity(
        if (share) Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        else Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
}.isSuccess
