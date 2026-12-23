package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Keeps each finished part of the work on the phone until all of it is done. If a free limit is reached or the app
 * is closed in the middle, the finished parts are not sent to Google again.
 */
class Parts(private val file: File) {
    private val saved = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }

    fun topic(key: String, make: () -> Topic): Topic {
        saved.optJSONObject(key)?.let { return Topic(it.getString("topic"), it.getJSONArray("words").strings()) }
        return make().also {
            saved.put(key, JSONObject().put("topic", it.summary).put("words", JSONArray(it.words)))
            file.writeText(saved.toString())
        }
    }

    fun lines(key: String, make: () -> List<Caption>): List<Caption> {
        saved.optJSONArray(key)?.let { old ->
            return old.objects().map { Caption(it.getLong("start"), it.getLong("end"), it.getString("text"), doubts = it.getJSONArray("doubts").strings()) }
        }
        return make().also { made ->
            saved.put(key, JSONArray(made.map {
                JSONObject().put("start", it.startMs).put("end", it.endMs).put("text", it.text).put("doubts", JSONArray(it.doubts))
            }))
            file.writeText(saved.toString())
        }
    }

    fun clear() { file.delete() }
}
