package app.sinhalacaptions.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sinhalacaptions.Studio
import app.sinhalacaptions.core.Effect
import app.sinhalacaptions.core.Effects
import app.sinhalacaptions.core.Sound
import kotlin.math.abs

/** Everything about sound effects: the ones that match the words, and the ones that the person adds. */
@Composable
fun SoundsTab(studio: Studio, playback: Playback) {
    val p = studio.project ?: return
    // The moment stays where it was when the sheet was opened, also if the video goes on.
    var adding by remember { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<Long?>(null) }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> val at = adding; adding = null; if (uri != null && at != null) studio.addOwnSound(uri, at) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SwitchLine("Sounds that match the words", p.autoSounds, studio::useAutoSounds)
            if (p.autoSounds && p.decorated && p.sounds.none { it.auto })
                Text("No sound fits this video by itself. You can add your own.", Modifier.padding(horizontal = 20.dp), Sand, style = MaterialTheme.typography.bodySmall)
        }
        item {
            BigButton("Add a sound here", Modifier.fillMaxWidth().padding(16.dp, 4.dp), Icons.Filled.Add, quiet = p.heard.isNotEmpty()) { studio.player.pause(); adding = playback.time.value }
            Text("Move the video to the right moment first.", Modifier.padding(20.dp, 2.dp), Sand, style = MaterialTheme.typography.bodySmall)
        }
        items(p.heard, key = { it.id }) { sound ->
            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(18.dp)).background(ClayHigh).clickable(onClickLabel = "Change this sound") { editing = sound.id },
                verticalAlignment = Alignment.CenterVertically) {
                IconButton({ studio.effects.stop(); studio.effects.play(sound.effect, sound.volume) }, Modifier.size(56.dp)) { Icon(Icons.Filled.PlayArrow, "Hear ${sound.label}", tint = Flame) }
                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    Text(sound.label, color = Cream, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(exact(sound.atMs), wordAt(studio, sound)).joinToString("  ·  "), color = Sand, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Filled.Edit, null, Modifier.padding(end = 18.dp).size(18.dp), Sand)
            }
        }
    }
    adding?.let { at -> PickSheet("Add at ${exact(at)}", studio, { adding = null }, { pick.launch(arrayOf("audio/*", "application/ogg")) }) { studio.addEffect(it, at); adding = null } }
    editing?.let { id -> p.sounds.find { it.id == id }?.let { SoundSheet(studio, it) { editing = null } } }
}

/** The word that is said at the moment of the sound, so the list can be understood without playing it. */
private fun wordAt(studio: Studio, sound: Sound): String? =
    studio.project?.words?.minByOrNull { abs(it.startMs - sound.atMs) }?.takeIf { abs(it.startMs - sound.atMs) < 1500 }?.text

private fun exact(ms: Long) = "%d:%04.1f".format(ms / 60_000, ms % 60_000 / 1000f)

@Composable
fun SwitchLine(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!on) }.heightIn(min = 52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(end = 12.dp), Cream, style = MaterialTheme.typography.bodyLarge)
        Switch(on, onChange, Modifier.semantics { contentDescription = text })
    }
}

/** All sounds of the app. A tap lets one be heard, and the button beside it uses it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickSheet(title: String, studio: Studio, onClose: () -> Unit, onOwn: () -> Unit, onPick: (Effect) -> Unit) {
    var group by remember { mutableStateOf(Effects.GROUPS.first().first) }
    ModalBottomSheet({ studio.effects.stop(); onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Clay) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 0.dp, 16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), Cream, style = MaterialTheme.typography.headlineSmall)
            Choice("From my phone", false, onClick = onOwn)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Effects.GROUPS.forEach { (name, _) -> Choice(name, name == group) { group = name } }
        }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.heightIn(min = 300.dp, max = 420.dp), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(Effects.GROUPS.first { it.first == group }.second, key = { it.id }) { effect ->
                Row(Modifier.clip(RoundedCornerShape(16.dp)).background(ClayHigh).clickable(onClickLabel = "Hear it") { studio.effects.stop(); studio.effects.play(effect.id, Effects.OWN_VOLUME) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), Sand)
                    Text(effect.label, Modifier.weight(1f).padding(start = 8.dp), Cream, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton({ onPick(effect) }) { Icon(Icons.Filled.Add, "Use ${effect.label}", tint = Flame) }
                }
            }
        }
    }
}

/** Changes one sound that is already in the video. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundSheet(studio: Studio, sound: Sound, onClose: () -> Unit) {
    var changing by remember { mutableStateOf(false) }
    if (changing) return PickSheet("Use another sound", studio, { changing = false }, { studio.notice = "To use your own file, remove this sound and add yours at the same moment."; changing = false }) { e ->
        studio.changeSound(sound.id) { it.copy(effect = e.id, label = e.label, lengthMs = e.lengthMs) }
        changing = false
    }
    fun hear(s: Sound = sound) { studio.effects.stop(); studio.effects.play(s.effect, s.volume) }
    ModalBottomSheet({ studio.effects.stop(); onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Clay) {
        Column(Modifier.padding(20.dp, 0.dp, 20.dp, 28.dp), Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sound.label, color = Cream, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("At ${exact(sound.atMs)}", color = Sand, style = MaterialTheme.typography.bodyMedium)
                }
                IconButton({ hear() }) { Icon(Icons.Filled.PlayArrow, "Hear it", Modifier.size(30.dp), Flame) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Loudness", Modifier.padding(end = 14.dp), Sand, style = MaterialTheme.typography.labelMedium)
                Slider(sound.volume, { v -> studio.changeSound(sound.id) { it.copy(volume = v) } }, Modifier.weight(1f).semantics { contentDescription = "Loudness" }, valueRange = 0.05f..1f, onValueChangeFinished = { hear(studio.project?.sounds?.find { it.id == sound.id } ?: sound) })
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("Moment", color = Sand, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Choice("Earlier", false) { studio.changeSound(sound.id) { it.copy(atMs = maxOf(0, it.atMs - 100)) } }
                Choice("Later", false) { studio.changeSound(sound.id) { it.copy(atMs = it.atMs + 100) } }
            }
            BigButton("Play the video from here", Modifier.fillMaxWidth(), Icons.Filled.PlayArrow) { onClose(); studio.player.seekTo(maxOf(0, sound.startMs - 1000)); studio.player.play() }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton("Other sound", Modifier.weight(1f), quiet = true) { changing = true }
                BigButton("Remove", Modifier.weight(1f), quiet = true) { onClose(); studio.removeSound(sound.id) }
            }
        }
    }
}
