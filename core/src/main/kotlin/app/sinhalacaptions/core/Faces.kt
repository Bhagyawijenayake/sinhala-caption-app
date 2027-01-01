package app.sinhalacaptions.core

import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A part of the picture, as shares of its width and height. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    /** How much of this box lies under [other], from 0 to 1. */
    fun under(other: Box): Float {
        val w = min(right, other.right) - max(left, other.left)
        val h = min(bottom, other.bottom) - max(top, other.top)
        return if (w <= 0 || h <= 0) 0f else w * h / max(1e-6f, width * height)
    }

    /** True when the middle of [other] lies in this box. */
    fun holds(other: Box) = (other.left + other.right) / 2 in left..right && (other.top + other.bottom) / 2 in top..bottom

    /** Which sides a finger at ([x], [y]) takes hold of: left, top, right, bottom. None means the whole box. */
    fun grip(x: Float, y: Float, reachX: Float, reachY: Float): List<Boolean> {
        fun one(low: Float, high: Float, at: Float, reach: Float) = (abs(at - low) <= reach && abs(at - low) < abs(at - high)) to (abs(at - high) <= reach && abs(at - high) <= abs(at - low))
        val (l, r) = one(left, right, x, reachX)
        val (t, b) = one(top, bottom, y, reachY)
        return listOf(l, t, r, b)
    }

    /** Moves the sides in [grip], or the whole box, and keeps it inside the picture. */
    fun pull(grip: List<Boolean>, dx: Float, dy: Float): Box {
        if (grip.none { it }) {
            val x = dx.coerceIn(-left, 1 - right)
            val y = dy.coerceIn(-top, 1 - bottom)
            return Box(left + x, top + y, right + x, bottom + y)
        }
        return Box(
            if (grip[0]) (left + dx).coerceIn(0f, right - LEAST) else left, if (grip[1]) (top + dy).coerceIn(0f, bottom - LEAST) else top,
            if (grip[2]) (right + dx).coerceIn(left + LEAST, 1f) else right, if (grip[3]) (bottom + dy).coerceIn(top + LEAST, 1f) else bottom,
        )
    }

    fun toJson() = JSONArray(listOf(left, top, right, bottom).map { (it * 1000).roundToInt() })

    companion object {
        private const val LEAST = 0.1f

        fun fromJson(j: JSONArray) = (0..3).map { j.getInt(it) / 1000f }.let { Box(it[0], it[1], it[2], it[3]) }
    }
}

/** Where a face was at one moment. Faces with the same [person] follow each other in the video. */
data class Face(val person: Int, val atMs: Long, val box: Box)

/** Finds a place for every caption where it does not cover a face. */
/** A way to make a caption smaller. [cost] says how much worse it looks, next to moving it across the whole picture. */
class Fit(val joined: Boolean, val size: Float, val emoji: Boolean, val cost: Float) {
    fun of(style: Style) = if (this === ALL[0]) style else style.copy(stack = style.stack && !joined, size = style.size * size, emojis = style.emojis && emoji)

    companion object {
        /** The best looking one first: words next to each other, then a little smaller, then without the emoji. */
        val ALL = listOf(
            Fit(false, 1f, true, 0f), Fit(true, 1f, true, 0.05f), Fit(true, 0.85f, true, 0.2f), Fit(true, 1f, false, 0.3f), Fit(true, 0.72f, true, 0.4f),
            Fit(true, 0.85f, false, 0.45f), Fit(true, 0.72f, false, 0.6f), Fit(true, 0.6f, false, 1f), Fit(true, 0.5f, false, 1.4f),
        )
    }
}

/** Where a caption goes: how far down, or null for where the person put it, and which of [Fit.ALL] it uses. */
data class Spot(val at: Float?, val fit: Int = 0)

object Faces {
    /** A face that is gone for longer than this counts as a new one, because nothing tells two people apart. */
    private const val GONE_MS = 1_500L
    /** How much worse it is to cover a whole face than to move across the whole picture. */
    private const val COVER = 40f
    /** The same for a part of the picture that the person closed for captions. */
    private const val CLOSED = 400f
    /** What it costs to jump to another place between two captions, and how much less when there is a pause. */
    private const val JUMP = 0.3f
    private const val JUMP_AFTER_PAUSE = 0.05f
    private const val PAUSE_MS = 1_200L
    /** How long a face may be missed before it counts as gone. */
    private const val MISSED_MS = 3_000L

    /** Follows faces from one look at the video to the next by where they are and how big they are. */
    fun follow(looks: List<Pair<Long, List<Box>>>): List<Face> {
        val last = mutableListOf<Face>()
        val all = mutableListOf<Face>()
        var people = 0
        for ((at, boxes) in looks) {
            val free = last.filter { at - it.atMs <= GONE_MS }.toMutableList()
            val now = boxes.sortedByDescending { it.width }.map { box ->
                val same = free.filter { near(it.box, box) }.minByOrNull { distance(it.box, box) }
                if (same != null) free -= same
                Face(same?.person ?: people++, at, box)
            }
            last.removeAll { old -> now.any { it.person == old.person } }
            last += now
            all += now
        }
        return all
    }

    private fun distance(a: Box, b: Box) = hypot((a.left + a.right - b.left - b.right) / 2, (a.top + a.bottom - b.top - b.bottom) / 2)
    private fun near(a: Box, b: Box) = b.width / a.width in 0.5f..2f && distance(a, b) < max(a.width, b.width) * 0.8f

    /** The faces that can be seen during a caption. [everyMs] is the time between two looks at the video. */
    fun during(faces: List<Face>, startMs: Long, endMs: Long, everyMs: Long): List<Face> = faces.filter { it.atMs > startMs - everyMs && it.atMs < endMs + everyMs }

    /** With room for the hair, which is not part of what is found. The chin is. */
    fun whole(b: Box) = Box(b.left - b.width * 0.08f, b.top - b.height * 0.22f, b.right + b.width * 0.08f, b.bottom)

    private fun nearest(faces: List<Face>, atMs: Long): List<Face> {
        val near = faces.minByOrNull { abs(it.atMs - atMs) }?.takeIf { abs(it.atMs - atMs) <= MISSED_MS } ?: return emptyList()
        return faces.filter { it.atMs == near.atMs }
    }

    /** How wide the faces are that fill most of the video: those of the person who talks, not of people in a film clip. */
    private fun usualWidth(faces: List<Face>): Float {
        val sorted = faces.sortedBy { it.box.width }
        var left = sorted.sumOf { (it.box.width * it.box.height).toDouble() } / 2
        return sorted.firstOrNull { left -= it.box.width * it.box.height; left <= 0 }?.box?.width ?: 1f
    }

    /** Small faces count less, so a crowd in a film clip does not push the captions onto the person who talks. */
    private fun weight(face: Face, usual: Float) = (face.box.width / usual).let { it * it }.coerceIn(0.05f, 1f)

    /**
     * Where each caption should sit. [room] tells which part of the picture a caption takes up when it is put at a place
     * with one of [Fit.ALL]. No caption goes onto [closed], and faces in there do not count. Captions that are too tall for
     * the free part become smaller. With [follow], captions move out of the way of a face, as little and as rarely as
     * possible. Without it, all of them share the one place that covers faces the least.
     */
    fun places(cues: List<Cue>, all: List<Face>, everyMs: Long, wanted: Float, follow: Boolean = false, closed: Box? = null, room: (Cue, Float, Int) -> Box): List<Spot> {
        val faces = if (closed == null) all else all.filter { !closed.holds(it.box) }
        if (cues.isEmpty() || faces.isEmpty() && closed == null) return cues.map { Spot(null) }
        val spots = listOf(wanted) + (3..48).map { it * 0.02f }.filter { abs(it - wanted) > 0.005f }
        val usual = usualWidth(faces)
        val fits = cues.map { IntArray(spots.size) }
        val costs = cues.mapIndexed { i, cue ->
            // A face can be missed for a moment, for example behind a hand, so the nearest look counts then.
            val seen = during(faces, cue.startMs, cue.endMs, everyMs).ifEmpty { nearest(faces, (cue.startMs + cue.endMs) / 2) }.map { whole(it.box) to weight(it, usual) }
            val best = FloatArray(spots.size) { Float.MAX_VALUE }
            val open = BooleanArray(spots.size) { true }
            for ((f, fit) in Fit.ALL.withIndex()) {
                for (s in spots.indices) if (open[s]) {
                    val at = if (seen.isEmpty() && closed == null) null else room(cue, spots[s], f)
                    val covered = at?.let { r -> seen.maxOfOrNull { (box, weight) -> box.under(r).let { if (it > 0.005f) (0.1f + it) * weight else 0f } } } ?: 0f
                    val inside = if (at == null || closed == null) 0f else at.under(closed)
                    // Any cover at all counts, and covering more counts more.
                    val over = COVER * covered + if (inside > 0.005f) CLOSED * (0.1f + inside) else 0f
                    val cost = abs(spots[s] - wanted) + fit.cost + over
                    if (cost < best[s]) { best[s] = cost; fits[i][s] = f }
                    // The other ways only look worse once nothing is covered.
                    if (over == 0f) open[s] = false
                }
                if (open.none { it }) break
            }
            best
        }
        fun spot(i: Int, s: Int) = Spot(if (s == 0) null else spots[s], fits[i][s])
        if (!follow) {
            // A longer caption counts for more.
            val best = spots.indices.minBy { s -> cues.indices.sumOf { i -> costs[i][s].toDouble() * (cues[i].endMs - cues[i].startMs).coerceAtLeast(1) } }
            val all = cues.indices.map { spot(it, best) }
            // When one caption has its words next to each other, all of them do, so they look alike.
            return if (all.all { it.fit == 0 }) all else all.map { if (it.fit == 0) it.copy(fit = 1) else it }
        }
        // The cheapest way through all captions, one after the other.
        val from = Array(cues.size) { IntArray(spots.size) }
        var sum = costs[0].copyOf()
        for (i in 1 until cues.size) {
            val jump = if (cues[i].startMs - cues[i - 1].endMs > PAUSE_MS) JUMP_AFTER_PAUSE else JUMP
            sum = FloatArray(spots.size) { s ->
                var best = s
                var least = sum[s]
                for (b in spots.indices) {
                    val cost = sum[b] + if (b == s) 0f else jump + abs(spots[b] - spots[s]) * jump
                    if (cost < least) { least = cost; best = b }
                }
                from[i][s] = best
                least + costs[i][s]
            }
        }
        var at = sum.indices.minBy { sum[it] }
        val chosen = IntArray(cues.size)
        for (i in cues.indices.reversed()) { chosen[i] = at; at = from[i][at] }
        return chosen.mapIndexed(::spot)
    }

    fun toJson(faces: List<Face>) = JSONArray(faces.map { f ->
        JSONArray().put(f.person).put(f.atMs).also { j -> listOf(f.box.left, f.box.top, f.box.right, f.box.bottom).forEach { j.put((it * 1000).roundToInt()) } }
    })

    fun fromJson(j: JSONArray): List<Face> = (0 until j.length()).map { j.getJSONArray(it) }.map { f ->
        fun share(i: Int) = f.getInt(i) / 1000f
        Face(f.getInt(0), f.getLong(1), Box(share(2), share(3), share(4), share(5)))
    }
}
