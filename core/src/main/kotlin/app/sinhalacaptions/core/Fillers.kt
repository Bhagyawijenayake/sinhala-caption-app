package app.sinhalacaptions.core

/** Sounds like "um" that people make while thinking. Real words that are only sometimes fillers, such as ඉතින්, are left alone. */
object Fillers {
    private val english = Regex("u+h*m+|u+h+|e+r+m*|a+h+|h+m+|m{2,}|e+h+")
    // ආ, ඒ and ඈ on their own are real words, so they need something after them to count.
    private val sinhala = Regex("අ+|[අආ]ා+|(අ+|ආ+|එ+|උ+|ආා+)(හ්|ම්)+|(ම්)+|හ්(ම්)+")

    fun isFiller(word: String): Boolean = Words.bare(word).lowercase().let { english.matches(it) || sinhala.matches(it) }

    fun count(words: List<Word>) = words.count { isFiller(it.text) }

    /** The other words keep their times. A caption of only such sounds disappears. */
    fun remove(words: List<Word>) = words.filterNot { isFiller(it.text) }
}
