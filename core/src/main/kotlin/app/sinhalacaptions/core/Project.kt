package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONObject

/** One video and everything done to it. */
data class Project(
    val id: String,
    val name: String,
    val video: String,
    val createdAt: Long,
    val durationMs: Long,
    val hint: String = "",
    val topic: String = "",
    val names: String = "",
    val checked: Boolean = false,
    val words: List<Word> = emptyList(),
    val style: Style = Style(),
    val sounds: List<Sound> = emptyList(),
    /** Whether the sounds that match the words are heard. */
    val autoSounds: Boolean = false,
    /** True once important words, emojis and sounds have been suggested for these words. */
    val decorated: Boolean = false,
    val english: List<English> = emptyList(),
    /** Whether captions move away from faces. */
    val avoidFaces: Boolean = false,
    /** The faces in the video, or null when nobody has looked for them yet. */
    val faces: List<Face>? = null,
    /** People whose faces may be covered. */
    val ignored: Set<Int> = emptySet(),
    /** Whether captions may change their place during the video to get away from a face. */
    val follow: Boolean = false,
    /** A part of the picture where captions never go, such as a trailer at the top. */
    val closed: Box? = null,
) {
    val heard get() = sounds.filter { !it.auto || autoSounds }

    fun toJson(): String = JSONObject()
        .put("id", id).put("name", name).put("video", video).put("createdAt", createdAt).put("durationMs", durationMs)
        .put("hint", hint).put("topic", topic).put("names", names).put("checked", checked).put("style", style.toJson())
        .put("words", JSONArray(words.map {
            JSONArray().put(it.text).put(it.startMs).put(it.endMs).put(it.line).put(it.unsure).put(it.strong).put(it.emoji)
        }))
        .put("sounds", JSONArray(sounds.map { it.toJson() })).put("autoSounds", autoSounds).put("decorated", decorated)
        .put("english", JSONArray(english.map { JSONArray().put(it.from).put(it.to).put(it.text) }))
        .put("avoidFaces", avoidFaces).put("ignored", JSONArray(ignored.toList()))
        .put("follow", follow).put("made", MADE)
        .also { j -> faces?.let { j.put("faces", Faces.toJson(it)) }; closed?.let { j.put("closed", it.toJson()) } }
        .toString()

    companion object {
        /** Goes up when projects from older versions need a change to get something new. */
        private const val MADE = 1

        fun fromJson(text: String): Project {
            val j = JSONObject(text)
            val words = j.getJSONArray("words")
            return Project(
                j.getString("id"), j.getString("name"), j.getString("video"), j.getLong("createdAt"), j.getLong("durationMs"),
                j.optString("hint"), j.optString("topic"), j.optString("names"), j.optBoolean("checked"),
                (0 until words.length()).map { i ->
                    words.getJSONArray(i).let { Word(it.getString(0), it.getLong(1), it.getLong(2), it.getInt(3), it.getBoolean(4), it.optBoolean(5), it.optString(6)) }
                },
                Style.fromJson(j.getJSONObject("style")),
                j.optJSONArray("sounds")?.objects().orEmpty().map(Sound::fromJson), j.optBoolean("autoSounds"), j.optBoolean("decorated"),
                j.optJSONArray("english")?.let { a -> (0 until a.length()).map { a.getJSONArray(it) } }.orEmpty().map { English(it.getInt(0), it.getInt(1), it.getString(2)) },
                // Before 0.6.6, keeping off a trailer did not keep captions off the face below it.
                j.optBoolean("avoidFaces") || j.optInt("made") < 1 && j.has("closed"), j.optJSONArray("faces")?.let(Faces::fromJson),
                // A tap on the video could leave a face out without a word about it.
                j.optJSONArray("ignored")?.takeIf { j.optInt("made") >= 1 }?.let { a -> (0 until a.length()).map(a::getInt).toSet() }.orEmpty(),
                j.optBoolean("follow"), j.optJSONArray("closed")?.let(Box::fromJson),
            )
        }
    }
}
