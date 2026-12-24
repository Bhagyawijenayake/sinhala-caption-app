package app.sinhalacaptions.core

import org.json.JSONObject
import kotlin.math.abs

/** A sound that comes with the app. [syncMs] is the moment inside it that should meet the word. [use] is for Gemini. */
data class Effect(val id: String, val label: String, val lengthMs: Long, val syncMs: Long, val use: String)

/**
 * A sound placed in the video. [effect] is one of [Effects], or the path of the person's own file. [atMs] is when it
 * should be heard, so an effect with a run-up starts a little before. [auto] sounds were chosen to match a word.
 */
data class Sound(val id: Long, val effect: String, val label: String, val atMs: Long, val volume: Float, val lengthMs: Long, val auto: Boolean) {
    val own get() = '/' in effect
    val startMs get() = atMs - (Effects.byId[effect]?.syncMs ?: 0)
    val endMs get() = startMs + lengthMs

    fun toJson(): JSONObject = JSONObject().put("id", id).put("effect", effect).put("label", label).put("at", atMs)
        .put("volume", volume.toDouble()).put("length", lengthMs).put("auto", auto)

    companion object {
        fun fromJson(j: JSONObject) = Sound(j.getLong("id"), j.getString("effect"), j.getString("label"), j.getLong("at"),
            j.getDouble("volume").toFloat(), j.getLong("length"), j.getBoolean("auto"))
    }
}

/** What Gemini suggests to make the captions livelier. The numbers are positions of words in the video. */
data class Extras(val strong: Set<Int>, val emojis: Map<Int, String>, val sounds: Map<Int, String>)

/** The sounds that come with the app. All are from SFX Kit by Wyzowl, which is in the public domain (CC0). */
object Effects {
    val GROUPS: List<Pair<String, List<Effect>>> = listOf(
        "Quick" to listOf(
            Effect("pop", "Pop", 60, 11, "something appears, a new point"),
            Effect("bubble", "Bubble", 208, 11, "something cute or small"),
            Effect("snap", "Finger snap", 125, 15, "instantly, easily, just like that"),
            Effect("clap", "Clap", 149, 9, "one clap, attention"),
            Effect("click", "Click", 92, 9, "click, button, app, website"),
            Effect("typing", "Typing", 730, 0, "typing, writing, message, code"),
            Effect("camera", "Camera", 184, 10, "photo, picture, camera, selfie"),
            Effect("ding", "Ding", 1064, 0, "an idea, an important word, a fact"),
            Effect("knock", "Knock", 128, 12, "knock, door"),
            Effect("page", "Page turn", 540, 0, "book, page, next chapter"),
        ),
        "Moves" to listOf(
            Effect("whoosh", "Whoosh", 517, 209, "going, coming, moving on"),
            Effect("fast", "Fast whoosh", 252, 92, "fast, speed, sudden change"),
            Effect("zip", "Zip", 349, 233, "quick small movement"),
            Effect("boing", "Boing", 899, 0, "jump, bounce, silly moment"),
            Effect("spin", "Spin", 1138, 7, "turning, spinning, again and again"),
            Effect("poof", "Poof", 620, 26, "vanishes, magic, gone"),
            Effect("zoom", "Zoom", 566, 489, "look closer, come nearer"),
            Effect("splash", "Splash", 673, 13, "water, sea, swimming, rain"),
        ),
        "Big" to listOf(
            Effect("boom", "Boom", 1693, 47, "shock, huge news, big reveal"),
            Effect("hit", "Hit", 300, 10, "hit, crash, fight, fall"),
            Effect("drum", "Big drum", 2178, 11, "dramatic moment, film title"),
            Effect("thunder", "Thunder", 3813, 11, "storm, danger, fear"),
            Effect("riser", "Riser", 1216, 984, "suspense just before a reveal"),
            Effect("bass", "Bass drop", 683, 11, "cool or powerful statement"),
            Effect("drop", "Deep drop", 1175, 21, "bad surprise, sinking feeling"),
        ),
        "Happy" to listOf(
            Effect("correct", "Correct", 987, 0, "right, yes, correct, done"),
            Effect("tada", "Ta-da", 524, 0, "win, success, finished"),
            Effect("sparkle", "Sparkle", 1105, 11, "beautiful, new, clean, dream"),
            Effect("applause", "Applause", 2938, 0, "congratulations, thanks, great work"),
            Effect("popper", "Party popper", 953, 10, "party, birthday, celebration"),
            Effect("firework", "Firework", 3334, 989, "new year, huge celebration"),
        ),
        "Sad and funny" to listOf(
            Effect("sad", "Sad bells", 1318, 0, "sad, sorry, lost"),
            Effect("womp", "Womp", 535, 0, "a joke that fails, disappointment"),
            Effect("fail", "Deflate", 541, 2, "giving up, tired, fail"),
            Effect("wrong", "Wrong", 905, 0, "wrong, mistake, no"),
        ),
        "Things" to listOf(
            Effect("money", "Money", 912, 93, "money, price, buy, sell, salary"),
            Effect("phone", "Phone", 2079, 0, "phone, call"),
            Effect("message", "Message", 607, 41, "message, comment, notification"),
            Effect("clock", "Clock", 2534, 0, "time, waiting, hurry, late"),
            Effect("alarm", "Alarm", 2314, 0, "morning, wake up, alarm"),
            Effect("doorbell", "Doorbell", 1712, 0, "someone arrives, home, visitor"),
        ),    )
    val byId = GROUPS.flatMap { it.second }.associateBy { it.id }

    /** Quiet enough to leave the voice clear. */
    const val AUTO_VOLUME = 0.45f
    const val OWN_VOLUME = 0.7f
    private const val AUTO_GAP_MS = 1500L

    /** Puts the suggestions on the words. Sounds that the person placed stay, and older automatic ones are replaced. */
    fun apply(project: Project, extras: Extras): Project {
        val words = project.words.mapIndexed { i, w -> w.copy(strong = i in extras.strong, emoji = extras.emojis[i].orEmpty()) }
        var id = (project.sounds.maxOfOrNull { it.id } ?: 0) + 1
        var last = Long.MIN_VALUE / 2
        val auto = extras.sounds.toSortedMap().mapNotNull { (i, name) ->
            val at = words[i].startMs
            val effect = byId[name]
            // Sounds that pile up are only noise.
            if (effect == null || at - last < AUTO_GAP_MS) null
            else { last = at; Sound(id++, name, effect.label, at, AUTO_VOLUME, effect.lengthMs, true) }
        }
        return project.copy(words = words, sounds = (project.sounds.filter { !it.auto } + auto).sortedBy { it.atMs }, decorated = true)
    }

    /** Moves the automatic sounds along when their words get new times. [new] has the same words as [old]. */
    fun follow(sounds: List<Sound>, old: List<Word>, new: List<Word>): List<Sound> = sounds.map { s ->
        if (!s.auto || old.isEmpty() || old.size != new.size) return@map s
        val i = old.indices.minBy { abs(old[it].startMs - s.atMs) }
        s.copy(atMs = maxOf(0, s.atMs + new[i].startMs - old[i].startMs))
    }.sortedBy { it.atMs }
}
