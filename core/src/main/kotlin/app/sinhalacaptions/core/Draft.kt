package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONObject

/** Everything needed to carry on later. [counts] says how many captions belong to each piece of sound. */
data class Draft(
    val video: String,
    val hint: String,
    val topic: String,
    val words: String,
    val pieces: List<Piece>,
    val counts: List<Int>,
    val captions: List<Caption>,
) {
    fun toJson(): String = JSONObject()
        .put("video", video).put("hint", hint).put("topic", topic).put("words", words)
        .put("pieces", JSONArray(pieces.zip(counts).map { (p, n) -> JSONObject().put("from", p.from).put("to", p.to).put("lines", n) }))
        .put("captions", JSONArray(captions.map {
            JSONObject().put("start", it.startMs).put("end", it.endMs).put("heard", it.heard).put("text", it.text)
                .put("doubts", JSONArray(it.doubts))
        }))
        .toString()

    companion object {
        fun fromJson(text: String): Draft {
            val json = JSONObject(text)
            val pieces = json.getJSONArray("pieces").objects()
            return Draft(
                json.getString("video"), json.getString("hint"), json.getString("topic"), json.getString("words"),
                pieces.map { Piece(it.getInt("from"), it.getInt("to")) }, pieces.map { it.getInt("lines") },
                json.getJSONArray("captions").objects().map {
                    Caption(it.getLong("start"), it.getLong("end"), it.getString("heard"), it.getString("text"),
                        it.getJSONArray("doubts").strings())
                },
            )
        }
    }
}
