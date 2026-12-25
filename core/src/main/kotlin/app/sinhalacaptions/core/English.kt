package app.sinhalacaptions.core

/** An English sentence for the caption lines [from] to [to], both included. */
data class English(val from: Int, val to: Int, val text: String) {
    operator fun contains(line: Int) = line in from..to
}

object Translation {
    /** Lines sent in one request. Long videos need more than one, because long answers get cut off. */
    const val LINES = 100

    /** Keeps only sentences for lines that exist, in order and without overlaps. */
    fun clean(all: List<English>, lines: Set<Int>): List<English> {
        var last = -1
        return all.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() && it.from <= it.to && it.from in lines && it.to in lines }
            .sortedBy { it.from }.filter { (it.from > last).also { ok -> if (ok) last = it.to } }
    }

    /** Changes the sentence that is shown with [line]. Empty text takes it away. */
    fun edit(all: List<English>, line: Int, text: String): List<English> {
        val old = all.find { line in it }
        val rest = all.filter { it != old }
        if (text.isBlank()) return rest
        return (rest + (old ?: English(line, line, "")).copy(text = text.trim())).sortedBy { it.from }
    }
}
