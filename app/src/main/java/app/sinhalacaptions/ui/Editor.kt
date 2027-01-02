package app.sinhalacaptions.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sinhalacaptions.Export
import app.sinhalacaptions.Fonts
import app.sinhalacaptions.Studio
import app.sinhalacaptions.TikTok
import app.sinhalacaptions.core.Cue
import app.sinhalacaptions.core.Decor
import app.sinhalacaptions.core.Highlight
import app.sinhalacaptions.core.Motion
import app.sinhalacaptions.core.Singlish
import app.sinhalacaptions.core.Style
import app.sinhalacaptions.core.Words
import kotlinx.coroutines.delay

class Playback(val time: State<Long>, private val now: State<Boolean>) { val playing get() = now.value }

/** Follows the player closely enough for word-by-word captions. */
@Composable
fun rememberPlayback(studio: Studio): Playback {
    val time = remember { mutableLongStateOf(studio.player.currentPosition) }
    val playing = remember { mutableStateOf(studio.player.isPlaying) }
    LaunchedEffect(Unit) {
        while (true) if (studio.export is Export.Running) delay(300) else withFrameMillis { time.longValue = studio.player.currentPosition; playing.value = studio.player.isPlaying }
    }
    return remember { Playback(time, playing) }
}

enum class Tab(val label: String) { STYLE("Styles"), TEXT("Text"), WORDS("Captions"), SOUNDS("Sounds"), NAMES("Names") }

@Composable
fun EditorScreen(studio: Studio) {
    val p = studio.project ?: return
    val playback = rememberPlayback(studio)
    val tab = studio.tab
    var exporting by remember { mutableStateOf(false) }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val stage by animateFloatAsState(if (typing) 0.32f else 0.46f, label = "stage")
    BackHandler { studio.leave() }

    Column(Modifier.fillMaxSize()) {
        TopBar(p.name, { studio.leave() }) { BigButton("Export", Modifier.padding(end = 8.dp).height(46.dp), Glyphs.Save) { exporting = true } }
        VideoStage(studio, playback.playing, playback.time, Modifier.fillMaxWidth().weight(stage).padding(horizontal = 16.dp))
        Transport(studio, playback)
        Column(Modifier.weight(1 - stage).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Clay)) {
            Row(Modifier.fillMaxWidth().padding(10.dp, 10.dp, 10.dp, 4.dp), Arrangement.spacedBy(4.dp)) {
                Tab.entries.forEach { t ->
                    val back by animateColorAsState(if (t == tab) ClayHigh else Clay, label = "tab")
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(16.dp)).background(back).clickable(role = Role.Tab) { studio.tab = t }, Alignment.Center) {
                        Text(t.label, color = if (t == tab) Flame else Sand, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
            AnimatedContent(tab, Modifier.weight(1f), {
                val way = if (targetState > initialState) 1 else -1
                (slideInHorizontally { it / 5 * way } + fadeIn()) togetherWith (slideOutHorizontally { -it / 5 * way } + fadeOut())
            }, label = "tabs") {
                when (it) {
                    Tab.STYLE -> StylesTab(studio, p.style)
                    Tab.TEXT -> TextTab(studio, p.style)
                    Tab.WORDS -> WordsTab(studio, playback)
                    Tab.SOUNDS -> SoundsTab(studio, playback)
                    Tab.NAMES -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 12.dp)) {
                        NamesFields(studio)
                        if (studio.corrections.isNotEmpty()) {
                            var words by remember { mutableStateOf(false) }
                            Box(Modifier.padding(top = 14.dp)) { Choice("My corrections: ${studio.corrections.size}", false) { words = true } }
                            if (words) CorrectionsSheet(studio) { words = false }
                        }
                        Text("Checking again listens to the whole video once more and corrects the captions.", Modifier.padding(vertical = 14.dp), Sand, style = MaterialTheme.typography.bodyMedium)
                        BigButton("Check the captions again", Modifier.fillMaxWidth(), Icons.Filled.Refresh, quiet = true) { studio.checkCaptions() }
                    }
                }
            }
        }
    }
    if (exporting || studio.export != null) ExportSheet(studio) { exporting = false }
}

@Composable
private fun Transport(studio: Studio, playback: Playback) {
    val info = studio.info ?: return
    val length = info.durationMs.coerceAtLeast(1)
    // The position is read at tenths of a second here, so the row is not redrawn on every frame.
    val now by remember { derivedStateOf { playback.time.value / 100 * 100 } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ studio.togglePlay() }) { Icon(if (playback.playing) Glyphs.Pause else Icons.Filled.PlayArrow, if (playback.playing) "Pause" else "Play", Modifier.size(28.dp), Cream) }
        Box(Modifier.weight(1f)) {
            Slider(now.toFloat().coerceIn(0f, length.toFloat()), { studio.player.seekTo(it.toLong()) }, valueRange = 0f..length.toFloat())
            // A small mark under the line for every sound.
            val sounds = studio.project?.heard.orEmpty()
            Canvas(Modifier.fillMaxWidth().height(4.dp).align(Alignment.BottomCenter)) {
                sounds.forEach { drawCircle(if (it.auto) Sun else Flame, 2.dp.toPx(), Offset(size.width * (it.atMs / length.toFloat()).coerceIn(0f, 1f), size.height / 2)) }
            }
        }
        Text("${clock(now)} / ${clock(length)}", Modifier.padding(horizontal = 10.dp), Sand, style = MaterialTheme.typography.labelMedium)
        if (TikTok.fits(info.width, info.height)) {
            val on = studio.tikTokGuide
            Box(Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Sun else ClayHigh)
                .clickable(role = Role.Switch, onClickLabel = "Show where TikTok's buttons go") { studio.showTikTokGuide(!on) }.padding(horizontal = 12.dp), Alignment.Center) {
                Text("TikTok", color = if (on) OnFlame else Cream, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ---- Styles ----

@Composable
private fun StylesTab(studio: Studio, style: Style) {
    // While a video is being made, the phone's strength is better spent on that.
    val exporting by remember { derivedStateOf { studio.export is Export.Running } }
    val clock = rememberClock(!exporting)
    val groups = Style.GROUPS.toMap()
    var group by rememberSaveable { mutableStateOf(groups.entries.find { g -> g.value.any { it.preset == style.preset } }?.key ?: MY_LOOKS) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            groups.keys.forEach { Choice(it, it == group) { group = it } }
            Choice(MY_LOOKS, group == MY_LOOKS) { group = MY_LOOKS }
        }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (group == MY_LOOKS) item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    BigButton("Save the look I have now", Modifier.fillMaxWidth(), Icons.Filled.Add, quiet = true) { studio.saveMyStyle() }
                    Text("New videos start with the look you saved last.", Modifier.padding(4.dp, 8.dp), Sand, style = MaterialTheme.typography.bodySmall)
                }
            }
            items(groups[group] ?: studio.myStyles, key = { it.preset }) { look ->
                StyleCard(studio, look, style.preset == look.preset, clock, Modifier, 96.dp, if (group == MY_LOOKS) ({ studio.removeMyStyle(look) }) else null)
            }
        }
    }
}

private const val MY_LOOKS = "My looks"

/** One look, moving, with its name. A tap uses it. */
@Composable
fun StyleCard(studio: Studio, look: Style, on: Boolean, clock: State<Long>, modifier: Modifier, height: Dp, onRemove: (() -> Unit)? = null) {
    val edge by animateColorAsState(if (on) Flame else ClayHigh, label = "edge")
    Column(modifier.clip(RoundedCornerShape(20.dp)).border(2.dp, edge, RoundedCornerShape(20.dp)).background(ClayHigh).clickable(role = Role.RadioButton) { studio.restyle { it.withPreset(look) } }) {
        StyleSample(look, studio.fonts, clock, Modifier.fillMaxWidth().height(height).background(Brush.linearGradient(listOf(Color(0xFF3B4A52), Color(0xFF5B4A41)))))
        Row(Modifier.heightIn(min = 40.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(look.preset, Modifier.weight(1f), Cream, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            if (on) Icon(Icons.Filled.Check, "Chosen", Modifier.padding(end = 8.dp).size(18.dp), Flame)
            if (onRemove != null) IconButton(onRemove, Modifier.size(40.dp)) { Icon(Icons.Filled.Close, "Remove ${look.preset}", Modifier.size(18.dp), Sand) }
        }
    }
}

// ---- Text ----

private val inks = listOf(0xFFFFFF, 0xFFF3DC, 0xFFD23F, 0xFF6B35, 0xFF4B4B, 0xFF4FD8, 0xB47CFF, 0x4C8DFF, 0x35D0FF, 0x3DF58C, 0x141414).map { 0xFF000000.toInt() or it }

@Composable
private fun TextTab(studio: Studio, style: Style) {
    val pickFont = rememberLauncherForActivityResult(OpenDocument()) { it?.let(studio::addFont) }
    fun set(edit: (Style) -> Style) = studio.restyle(edit)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 28.dp)) {
        Group("Place") {
            Choices(listOf(0.18f, 0.5f, 0.72f), style.position, { mapOf(0.18f to "Top", 0.5f to "Middle")[it] ?: "Bottom" }) { y -> set { it.copy(position = y, across = 0.5f) } }
            Text("You can also drag the caption on the video.", Modifier.padding(20.dp, 10.dp, 20.dp, 0.dp), Sand, style = MaterialTheme.typography.bodySmall)
            if (studio.info?.let { TikTok.fits(it.width, it.height) } == true) SwitchLine("Keep clear of TikTok's buttons", style.clear, studio::keepClear)
            ClosedLine(studio)
            FaceLine(studio)
        }
        Group("Words at a time") {
            Choices((0..6).toList(), style.wordsPerCue, { if (it == Words.AUTO) "Auto" else "$it" }) { n -> set { it.copy(wordsPerCue = n) } }
        }
        Group("Important words") {
            SwitchLine("Bigger, in their own colour", style.strong, studio::useStrongWords)
            AnimatedVisibility(style.strong) { Box(Modifier.padding(top = 8.dp)) { Colours(style.strongInk) { c -> set { it.copy(strongColor = c) } } } }
        }
        // Videos captioned with an older version do not have these yet.
        if (studio.project?.decorated == false) BigButton("Find important words", Modifier.fillMaxWidth().padding(16.dp, 10.dp), quiet = true, onClick = studio::decorate)
        Group("Emojis") { SwitchLine("Show emojis that fit the words", style.emojis, studio::useEmojis) }
        Group("English line") {
            SwitchLine("Show English under the captions", style.english, studio::useEnglish)
            AnimatedVisibility(style.english) { Box(Modifier.padding(top = 8.dp)) { Colours(style.englishColor) { c -> set { it.copy(englishColor = c) } } } }
            // Missing after a stop, or when the captions were checked again.
            if (style.english && studio.project?.english.isNullOrEmpty()) BigButton("Write the English line", Modifier.fillMaxWidth().padding(16.dp, 10.dp), quiet = true, onClick = studio::translate)
        }
        Group("Font") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(studio.fontList, key = { it.id }) { font -> FontCard(studio, font, style.font == font.id) { set { it.copy(font = font.id) } } }
                item {
                    Column(Modifier.size(122.dp, 92.dp).clip(RoundedCornerShape(18.dp)).border(thinBorder, RoundedCornerShape(18.dp)).clickable { pickFont.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "application/vnd.ms-opentype")) },
                        Arrangement.Center, Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Add, null, tint = Flame)
                        Text("Add a font", Modifier.padding(top = 6.dp), Cream, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Group("Font of the key word") {
            Choices(listOf("") + studio.fontList.map { it.id }, style.strongFont, { id -> studio.fontList.find { it.id == id }?.name ?: "Same" }) { id -> set { it.copy(strongFont = id) } }
        }
        Group("Text colour") { Colours(style.textColor) { c -> set { it.copy(textColor = c) } } }
        Group("Second colour") {
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                Choice("One colour", style.textColor2 == 0) { set { it.copy(textColor2 = 0) } }
                Choice("Two colours", style.textColor2 != 0) { set { if (it.textColor2 == 0) it.copy(textColor2 = 0xFFFF6B35.toInt()) else it } }
            }
            AnimatedVisibility(style.textColor2 != 0) { Box(Modifier.padding(top = 12.dp)) { Colours(style.textColor2) { c -> set { it.copy(textColor2 = c) } } } }
        }
        Group("Spoken word") {
            Choices(Highlight.entries, style.highlight, { listOf("Same", "Colour", "Marker", "Glow", "Grow", "Fill", "Underline", "Wait dim", "Flash", "Frame", "Glide")[it.ordinal] }) { h -> set { it.copy(highlight = h) } }
            AnimatedVisibility(style.highlight != Highlight.NONE && style.highlight != Highlight.DIM || style.motion.coloured || style.decor in listOf(Decor.STARS, Decor.RAYS, Decor.CIRCLE, Decor.PEN)) { Box(Modifier.padding(top = 12.dp)) { Colours(style.highlightColor) { c -> set { it.copy(highlightColor = c) } } } }
        }
        Group("Decoration") { Choices(Decor.entries, style.decor, { listOf("None", "Stars", "Araliya", "Rays", "Pen circle", "Highlighter", "Shine", "Paper", "Speech bubble")[it.ordinal] }) { d ->
            // A speech bubble needs a box.
            set { it.copy(decor = d, boxColor = if (d == Decor.BUBBLE && it.boxColor == 0) 0xFF1F7AFF.toInt() else it.boxColor) }
            studio.replayCue()
        } }
        Group("Rows") { SwitchLine("Every word on its own row", style.stack) { on -> set { it.copy(stack = on) } } }
        Group("Animation") {
            Choices(listOf(Motion.WORDS) + (Motion.entries - Motion.WORDS), style.motion, { listOf("None", "Fade", "Pop", "Rise", "Bounce", "Type", "Neon", "Word pop", "Slam", "Blur", "Slide", "Light sweep", "Hot colour", "Drop", "Zoom", "Reveal", "Letters", "Jelly", "Signal")[it.ordinal] }) { m ->
                set { it.copy(motion = m) }
                // Play the current caption again, so the choice can be seen at once.
                studio.replayCue()
            }
        }
        Group("Size") { Slide(style.size, 0.035f..0.16f, "Text size") { v -> set { it.copy(size = v) } } }
        Group("Neon light") { Slide(style.glow, 0f..1f, "Neon light strength") { v -> set { it.copy(glow = v) } } }
        Group("Outline") { Slide(style.outline, 0f..0.3f, "Outline thickness") { v -> set { it.copy(outline = v) } } }
        Group("3D edge") { Slide(style.depth, 0f..1f, "3D edge thickness") { v -> set { it.copy(depth = v) } } }
        Group("Box behind the text") {
            Choices(listOf(0, 0xCC141414.toInt(), -1, 0xFFFF6B35.toInt()), style.boxColor, { mapOf(0 to "None", -1 to "White", 0xFFFF6B35.toInt() to "Orange")[it] ?: "Dark" }) { c -> set { it.copy(boxColor = c) } }
        }
    }
}

@Composable
private fun ClosedLine(studio: Studio) {
    val closed = studio.project?.closed
    SwitchLine("Keep captions off a trailer", closed != null, studio::keepOffTrailer)
    AnimatedVisibility(closed != null) {
        Text("Captions never go into the red part. Pause the video, then drag the red part or its edges to fit your trailer.", Modifier.padding(20.dp, 0.dp, 20.dp, 6.dp), Sand, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun FaceLine(studio: Studio) {
    val p = studio.project ?: return
    SwitchLine("Keep captions off faces", p.avoidFaces, studio::avoidFaces)
    // Google asks apps to tell people about this.
    Text("Your phone finds the faces itself. Google gets some technical data about this, but never your video.", Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp), Sand, style = MaterialTheme.typography.bodySmall)
    val search = studio.faceSearch
    val people = p.faces.orEmpty().map { it.person }.toSet()
    AnimatedVisibility(p.avoidFaces && (search != null || people.isNotEmpty())) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp)) {
            if (search != null) {
                Text("Looking for faces… ${(search * 100).toInt()}%", color = Sand, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator({ search }, Modifier.fillMaxWidth().padding(top = 8.dp), color = Flame, trackColor = ClayHigh)
            } else {
                Text("Captions keep off the faces in a yellow frame. Pause the video and tap a face to choose it or leave it out.", color = Sand, style = MaterialTheme.typography.bodySmall)
                if (people.any { it in p.ignored }) Box(Modifier.padding(top = 10.dp)) { Choice("Some faces are left out. Choose all", false) { studio.keepOffAllFaces() } }
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                    Choice("Stay in one place", !p.follow) { studio.followFaces(false) }
                    Choice("Move with the face", p.follow) { studio.followFaces(true) }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 14.dp)) {
        Text(title, Modifier.padding(20.dp, 0.dp, 20.dp, 10.dp), Cream, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun <T> Choices(all: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        all.forEach { Choice(label(it), it == selected) { onPick(it) } }
    }
}

@Composable
private fun Slide(value: Float, range: ClosedFloatingPointRange<Float>, label: String, onChange: (Float) -> Unit) =
    Slider(value.coerceIn(range), onChange, Modifier.padding(horizontal = 20.dp).semantics { contentDescription = label }, valueRange = range)

@Composable
private fun FontCard(studio: Studio, font: Fonts.Font, selected: Boolean, onClick: () -> Unit) {
    val family = remember(font.id) { FontFamily(Typeface(studio.fonts.typeface(font.id))) }
    val edge by animateColorAsState(if (selected) Flame else ClayHigh, label = "font")
    Box {
        Column(Modifier.size(122.dp, 92.dp).clip(RoundedCornerShape(18.dp)).background(ClayHigh).border(2.dp, edge, RoundedCornerShape(18.dp)).clickable(role = Role.RadioButton, onClick = onClick).padding(8.dp),
            Arrangement.Center, Alignment.CenterHorizontally) {
            Text("අකුරු", color = Cream, style = TextStyle(fontFamily = family, fontSize = 25.sp), maxLines = 1)
            Text(font.name, Modifier.padding(top = 4.dp), Sand, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        if (font.own) IconButton({ studio.removeFont(font) }, Modifier.align(Alignment.TopEnd).size(36.dp)) { Icon(Icons.Filled.Close, "Remove ${font.name}", Modifier.size(16.dp), Sand) }
    }
}

@Composable
private fun Colours(color: Int, onPick: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            inks.forEach { ink ->
                val on = ink == color
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) { onPick(ink) }.semantics { contentDescription = "Colour %06X".format(ink and 0xFFFFFF) }, Alignment.Center) {
                    Box(Modifier.size(if (on) 44.dp else 36.dp).border(if (on) 3.dp else 1.dp, if (on) Flame else Color(0xFF7D6D62), CircleShape).padding(if (on) 6.dp else 0.dp).background(Color(ink), CircleShape))
                }
            }
            Choice("More", custom) { custom = !custom }
        }
        AnimatedVisibility(custom) { Mixer(color, onPick) }
    }
}

@Composable
private fun Mixer(color: Int, onPick: (Int) -> Unit) {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var strength by remember { mutableFloatStateOf(start[1]) }
    var light by remember { mutableFloatStateOf(start[2]) }
    fun send() = onPick(android.graphics.Color.HSVToColor(floatArrayOf(hue, strength, light)))
    Column(Modifier.padding(20.dp, 10.dp, 20.dp, 0.dp)) {
        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360, 1f, 1f) })))
        for ((name, value, set) in listOf(
            Triple("Colour", hue / 360) { v: Float -> hue = v * 359.9f }, Triple("Strength", strength) { v: Float -> strength = v }, Triple("Brightness", light) { v: Float -> light = v },
        )) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.width(84.dp), Sand, style = MaterialTheme.typography.labelMedium)
            Slider(value, { set(it); send() }, Modifier.weight(1f).semantics { contentDescription = name })
        }
    }
}

// ---- Captions ----

@Composable
private fun WordsTab(studio: Studio, playback: Playback) {
    val cues = studio.cues
    var editing by remember { mutableStateOf<Int?>(null) }
    var onlyUnsure by remember { mutableStateOf(false) }
    val unsure = cues.count { c -> c.words.any { it.unsure } }
    val current by remember { derivedStateOf { Words.at(studio.cues, playback.time.value)?.first } }
    val list = rememberLazyListState()
    val shown = if (onlyUnsure && unsure > 0) cues.filter { c -> c.words.any { it.unsure } } else cues
    LaunchedEffect(current, playback.playing) {
        val i = shown.indexOfFirst { it.first == current }
        if (playback.playing && editing == null && i >= 0) list.animateScrollToItem(i, -120)
    }
    Column(Modifier.fillMaxSize()) {
        // The keyboard leaves little room, so only the caption that is being changed stays.
        AnimatedVisibility(editing == null) { Column {
        Row(Modifier.fillMaxWidth().padding(20.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Singlish typing", color = Cream, style = MaterialTheme.typography.titleSmall)
                Text("ayubowan → ආයුබෝවන්, video stays video", color = Sand, style = MaterialTheme.typography.bodySmall)
            }
            if (unsure > 0) { Choice("$unsure to check", onlyUnsure) { onlyUnsure = !onlyUnsure }; Spacer(Modifier.width(12.dp)) }
            Switch(studio.singlish, studio::useSinglish, Modifier.semantics { contentDescription = "Singlish typing" })
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (studio.fillersRemoved > 0) Choice("Undo: put ${studio.fillersRemoved} back", false) { studio.undoFillers() }
            else if (studio.fillers > 0) Choice("Remove ${studio.fillers} × um, අහ්", true) { editing = null; studio.removeFillers() }
            Choice("Match to voice", false) { studio.matchToVoice() }
            Choice("Earlier", false) { studio.shift(-100) }
            Choice("Later", false) { studio.shift(100) }
        }
        } }
        LazyColumn(Modifier.weight(1f), list, PaddingValues(16.dp, 4.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.first }) { cue ->
                CueRow(studio, cue, cue.first == current, editing == cue.first, Modifier.animateItem(), { editing = cue.first; studio.player.pause(); studio.player.seekTo(cue.startMs) }) { text, english ->
                    editing = null
                    if (english != null) studio.editEnglish(cue, english)
                    if (text != cue.text) studio.editCue(cue, text)
                }
            }
        }
    }
}

@Composable
private fun CueRow(studio: Studio, cue: Cue, current: Boolean, editing: Boolean, modifier: Modifier, onEdit: () -> Unit, onDone: (String, String?) -> Unit) {
    val back by animateColorAsState(if (current) Color(0xFF4A362B) else ClayHigh, label = "cue")
    val doubtful = cue.words.any { it.unsure }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(back)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(62.dp).clickable(onClickLabel = "Play from here") { studio.player.seekTo(cue.startMs); studio.player.play() }.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(20.dp), Flame)
                Text(clock(cue.startMs), color = Sand, style = MaterialTheme.typography.labelSmall)
            }
            if (editing) CueField(studio, cue, onDone)
            else {
                Column(Modifier.weight(1f).clickable(onClickLabel = "Change the words", onClick = onEdit).padding(6.dp, 18.dp, 14.dp, 18.dp)) { Text(buildAnnotatedString {
                    cue.words.forEachIndexed { i, w ->
                        if (i > 0) append(" ")
                        if (w.unsure) withStyle(SpanStyle(color = OnFlame, background = Sun)) { append(w.text) } else append(w.text)
                    }
                }, color = Cream, style = MaterialTheme.typography.bodyLarge)
                    if (cue.english.isNotEmpty()) Text(cue.english, Modifier.padding(top = 2.dp), Sand, style = MaterialTheme.typography.bodySmall)
                }
                if (doubtful) IconButton({ studio.confirmCue(cue) }) { Icon(Icons.Filled.Check, "These words are right", tint = Sun) }
            }
        }
        if (editing) Touches(studio, cue)
    }
}

/** Makes single words stand out, and takes emojis away. */
@Composable
private fun Touches(studio: Studio, cue: Cue) {
    Column(Modifier.padding(start = 14.dp, bottom = 12.dp)) {
        Text("Tap a word to make it stand out", Modifier.padding(bottom = 6.dp), Sand, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(end = 14.dp), Arrangement.spacedBy(8.dp)) {
            cue.words.forEachIndexed { i, w -> Choice(w.text, w.strong) { studio.changeWord(cue.first + i) { it.copy(strong = !it.strong) } } }
            cue.words.forEachIndexed { i, w -> if (w.emoji.isNotEmpty()) Choice("${w.emoji}  ✕", false) { studio.changeWord(cue.first + i) { it.copy(emoji = "") } } }
        }
    }
}

/** A word that was typed in English letters, where it begins, and what is in the text for it now. */
private data class Typed(val start: Int, val typed: String, val placed: String)

@Composable
private fun androidx.compose.foundation.layout.RowScope.CueField(studio: Studio, cue: Cue, onDone: (String, String?) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(cue.text, TextRange(cue.text.length))) }
    val before = studio.englishOf(cue)
    var english by remember { mutableStateOf(before) }
    var last by remember { mutableStateOf<Typed?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Only words typed just now are changed, never the ones that were there before.
    val old = remember { Words.split(cue.text).toSet() }
    fun shown(typed: String) = if (typed in old || studio.staysEnglish(typed)) typed else Singlish.word(typed)

    // The word at the end of what was typed. It has no space after it yet.
    val at = value.selection.start
    val start = value.text.lastIndexOf(' ', at - 1) + 1
    val now = value.text.substring(start, at).takeIf { at == value.text.length || value.text[at] == ' ' }.orEmpty()
    val open = if (studio.singlish && now !in old && Singlish.word(now) != now) Typed(start, now, now) else null
    val choice = open ?: last?.takeIf { value.text.startsWith(it.placed + " ", it.start) && at <= it.start + it.placed.length + 1 }

    val finish = {
        val text = if (open == null) value.text else value.text.replaceRange(open.start, open.start + open.placed.length, shown(open.typed))
        onDone(text, english.takeIf { it != before })
    }
    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
        OutlinedTextField(value, { next ->
            val space = next.selection.start - 1
            if (open != null && next.text.length == value.text.length + 1 && next.text.getOrNull(space) == ' ' && space == at) {
                val placed = shown(open.typed)
                last = Typed(open.start, open.typed, placed)
                value = TextFieldValue(next.text.replaceRange(open.start, space, placed), TextRange(open.start + placed.length + 1))
            } else value = next
        }, Modifier.fillMaxWidth().focusRequester(focus),
            textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = !studio.singlish, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { finish() }))
        if (choice != null) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            val placed = if (choice === open) shown(choice.typed) else choice.placed
            for (text in listOf(Singlish.word(choice.typed), choice.typed)) Choice(text, text == placed) {
                studio.chooseSpelling(choice.typed, english = text == choice.typed)
                val end = choice.start + choice.placed.length
                val rest = value.text.substring(end).let { if (it.startsWith(" ")) it else " $it" }
                value = TextFieldValue(value.text.substring(0, choice.start) + text + rest, TextRange(choice.start + text.length + 1))
                last = Typed(choice.start, choice.typed, text)
            }
        }
        if (studio.project?.style?.english == true) OutlinedTextField(english, { english = it }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("English line") },
            textStyle = MaterialTheme.typography.bodyMedium, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { finish() }))
    }
    IconButton(finish) { Icon(Icons.Filled.Check, "Save", tint = Flame) }
}

// ---- Export ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(studio: Studio, onClose: () -> Unit) {
    val info = studio.info ?: return
    val context = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true) { studio.export !is Export.Running }
    val short = minOf(info.width, info.height)
    var side by remember { mutableStateOf<Int?>(null) }
    val close = { studio.closeExport(); onClose() }
    ModalBottomSheet({ if (studio.export !is Export.Running) close() }, sheetState = state, containerColor = Clay) {
        AnimatedContent(studio.export, contentKey = { it?.javaClass }, label = "export") { export ->
            Column(Modifier.fillMaxWidth().padding(24.dp, 0.dp, 24.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (export) {
                    null -> {
                        Text("Export your video", color = Cream, style = MaterialTheme.typography.headlineSmall)
                        Text("The MP4 is saved in your gallery.", Modifier.padding(top = 6.dp, bottom = 18.dp), Sand, style = MaterialTheme.typography.bodyLarge)
                        SizeRow("Original quality", "${info.width} × ${info.height}, best choice", side == null) { side = null }
                        listOf(1080, 720).filter { it < short }.forEach { s -> SizeRow("${s}p", "Smaller file", side == s) { side = s } }
                        if (info.hdr) Text("This is an HDR video. The export uses standard colours.", Modifier.padding(top = 10.dp), Sun, style = MaterialTheme.typography.bodyMedium)
                        BigButton("Export", Modifier.fillMaxWidth().padding(top = 18.dp), Glyphs.Save) { studio.export(side) }
                    }
                    is Export.Running -> {
                        val part by animateFloatAsState(export.percent / 100f, label = "percent")
                        Box(Modifier.padding(16.dp).size(150.dp), Alignment.Center) {
                            CircularProgressIndicator({ part }, Modifier.fillMaxSize(), Flame, 12.dp, ClayHigh)
                            Text("${export.percent}%", color = Cream, style = MaterialTheme.typography.headlineLarge)
                        }
                        Text("Making your video", color = Cream, style = MaterialTheme.typography.titleLarge)
                        Text("You can use other apps while this runs.", Modifier.padding(top = 4.dp, bottom = 18.dp), Sand, style = MaterialTheme.typography.bodyLarge)
                        BigButton("Stop", quiet = true) { studio.closeExport() }
                    }
                    is Export.Done -> {
                        Tick(Modifier.padding(16.dp))
                        Text("Your video is ready", color = Cream, style = MaterialTheme.typography.headlineSmall)
                        Text("Saved at ${export.info.width} × ${export.info.height} in your gallery, in Movies / Akuru.", Modifier.padding(top = 6.dp, bottom = 18.dp), Sand, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                        BigButton("Share", Modifier.fillMaxWidth()) { context.show(export.video, share = true) }
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                            BigButton("Watch", Modifier.weight(1f), quiet = true) { if (!context.show(export.video, share = false)) studio.notice = "No app could open it from here. Look in your gallery." }
                            BigButton("Done", Modifier.weight(1f), quiet = true, onClick = close)
                        }
                    }
                    is Export.Failed -> {
                        Text("The video could not be made", color = Cream, style = MaterialTheme.typography.headlineSmall)
                        Text(if (short > 720) "This phone may not manage ${info.width} × ${info.height}. You can try a smaller size." else "Please try again.", Modifier.padding(top = 8.dp), Sand, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                        Text(export.reason, Modifier.padding(vertical = 12.dp), Sand, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                        BigButton("Choose again", Modifier.fillMaxWidth()) { studio.closeExport() }
                    }
                }
            }
        }
    }
}

@Composable
private fun SizeRow(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val edge by animateColorAsState(if (selected) Flame else ClayHigh, label = "size")
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(ClayHigh).border(2.dp, edge, RoundedCornerShape(18.dp)).clickable(role = Role.RadioButton, onClick = onClick).padding(18.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Cream, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = Sand, style = MaterialTheme.typography.bodyMedium)
        }
        if (selected) Icon(Icons.Filled.Check, "Chosen", tint = Flame)
    }
}
