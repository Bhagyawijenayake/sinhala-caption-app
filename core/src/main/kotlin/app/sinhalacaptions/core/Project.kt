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
) {
    fun toJson(): String = JSONObject()
        .put("id", id).put("name", name).put("video", video).put("createdAt", createdAt).put("durationMs", durationMs)
        .put("hint", hint).put("topic", topic).put("names", names).put("checked", checked).put("style", style.toJson())
        .put("words", JSONArray(words.map {
            JSONArray().put(it.text).put(it.startMs).put(it.endMs).put(it.line).put(it.unsure)
        }))
        .toString()

    companion object {
        fun fromJson(text: String): Project {
            val j = JSONObject(text)
            val words = j.getJSONArray("words")
            return Project(
                j.getString("id"), j.getString("name"), j.getString("video"), j.getLong("createdAt"), j.getLong("durationMs"),
                j.optString("hint"), j.optString("topic"), j.optString("names"), j.optBoolean("checked"),
                (0 until words.length()).map { i ->
                    words.getJSONArray(i).let { Word(it.getString(0), it.getLong(1), it.getLong(2), it.getInt(3), it.getBoolean(4)) }
                },
                Style.fromJson(j.getJSONObject("style")),
            )
        }
    }
}
