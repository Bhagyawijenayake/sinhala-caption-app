package app.sinhalacaptions.core

import org.json.JSONObject

/**
 * How the word being spoken stands out. DIM keeps the words that are still to come faint. FLASH blinks a box behind the
 * word, and FRAME draws a box with corner points around it, like a picked object in a drawing app. GLIDE is one patch of
 * colour that moves from word to word.
 */
enum class Highlight { NONE, COLOR, MARKER, GLOW, GROW, FILL, UNDERLINE, DIM, FLASH, FRAME, GLIDE }

/**
 * Small drawings that belong to a caption. FLOWER is an araliya on the corner, and RAYS burst from the spoken word.
 * CIRCLE and PEN are drawn by hand around and behind the key word when it is spoken. SHINE lets a light run over the
 * letters once. PAPER puts every word on its own cut-out piece of paper, and BUBBLE gives the box a tail, like speech.
 */
enum class Decor { NONE, STARS, FLOWER, RAYS, CIRCLE, PEN, SHINE, PAPER, BUBBLE }

/**
 * How a caption comes onto the screen. WORDS pops in each word as it is spoken, and TYPE writes it letter by letter.
 * FLICKER is a neon light that comes on, SLAM lands from close up, BLUR comes into focus and SLIDE comes in from the side.
 * SWEEP, HEAT, DROP and ZOOM bring in each word as it is spoken, in the highlight colour, which then cools to the text colour.
 * REVEAL lets the words rise from behind a hidden edge, LETTERS brings in one letter after the other, JELLY wobbles each
 * word as it is spoken, and SIGNAL starts with shifted colours, like a bad picture that becomes clear.
 */
enum class Motion { NONE, FADE, POP, RISE, BOUNCE, TYPE, FLICKER, WORDS, SLAM, BLUR, SLIDE, SWEEP, HEAT, DROP, ZOOM, REVEAL, LETTERS, JELLY, SIGNAL;

    /** True when words that have not been spoken yet are not shown. */
    val byWord get() = this == TYPE || this == WORDS || this == JELLY || this in SWEEP..ZOOM

    /** True when the words come in with the highlight colour. */
    val coloured get() = this in SWEEP..ZOOM || this == SIGNAL
}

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
    /** Lower colour of a two-colour text. 0 means one colour. */
    val textColor2: Int = 0,
    /** Thickness of a solid 3D edge behind the letters, from 0 to 1. */
    val depth: Float = 0f,
    /** Text height as a share of the shorter side of the video. */
    val size: Float = 0.068f,
    /** How far down the video the middle of the caption sits. */
    val position: Float = 0.72f,
    /** How far across the video the middle of the caption sits. */
    val across: Float = 0.5f,
    val wordsPerCue: Int = 3,
    /** Makes the important words bigger and gives them [strongColor]. 0 means the colour of the spoken word. */
    val strong: Boolean = true,
    val strongColor: Int = 0,
    val emojis: Boolean = false,
    /** Shows an English line with the captions. */
    val english: Boolean = false,
    val englishColor: Int = WHITE,
    /** Puts every word on a row of its own. */
    val stack: Boolean = false,
    val decor: Decor = Decor.NONE,
    /** Second colour of the marker behind the spoken word. 0 means one colour. */
    val highlightColor2: Int = 0,
    /** How round the box is, from 0 to 1. */
    val boxRound: Float = 0.3f,
    /** Colour of a thin line around the box. 0 means none. */
    val boxEdge: Int = 0,
    /** Fades the caption out before the next one. */
    val leave: Boolean = false,
    /** Keeps the captions of a tall video clear of the buttons and text that TikTok puts on it. */
    val clear: Boolean = false,
    /** Another font for the key word of each caption. Empty means the same font. */
    val strongFont: String = "",
) {
    /** True when one word of every caption has to stand out, also when none was picked as important. */
    val needsKey get() = strongFont.isNotEmpty() || decor == Decor.CIRCLE || decor == Decor.PEN || decor == Decor.PAPER

    /** Which words of a caption stand out: the important ones, or else the longest when the look needs one. */
    fun keyWords(words: List<Word>): List<Boolean> {
        val longest = if (needsKey && words.none { it.strong }) words.indices.maxByOrNull { words[it].text.length } else null
        return words.mapIndexed { i, it -> it.strong || i == longest }
    }

    /** The colour of important words. Neon light has the colour of the text, so there only the size changes. */
    val strongInk get() = if (strongColor != 0) strongColor else if (glow > 0) textColor else highlightColor

    /** A new preset changes the look but keeps where the person placed the captions, and what they switched on. */
    fun withPreset(next: Style) = next.copy(position = position, across = across, strong = strong, emojis = emojis, english = english, englishColor = englishColor, clear = clear)

    fun toJson(): JSONObject = JSONObject()
        .put("preset", preset).put("font", font).put("textColor", textColor).put("highlightColor", highlightColor)
        .put("highlight", highlight.name).put("motion", motion.name).put("outline", outline.toDouble())
        .put("outlineColor", outlineColor).put("boxColor", boxColor).put("shadow", shadow).put("glow", glow.toDouble())
        .put("textColor2", textColor2).put("depth", depth.toDouble())
        .put("size", size.toDouble()).put("position", position.toDouble()).put("across", across.toDouble()).put("wordsPerCue", wordsPerCue)
        .put("strong", strong).put("strongColor", strongColor).put("emojis", emojis).put("english", english).put("englishColor", englishColor)
        .put("stack", stack).put("decor", decor.name).put("highlightColor2", highlightColor2).put("boxRound", boxRound.toDouble()).put("boxEdge", boxEdge).put("leave", leave).put("clear", clear).put("strongFont", strongFont)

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
                j.optInt("boxColor", d.boxColor), j.optBoolean("shadow", d.shadow), j.optDouble("glow", 0.0).toFloat(), j.optInt("textColor2"), j.optDouble("depth", 0.0).toFloat(),
                j.optDouble("size", d.size.toDouble()).toFloat(), j.optDouble("position", d.position.toDouble()).toFloat(),
                j.optDouble("across", d.across.toDouble()).toFloat(),
                j.optInt("wordsPerCue", d.wordsPerCue),
                j.optBoolean("strong", d.strong), j.optInt("strongColor"), j.optBoolean("emojis"),
                j.optBoolean("english"), j.optInt("englishColor", d.englishColor),
                j.optBoolean("stack"), Decor.entries.find { it.name == j.optString("decor") } ?: d.decor, j.optInt("highlightColor2"),
                j.optDouble("boxRound", d.boxRound.toDouble()).toFloat(), j.optInt("boxEdge"), j.optBoolean("leave"), j.optBoolean("clear"), j.optString("strongFont"),
            )
        }

        private fun rgb(v: Int) = 0xFF000000.toInt() or v

        private fun neon(name: String, color: Int) = Style("Neon $name", "GemunuLibre", textColor = rgb(color), highlight = Highlight.NONE,
            motion = Motion.FLICKER, outline = 0f, glow = 1f, size = 0.082f)

        /** Ready-made looks for different kinds of videos. Each sets the font, colours and animation together. */
        val GROUPS = listOf(
            "New" to listOf(
                Style("Glider", "GoogleSans", highlightColor = rgb(0xFF4B3E), highlight = Highlight.GLIDE, motion = Motion.RISE, outline = 0f, shadow = true, size = 0.076f, wordsPerCue = 4),
                Style("Magazine", "GoogleSans", textColor = rgb(0xFFF8EC), highlight = Highlight.NONE, motion = Motion.REVEAL, outline = 0f, shadow = true, size = 0.062f, wordsPerCue = 4, strongColor = rgb(0xFFD88A), strongFont = "NotoSerifSinhala"),
                Style("Circled", "HindColombo", highlightColor = rgb(0xFF3B30), highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.076f, wordsPerCue = 4, strongColor = WHITE, decor = Decor.CIRCLE),
                Style("Highlighter", "GoogleSans", highlightColor = rgb(0xFFE94A), highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.074f, wordsPerCue = 4, strongColor = WHITE, decor = Decor.PEN),
                Style("Curtain", "Montserrat", highlightColor = rgb(0x7CF5C4), highlight = Highlight.COLOR, motion = Motion.REVEAL, outline = 0f, shadow = true, size = 0.078f, wordsPerCue = 4),
                Style("Podcast", "GoogleSans", textColor = rgb(0x17171A), highlight = Highlight.DIM, motion = Motion.POP, outline = 0f, boxColor = WHITE, boxRound = 0.6f, size = 0.062f, wordsPerCue = 5, strongColor = rgb(0x2F5BFF)),
                Style("Glass", "HindColombo", highlightColor = rgb(0x9FE8FF), highlight = Highlight.COLOR, motion = Motion.BLUR, outline = 0f, boxColor = 0x8C10161C.toInt(), boxRound = 0.55f, boxEdge = 0x8CFFFFFF.toInt(), size = 0.066f, wordsPerCue = 4),
                Style("Brush", "HindColombo", textColor = WHITE, highlight = Highlight.NONE, motion = Motion.LETTERS, outline = 0f, shadow = true, size = 0.06f, wordsPerCue = 4, strongColor = rgb(0xFF8FC0), strongFont = "CCAnupama"),
                Style("Ripple", "Yaldevi", textColor = rgb(0xF3FAFF), highlightColor = rgb(0x6FD3FF), highlight = Highlight.NONE, motion = Motion.LETTERS, outline = 0f, shadow = true, size = 0.08f, wordsPerCue = 4),
                Style("Silver", "MottaTypeOne", textColor = WHITE, textColor2 = rgb(0x8E9BB0), highlight = Highlight.NONE, motion = Motion.POP, outline = 0.07f, outlineColor = rgb(0x1B2230), shadow = true, size = 0.09f, strongColor = WHITE, decor = Decor.SHINE),
                Style("Jelly", "Sigiri", highlightColor = rgb(0xFFD23F), highlight = Highlight.COLOR, motion = Motion.JELLY, outline = 0.14f, outlineColor = rgb(0x5A1FB0), depth = 0.7f, size = 0.088f),
                Style("Scraps", "Montserrat", textColor = rgb(0x1A1A1A), highlightColor = rgb(0xFFC928), highlight = Highlight.NONE, motion = Motion.WORDS, outline = 0f, size = 0.074f, decor = Decor.PAPER),
                Style("Chat", "GoogleSans", textColor = WHITE, highlight = Highlight.NONE, motion = Motion.POP, outline = 0f, boxColor = rgb(0x1F7AFF), boxRound = 0.7f, size = 0.066f, wordsPerCue = 4, strongColor = rgb(0xFFF08A), decor = Decor.BUBBLE),
                Style("Signal", "Montserrat", highlightColor = rgb(0x00E5FF), highlightColor2 = rgb(0xFF2E63), highlight = Highlight.NONE, motion = Motion.SIGNAL, outline = 0f, shadow = true, size = 0.088f, strongColor = WHITE),
            ),
            "Moving" to listOf(
                Style("Torch", "GemunuLibre", highlightColor = rgb(0xFF8A1F), highlight = Highlight.NONE, motion = Motion.SWEEP, outline = 0f, shadow = true, size = 0.094f, stack = true, leave = true),
                Style("Araliya", "Sigiri", textColor = rgb(0x1E5B3A), highlightColor = rgb(0xC8371F), highlight = Highlight.NONE, motion = Motion.POP, outline = 0f, boxColor = rgb(0xFFF8E3), boxRound = 0.5f, size = 0.1f, wordsPerCue = 1, decor = Decor.FLOWER),
                Style("Night sky", "CCAnupama", textColor = rgb(0xE9DEFF), highlightColor = rgb(0xFFD76A), highlight = Highlight.NONE, motion = Motion.HEAT, outline = 0f, shadow = true, glow = 0.35f, size = 0.1f, stack = true, decor = Decor.STARS, leave = true),
                Style("Rain", "Yaldevi", highlightColor = rgb(0x35C9FF), highlight = Highlight.NONE, motion = Motion.DROP, outline = 0f, shadow = true, size = 0.084f, wordsPerCue = 4, leave = true),
                Style("Hot metal", "Montserrat", highlightColor = rgb(0xFF3D1F), highlight = Highlight.NONE, motion = Motion.HEAT, outline = 0f, shadow = true, size = 0.086f, leave = true),
                Style("Firecracker", "GoogleSans", highlightColor = rgb(0xFFC21A), highlight = Highlight.NONE, motion = Motion.WORDS, outline = 0.12f, size = 0.092f, stack = true, decor = Decor.RAYS),
                Style("Designer", "HindColombo", highlightColor = rgb(0xFF6FB5), highlight = Highlight.FRAME, motion = Motion.WORDS, outline = 0f, shadow = true, size = 0.09f, stack = true),
                Style("Lolly", "GoogleSans", highlightColor = rgb(0xFF4D8D), highlightColor2 = rgb(0xFFA62B), highlight = Highlight.MARKER, motion = Motion.WORDS, outline = 0f, shadow = true, size = 0.082f),
                Style("Alert", "Montserrat", highlightColor = rgb(0x1447E6), highlight = Highlight.FLASH, motion = Motion.WORDS, outline = 0f, shadow = true, size = 0.094f, wordsPerCue = 2, stack = true),
                Style("Pebble", "GoogleSans", textColor = rgb(0xFFF1D6), highlight = Highlight.NONE, motion = Motion.BLUR, outline = 0f, boxColor = rgb(0x14524A), boxRound = 1f, boxEdge = rgb(0xF2C879), size = 0.08f, wordsPerCue = 2),
                Style("Rocket", "GemunuLibre", highlightColor = rgb(0x8CFF4D), highlight = Highlight.NONE, motion = Motion.ZOOM, outline = 0.08f, shadow = true, size = 0.098f, leave = true),
                Style("Old screen", "NotoSansSinhala", textColor = rgb(0xFFB52E), highlightColor = WHITE, highlight = Highlight.NONE, motion = Motion.TYPE, outline = 0f, boxColor = rgb(0x120C02), boxRound = 0.08f, size = 0.09f, wordsPerCue = 1),
            ),
            "Trending" to listOf(
                Style("Word pop", "Montserrat", highlightColor = rgb(0xFFD23F), highlight = Highlight.COLOR, motion = Motion.WORDS, outline = 0.16f, size = 0.085f),
                Style("Slam", "CCRustic", textColor = rgb(0xFFE600), highlight = Highlight.NONE, motion = Motion.SLAM, outline = 0.14f, size = 0.135f, wordsPerCue = 2),
                Style("Block", "Montserrat", textColor = rgb(0x141414), highlightColor = rgb(0xE4002B), highlight = Highlight.COLOR, motion = Motion.POP, outline = 0f, boxColor = WHITE, size = 0.07f),
                Style("Sticker", "Sigiri", textColor = rgb(0xFFF04D), highlightColor = rgb(0xFF5CA8), highlight = Highlight.COLOR, motion = Motion.BOUNCE, outline = 0.1f, outlineColor = rgb(0x2A1150), depth = 1f, size = 0.088f, wordsPerCue = 2),
                Style("Sunset", "Sigiri", textColor = rgb(0xFFE259), textColor2 = rgb(0xFF4E72), highlight = Highlight.NONE, motion = Motion.WORDS, outline = 0.12f, size = 0.086f),
                Style("Punch", "GemunuLibre", highlightColor = rgb(0x3DF58C), highlight = Highlight.GROW, motion = Motion.BOUNCE, outline = 0.18f, size = 0.105f, wordsPerCue = 2),
                Style("Marker", "GoogleSans", highlightColor = rgb(0xFF6B35), highlight = Highlight.MARKER, motion = Motion.POP, outline = 0f, shadow = true),
            ),
            "Neon" to listOf(
                neon("cyan", 0x12F0E6), neon("pink", 0xFF5CD6), neon("green", 0x4DFF7A), neon("gold", 0xFFC93D), neon("violet", 0xB98CFF), neon("red", 0xFF4D4D),
                Style("Glow", "Yaldevi", highlightColor = rgb(0xFF4FD8), highlight = Highlight.GLOW, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.074f),
            ),
            "Sad and love" to listOf(
                Style("Lyrics", "GoogleSans", highlight = Highlight.DIM, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.078f, wordsPerCue = 5),
                Style("Dream", "CCAnupama", textColor = rgb(0xFFF1DC), highlight = Highlight.NONE, motion = Motion.BLUR, outline = 0f, shadow = true, glow = 0.45f, size = 0.082f, wordsPerCue = 4),
                Style("Love note", "CCSellipi", textColor = rgb(0xFFD3DF), highlight = Highlight.NONE, motion = Motion.TYPE, outline = 0f, shadow = true, glow = 0.5f, size = 0.092f, wordsPerCue = 4),
                Style("Gold", "MottaTypeOne", textColor = rgb(0xFFF2B0), textColor2 = rgb(0xD9962B), highlight = Highlight.NONE, motion = Motion.BLUR, outline = 0.05f, outlineColor = rgb(0x3A2403), shadow = true, size = 0.088f),
                Style("Cinema", "AbhayaLibre", textColor = rgb(0xF6E9C9), highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.066f, wordsPerCue = Words.AUTO),
                Style("Quiet", "HindColombo", highlight = Highlight.NONE, motion = Motion.FADE, outline = 0f, shadow = true, size = 0.048f, wordsPerCue = Words.AUTO),
            ),
            "Vlog" to listOf(
                Style("Underline", "GoogleSans", highlightColor = rgb(0xFF7A1A), highlight = Highlight.UNDERLINE, motion = Motion.SLIDE, outline = 0f, shadow = true, size = 0.076f),
                Style("Comic", "Theeru", highlightColor = rgb(0xFFD23F), highlight = Highlight.GROW, motion = Motion.SLAM, outline = 0.18f, size = 0.09f),
                Style("Paper", "Maname", textColor = rgb(0x1C1714), highlightColor = rgb(0xC2261C), highlight = Highlight.COLOR, motion = Motion.POP, outline = 0f, boxColor = rgb(0xFFF6E5), size = 0.066f),
                Style("Clean"),
                Style("One word", "GoogleSans", textColor = rgb(0xFFE14A), highlight = Highlight.NONE, motion = Motion.POP, outline = 0.2f, size = 0.12f, wordsPerCue = 1),
            ),
            "News" to listOf(
                Style("Headline", "Montserrat", highlightColor = rgb(0xFFE14A), highlight = Highlight.COLOR, motion = Motion.SLIDE, outline = 0f, boxColor = rgb(0xC8102E), size = 0.062f, wordsPerCue = 4),
                Style("Ribbon", "GoogleSans", highlightColor = rgb(0xFFD23F), highlight = Highlight.COLOR, motion = Motion.RISE, outline = 0f, boxColor = 0xE6141414.toInt(), size = 0.06f, wordsPerCue = 4),
                Style("Typewriter", "NotoSerifSinhala", highlight = Highlight.NONE, motion = Motion.TYPE, outline = 0f, boxColor = 0xB3000000.toInt(), size = 0.056f, wordsPerCue = 5),
            ),
            "Music and sport" to listOf(
                Style("Gym", "CCRustic", textColor = rgb(0x5CFF3B), highlightColor = WHITE, highlight = Highlight.COLOR, motion = Motion.SLIDE, outline = 0f, boxColor = 0xF0080808.toInt(), size = 0.105f),
                Style("Karaoke", "HindColombo", highlightColor = rgb(0x35D0FF), highlight = Highlight.FILL, motion = Motion.RISE, outline = 0.14f, wordsPerCue = 4),
                Style("Poster", "StickNoBills", textColor = rgb(0xFFF3DC), highlightColor = rgb(0xFF4B4B), highlight = Highlight.COLOR, motion = Motion.POP, outline = 0.1f, size = 0.115f, wordsPerCue = 2),
            ),
        )
        val PRESETS = GROUPS.flatMap { it.second }
        /** What a new person starts with. */
        val USUAL = PRESETS.first { it.preset == "Word pop" }
    }
}
