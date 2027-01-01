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

    /** With room for the hair and the chin, which are not part of what is found. */
    fun whole(b: Box) = Box(b.left - b.width * 0.08f, b.top - b.height * 0.22f, b.right + b.width * 0.08f, b.bottom + b.height * 0.08f)

    /**
     * How far down each caption should sit, or null where it can stay at [wanted]. [room] tells which part of the
     * picture a caption takes up when it is put at a place. No caption goes onto [closed], and faces in there do not count.
     * With [follow], captions move out of the way of a face, as little and as rarely as possible. Without it, all of them
     * share the one place that covers faces the least.
     */
    fun places(cues: List<Cue>, all: List<Face>, everyMs: Long, wanted: Float, follow: Boolean = false, closed: Box? = null, room: (Cue, Float) -> Box): List<Float?> {
        val faces = if (closed == null) all else all.filter { !closed.holds(it.box) }
        if (cues.isEmpty() || faces.isEmpty() && closed == null) return cues.map { null }
        val spots = listOf(wanted) + (2..32).map { it * 0.03f }.filter { abs(it - wanted) > 0.01f }
        val costs = cues.map { cue ->
            val seen = during(faces, cue.startMs, cue.endMs, everyMs).map { whole(it.box) }
            FloatArray(spots.size) { s ->
                val at = if (seen.isEmpty() && closed == null) null else room(cue, spots[s])
                val covered = at?.let { r -> seen.maxOfOrNull { it.under(r) } } ?: 0f
                val inside = if (at == null || closed == null) 0f else at.under(closed)
                // Any cover at all counts, and covering more counts more.
                abs(spots[s] - wanted) + (if (covered > 0.005f) COVER * (0.1f + covered) else 0f) + if (inside > 0.005f) CLOSED * (0.1f + inside) else 0f
            }
        }
        if (!follow) {
            // A longer caption counts for more.
            val best = spots.indices.minBy { s -> cues.indices.sumOf { i -> costs[i][s].toDouble() * (cues[i].endMs - cues[i].startMs).coerceAtLeast(1) } }
            return cues.map { if (best == 0) null else spots[best] }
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
        return chosen.map { if (it == 0) null else spots[it] }
    }

    fun toJson(faces: List<Face>) = JSONArray(faces.map { f ->
        JSONArray().put(f.person).put(f.atMs).also { j -> listOf(f.box.left, f.box.top, f.box.right, f.box.bottom).forEach { j.put((it * 1000).roundToInt()) } }
    })

    fun fromJson(j: JSONArray): List<Face> = (0 until j.length()).map { j.getJSONArray(it) }.map { f ->
        fun share(i: Int) = f.getInt(i) / 1000f
        Face(f.getInt(0), f.getLong(1), Box(share(2), share(3), share(4), share(5)))
    }
}
