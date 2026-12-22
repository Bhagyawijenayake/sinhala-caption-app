package app.sinhalacaptions.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Night = Color(0xFF14100E)
val Clay = Color(0xFF221B18)
val ClayHigh = Color(0xFF332A25)
val Cream = Color(0xFFFFF6EC)
val Sand = Color(0xFFC4B5A8)
val Flame = Color(0xFFFF6B35)
val OnFlame = Color(0xFF1D0F08)
val Sun = Color(0xFFFFD23F)

@OptIn(ExperimentalTextApi::class)
@Composable
fun AkuruTheme(content: @Composable () -> Unit) {
    val assets = LocalContext.current.assets
    val family = remember {
        FontFamily(listOf(400, 500, 700).map {
            Font("fonts/GoogleSans.ttf", assets, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
        })
    }
    fun style(size: Int, weight: Int, line: Int) =
        TextStyle(fontFamily = family, fontSize = size.sp, fontWeight = FontWeight(weight), lineHeight = line.sp)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Flame, onPrimary = OnFlame, secondary = Sun, onSecondary = OnFlame, background = Night, onBackground = Cream,
            surface = Night, onSurface = Cream, surfaceVariant = Clay, onSurfaceVariant = Sand, outline = Color(0xFF7D6D62),
            surfaceContainerLow = Clay, surfaceContainer = Clay, surfaceContainerHigh = Clay, surfaceContainerHighest = ClayHigh,
            secondaryContainer = ClayHigh, onSecondaryContainer = Cream, error = Color(0xFFFF8A7A),
        ),
        typography = Typography(
            headlineLarge = style(32, 700, 38), headlineSmall = style(24, 700, 30), titleLarge = style(20, 700, 26),
            titleMedium = style(17, 700, 22), titleSmall = style(15, 700, 20), bodyLarge = style(16, 400, 24),
            bodyMedium = style(15, 400, 21), bodySmall = style(13, 400, 18), labelLarge = style(16, 700, 20),
            labelMedium = style(13, 500, 16), labelSmall = style(12, 500, 14),
        ),
        content = content,
    )
}

/** The main button. It gives a little when pressed. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, quiet: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(Spring.DampingRatioMediumBouncy), label = "press")
    val ink = if (quiet) Cream else OnFlame
    Row(
        modifier.scale(scale).alpha(if (enabled) 1f else 0.45f).clip(RoundedCornerShape(18.dp)).background(if (quiet) ClayHigh else Flame)
            .clickable(touch, null, enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 56.dp).padding(horizontal = 22.dp, vertical = 12.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp), ink); Spacer(Modifier.width(10.dp)) }
        Text(text, color = ink, style = MaterialTheme.typography.labelLarge)
    }
}

private typealias Arrangement = androidx.compose.foundation.layout.Arrangement

/** A choice in a row of choices. */
@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val back by animateColorAsState(if (selected) Flame else ClayHigh, label = "choice")
    val ink by animateColorAsState(if (selected) OnFlame else Cream, label = "choiceInk")
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(back)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 16.dp),
        Alignment.Center,
    ) { Text(text, color = ink, style = MaterialTheme.typography.titleSmall) }
}

val thinBorder = BorderStroke(1.dp, Color(0xFF4A3E37))

object Glyphs {
    val Pause: ImageVector by lazy {
        ImageVector.Builder("Pause", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
            moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
        }.build()
    }
    val Save: ImageVector by lazy {
        ImageVector.Builder("Save", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
            moveTo(11f, 4f); horizontalLineTo(13f); verticalLineTo(11f); horizontalLineTo(17f); lineTo(12f, 16.2f); lineTo(7f, 11f); horizontalLineTo(11f); close()
            moveTo(5f, 18f); horizontalLineTo(19f); verticalLineTo(20f); horizontalLineTo(5f); close()
        }.build()
    }
}
