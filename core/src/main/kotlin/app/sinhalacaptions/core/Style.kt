package app.sinhalacaptions.core

import org.json.JSONObject

/** How the word being spoken stands out. */
enum class Highlight { NONE, COLOR, MARKER, GLOW, GROW, FILL }

/** How a caption comes onto the screen. TYPE shows each word as it is spoken. FLICKER starts like a neon sign. */
enum class Motion { NONE, FADE, POP, RISE, BOUNCE, TYPE, FLICKER }

/** The full look of the captions. Sizes are shares of the text size, or of the video. Colours are ARGB. */
data class Style(
    val preset: String = "Clean",
    val font: String = "NotoSansSinhala",
    val textColor: Int = WHITE,
    val highlightColor: Int = 0xFFFFD23F.toInt(),
    val highlight: Highlight = Highlight.COLOR,
    val motion: Motion = Motion.FADE,
    val outline: Float = 0.14f,
    val outlineColor: Int = BLACK,
    /** Colour of the box behind the caption. 0 means no box. */
    val boxColor: Int = 0,
    val shadow: Boolean = false,
    /** Strength of the neon light around all the words, in the text colour, from 0 to 1. */
    val glow: Float = 0f,
    /** Text height as a share of the shorter side of the video. */
    val size: Float = 0.068f,
    /** How far down the video the middle of the caption sits. */
    val position: Float = 0.72f,
    /** How far across the video the middle of the caption sits. */
    val across: Float = 0.5f,
    val wordsPerCue: Int = 3,
) {
    /** A new preset changes the look but keeps where the person placed the captions. */
    fun withPreset(next: Style) = next.copy(position = position, across = across)

    fun toJson(): JSONObject = JSONObject()
        .put("preset", preset).put("font", font).put("textColor", textColor).put("highlightColor", highlightColor)
        .put("highlight", highlight.name).put("motion", motion.name).put("outline", outline.toDouble())
        .put("outlineColor", outlineColor).put("boxColor", boxColor).put("shadow", shadow).put("glow", glow.toDouble())
        .put("size", size.toDouble()).put("position", position.toDouble()).put("across", across.toDouble()).put("wordsPerCue", wordsPerCue)

    companion object {
        const val WHITE = -1
        const val BLACK = 0xFF000000.toInt()

        fun fromJson(j: JSONObject): Style = Style().let { d ->
            Style(
                j.optString("preset", d.preset), j.optString("font", d.font), j.optInt("textColor", d.textColor),
                j.optInt("highlightColor", d.highlightColor),
                Highlight.entries.find { it.name == j.optString("highlight") } ?: d.highlight,
                Motion.entries.find { it.name == j.optString("motion") } ?: d.motion,
                j.optDouble("outline", d.outline.toDouble()).toFloat(), j.optInt("outlineColor", d.outlineColor),
                j.optInt("boxColor", d.boxColor), j.optBoolean("shadow", d.shadow), j.optDouble("glow", 0.0).toFloat(),
                j.optDouble("size", d.size.toDouble()).toFloat(), j.optDouble("position", d.position.toDouble()).toFloat(),
                j.optDouble("across", d.across.toDouble()).toFloat(),
                j.optInt("wordsPerCue", d.wordsPerCue),
            )
        }

        private fun rgb(v: Int) = 0xFF000000.toInt() or v

        private fun neon(name: String, color: Int) = Style("Neon $name", "GemunuLibre", textColor = rgb(color), highlight = Highlight.NONE,
            motion = Motion.FLICKER, outline = 0f, glow = 1f, size = 0.082f)

        val PRESETS = listOf(
            Style("Clean"),
            neon("cyan", 0x12F0E6),
            Style("Marker", "GoogleSans", highlightColor = rgb(0xFF6B35), highlight = Highlight.MARKER, motion = Motion.POP, outline = 0f, shadow = true),
            Style("Punch", "GemunuLibre", highlightColor = rgb(0x3DF58C), highlight = Highlight.GROW, motion = Motion.BOUNCE, outline = 0.18f, size = 0.105f, wordsPerCue = 2),
            Style("Karaoke", "HindColombo", highlightColor = rgb(0x35D0FF), highlight = Highlight.FILL, motion = Motion.RISE, outline = 0.14f, wordsPerCue = 4),
            Style("Glow", "Yaldevi", highlightColor = rgb(0xFF4FD8), highlight = Highlight.GLOW, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.074f),
            neon("pink", 0xFF5CD6),
            neon("green", 0x4DFF7A),
            Style("Ribbon", "GoogleSans", highlightColor = rgb(0xFFD23F), highlight = Highlight.COLOR, motion = Motion.RISE, outline = 0f, boxColor = 0xE6141414.toInt(), size = 0.06f, wordsPerCue = 4),
            Style("Poster", "StickNoBills", textColor = rgb(0xFFF3DC), highlightColor = rgb(0xFF4B4B), highlight = Highlight.COLOR, motion = Motion.POP, outline = 0.1f, size = 0.115f, wordsPerCue = 2),
            Style("Cinema", "AbhayaLibre", textColor = rgb(0xF6E9C9), highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.066f, wordsPerCue = Words.AUTO),
            neon("gold", 0xFFC93D),
            neon("violet", 0xB98CFF),
            Style("Typewriter", "NotoSerifSinhala", highlight = Highlight.NONE, motion = Motion.TYPE, outline = 0f, boxColor = 0xB3000000.toInt(), size = 0.056f, wordsPerCue = 5),
            Style("Paper", "Maname", textColor = rgb(0x1C1714), highlightColor = rgb(0xC2261C), highlight = Highlight.COLOR, motion = Motion.POP, outline = 0f, boxColor = rgb(0xFFF6E5), size = 0.066f),
            Style("One word", "GoogleSans", textColor = rgb(0xFFE14A), highlight = Highlight.NONE, motion = Motion.POP, outline = 0.2f, size = 0.12f, wordsPerCue = 1),
            Style("Quiet", "HindColombo", highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.048f, wordsPerCue = Words.AUTO),
        )
    }
}
