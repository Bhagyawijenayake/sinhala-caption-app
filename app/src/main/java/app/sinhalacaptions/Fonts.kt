package app.sinhalacaptions

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.FontFamily
import android.net.Uri
import android.provider.OpenableColumns
import app.sinhalacaptions.core.CaptionException
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/** The fonts that come with the app, and any the person has added. */
class Fonts(private val context: Context) {
    data class Font(val id: String, val name: String, val own: Boolean = false)

    private val folder = File(context.filesDir, "fonts").apply { mkdirs() }
    private val loaded = ConcurrentHashMap<String, Typeface>()

    fun all(): List<Font> = BUILT_IN + folder.listFiles().orEmpty().sortedBy { it.name }
        .map { Font(OWN + it.name, it.nameWithoutExtension, own = true) }

    /** Falls back to the standard font when an added font has been removed. */
    fun typeface(id: String): Typeface = loaded.getOrPut(id) {
        if (id.startsWith(OWN)) runCatching { Typeface.createFromFile(File(folder, id.removePrefix(OWN))) }.getOrNull() ?: standard()
        else builtIn(id) ?: standard()
    }

    private fun standard() = builtIn("NotoSansSinhala")!!

    private fun builtIn(id: String): Typeface? {
        val latin = LATIN[id] ?: return sinhala(id)
        // These fonts have no English letters, or go better with others, so each is paired with an English font.
        fun family(file: String, settings: String?) = FontFamily.Builder(
            android.graphics.fonts.Font.Builder(context.assets, "fonts/$file.ttf").setFontVariationSettings(settings).build()
        ).build()
        return Typeface.CustomFallbackBuilder(family("$latin-Latin", null))
            .addCustomFallback(family(FILES[id] ?: id, WEIGHTS[id]?.let { "'wght' $it" })).setSystemFallback("sans-serif").build()
    }

    private fun sinhala(id: String): Typeface? {
        val weight = WEIGHTS[id]
        return Typeface.Builder(context.assets, "fonts/${FILES[id] ?: id}.ttf")
            .apply { if (weight != null) setFontVariationSettings("'wght' $weight") }.build()
    }

    private val heights = ConcurrentHashMap<String, Pair<Float, Float>>()

    /** How far the letters reach above and below the line, for a text size of 1. Sinhala signs need more room than English letters. */
    fun heights(id: String): Pair<Float, Float> = heights.getOrPut(id) {
        val paint = Paint().apply { textSize = 100f }
        val faces = listOfNotNull(typeface(id), if (id in LATIN) sinhala(id) else null)
        val all = faces.map { paint.typeface = it; paint.fontMetrics }
        all.minOf { it.ascent } / 100 to all.maxOf { it.descent } / 100
    }

    private val letters = ConcurrentHashMap<String, Float>()

    /** How high a plain Sinhala letter is, for a text size of 1. */
    fun letter(id: String): Float = letters.getOrPut(id) {
        val box = android.graphics.Rect()
        Paint().apply { textSize = 100f; typeface = typeface(id) }.getTextBounds("න", 0, 1, box)
        (box.height() / 100f).coerceAtLeast(0.1f)
    }

    /** Copies a font file into the app, after checking that it can show Sinhala. */
    fun add(uri: Uri): Font {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.replace(Regex("[/\\\\]"), "_") ?: "My font.ttf"
        val file = File(folder, name)
        val temp = File(context.cacheDir, "font.tmp")
        try {
            context.contentResolver.openInputStream(uri)!!.use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (!FontFile.isFont(temp) || Typeface.Builder(temp).build() == null) throw CaptionException("That is not a TTF or OTF font file.")
            // Android would quietly borrow Sinhala letters from another font, so look inside this one.
            if (!FontFile.hasCharacter(temp, 'ක'.code)) throw CaptionException(
                "This font has no standard (Unicode) Sinhala letters. Older fonts such as FM Abhaya don't work here."
            )
            temp.copyTo(file, overwrite = true)
        } finally {
            temp.delete()
        }
        loaded.remove(OWN + name)
        return Font(OWN + name, file.nameWithoutExtension, own = true)
    }

    fun remove(font: Font) {
        if (font.own) File(folder, font.id.removePrefix(OWN)).delete()
        loaded.remove(font.id)
    }

    companion object {
        private const val OWN = "own:"
        private val WEIGHTS = mapOf(
            "NotoSansSinhala" to 800, "NotoSerifSinhala" to 700, "GoogleSans" to 700, "GemunuLibre" to 800,
            "StickNoBills" to 800, "Yaldevi" to 700, "Montserrat" to 900,
        )
        private val FILES = mapOf("Montserrat" to "NotoSansSinhala")
        private val LATIN = mapOf(
            "Montserrat" to "Montserrat", "CCRustic" to "Anton", "Sigiri" to "Poppins", "Theeru" to "Bangers",
            "CCAnupama" to "CaveatBrush", "CCSellipi" to "CaveatBrush", "MottaTypeOne" to "AbhayaLibre", "CCOldPress" to "AbhayaLibre",
        )
        val BUILT_IN = listOf(
            Font("Montserrat", "Montserrat"), Font("CCRustic", "Rustic"), Font("Sigiri", "Sigiri"), Font("Theeru", "Theeru Comic"),
            Font("CCAnupama", "Anupama Brush"), Font("CCSellipi", "Sellipi Pen"), Font("MottaTypeOne", "Motta"), Font("CCOldPress", "Old Press"),
            Font("NotoSansSinhala", "Noto Sans"), Font("GoogleSans", "Google Sans"), Font("GemunuLibre", "Gemunu Libre"),
            Font("StickNoBills", "Stick No Bills"), Font("Yaldevi", "Yaldevi"), Font("HindColombo", "Hind Colombo"),
            Font("AbhayaLibre", "Abhaya Libre"), Font("Maname", "Maname"), Font("NotoSerifSinhala", "Noto Serif"),
        )
    }
}

/** Reads just enough of a font file to say which characters it holds. */
object FontFile {
    private val SIGNATURES = setOf(0x00010000, 0x4F54544F, 0x74727565)

    fun isFont(file: File): Boolean = runCatching { RandomAccessFile(file, "r").use { it.readInt() in SIGNATURES } }.getOrDefault(false)

    fun hasCharacter(file: File, code: Int): Boolean = runCatching {
        RandomAccessFile(file, "r").use { f ->
            f.seek(4)
            val tables = f.readUnsignedShort()
            val cmap = (0 until tables).firstNotNullOf { i ->
                f.seek(12L + i * 16)
                val tag = ByteArray(4).also { f.readFully(it) }.decodeToString()
                f.skipBytes(4)
                val at = f.readInt().toLong()
                at.takeIf { tag == "cmap" }
            }
            f.seek(cmap + 2)
            val count = f.readUnsignedShort()
            val places = (0 until count).map { f.skipBytes(4); cmap + f.readInt() }
            places.any { inTable(f, it, code) }
        }
    }.getOrDefault(false)

    private fun inTable(f: RandomAccessFile, at: Long, code: Int): Boolean {
        f.seek(at)
        when (f.readUnsignedShort()) {
            4 -> {
                f.seek(at + 6)
                val segments = f.readUnsignedShort() / 2
                for (s in 0 until segments) {
                    f.seek(at + 14 + s * 2L)
                    if (code > f.readUnsignedShort()) continue
                    f.seek(at + 16 + segments * 2L + s * 2L)
                    return code >= f.readUnsignedShort()
                }
            }
            12 -> {
                f.seek(at + 12)
                repeat(f.readInt()) {
                    val start = f.readInt()
                    val end = f.readInt()
                    f.readInt()
                    if (code in start..end) return true
                }
            }
        }
        return false
    }
}
