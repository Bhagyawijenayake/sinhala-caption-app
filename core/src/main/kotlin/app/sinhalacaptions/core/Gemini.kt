package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** True for one emoji and nothing else. */
fun isEmoji(text: String): Boolean {
    val points = text.codePoints().toArray()
    return points.size in 1..8 && points.any { it >= 0x2190 } && points.all {
        it >= 0x1F000 || it in 0x2190..0x2BFF || it == 0x200D || it == 0xFE0F || it == 0x20E3 || (points.last() == 0x20E3 && it in 0x23..0x39)
    }
}

/** An error whose message can be shown to the person as it is. */
class CaptionException(message: String) : Exception(message)

/**
 * Asks Gemini, with the first of [keys] and [models] that works. A later key is only for when the one before it has
 * stopped working. It is never used to get around a free limit. Each model has its own free limit, so when one model's
 * limit for the day is used up, the next one goes on.
 */
class Gemini(
    private val keys: List<String>,
    private val models: List<String>,
    private val baseUrl: String = GOOGLE,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val onWait: (String) -> Unit = {},
    private val onDeadKey: (String) -> Unit = {},
    private val onModel: (String) -> Unit = {},
    /** False gives up after one short wait when Google is busy. */
    private val patient: Boolean = true,
) {
    private var key = keys.first()
    private var model = models.first()
    @Volatile private var stopped = false
    @Volatile private var asking: HttpURLConnection? = null

    /**
     * Ends the request that is running now, and allows no more. Interrupting the thread is not enough: a request that
     * waits for its answer does not notice it, or reports it as a lost connection, which would then be tried again.
     */
    fun stop() {
        stopped = true
        asking?.disconnect()
    }

    /** Step 1: write down what is said, in short timed lines. */
    fun listen(wav: ByteArray, hint: String): List<RawLine> {
        val answer = ask(Prompts.listen(hint), wav, Prompts.linesSchema)
        return answer.getJSONArray("lines").objects().map {
            RawLine(it.getDouble("start"), it.getDouble("end"), it.getString("text"))
        }
    }

    /** Step 2: work out what the video is about, and which names and terms belong to it. */
    fun findTopic(transcript: String, hint: String): Topic {
        val answer = ask(Prompts.topic(transcript, hint), null, Prompts.topicSchema)
        return Topic(answer.getString("topic"), answer.getJSONArray("words").strings())
    }

    /** Step 3: listen again with the topic in mind. Lines keep their timing; only words change. */
    fun check(wav: ByteArray, lines: List<Caption>, topic: Topic, known: List<Correction> = emptyList()): List<Caption> {
        if (lines.isEmpty()) return lines
        val answer = ask(Prompts.check(lines, topic, known), wav, Prompts.checkSchema)
        val fixed = answer.getJSONArray("lines").objects().associateBy { it.getInt("id") }
        return lines.mapIndexed { i, line ->
            val text = fixed[i]?.optString("text")?.trim().orEmpty()
            // A line the check skipped was not confirmed, so it is marked for the person instead.
            if (text.isEmpty()) line.copy(doubts = Words.split(line.text))
            else line.copy(text = text, doubts = fixed.getValue(i).optJSONArray("doubts")?.strings().orEmpty())
        }
    }

    /** Step 4: suggests important words, emojis and sounds. Only the text is sent. Anything odd in the answer is left out. */
    fun suggest(words: List<Word>, topic: Topic): Extras {
        val answer = ask(Prompts.extras(words, topic), null, Prompts.extrasSchema)
        fun list(name: String) = answer.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().filter { it.optInt("id", -1) in words.indices }
        val strong = answer.optJSONArray("strong")?.let { a -> (0 until a.length()).map { a.optInt(it, -1) } }.orEmpty().filter { it in words.indices }
        return Extras(
            // When nearly every word stands out, none does.
            if (strong.size > words.size / 2 + 1) emptySet() else strong.toSet(),
            list("emojis").associate { it.getInt("id") to it.optString("emoji").trim() }.filterValues(::isEmoji),
            list("sounds").associate { it.getInt("id") to it.optString("sound") }.filterValues { it in Effects.byId },
        )
    }

    /** Writes English sentences for the captions. Only the text is sent. */
    fun english(words: List<Word>, topic: Topic): List<English> {
        val ids = words.map { it.line }.distinct().sorted()
        val lines = Words.toLines(words)
        return ids.indices.chunked(Translation.LINES).flatMap { part ->
            val here = part.map { ids[it] }
            val answer = ask(Prompts.english(part.map { lines[it] }, here, topic), null, Prompts.englishSchema)
            Translation.clean(answer.getJSONArray("subtitles").objects().map { English(it.getInt("from"), it.getInt("to"), it.optString("text")) }, here.toSet())
        }
    }

    /** Asks Google whether the key works. This does not use up any of the free caption limit. */
    fun checkKey() {
        val (code, text) = try {
            get("$baseUrl/models?pageSize=1")
        } catch (e: IOException) {
            throw CaptionException("Could not reach Google. Check your internet connection.")
        }
        if (code == 200) return
        if (code >= 500 || code == 429) throw CaptionException("Google is busy. Please try again in a minute.")
        if (code == 400 && text.contains("API_KEY_INVALID")) throw CaptionException(
            "Google does not recognise this key. Copy the whole key again and paste it here."
        )
        val detail = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault("")
        throw CaptionException("Google did not accept this key ($code). $detail".trim())
    }

    private fun get(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("x-goog-api-key", key)
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            return code to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            connection.disconnect()
        }
    }

    private fun ask(prompt: String, wav: ByteArray?, schema: JSONObject): JSONObject {
        val body = requestBody(prompt, wav, schema).toString().toByteArray()
        var busyTries = 0
        var badAnswers = 0
        while (true) {
            if (stopped) throw InterruptedException()
            val (code, text) = try {
                post(body)
            } catch (e: IOException) {
                0 to ""
            }
            if (stopped) throw InterruptedException()
            if (code == 200) {
                try {
                    return parseAnswer(text)
                } catch (e: JSONException) {
                    if (++badAnswers >= 3) throw CaptionException("Gemini's answer could not be read. Please try again.")
                    continue
                }
            }
            if (isDeadKey(code, text)) {
                val next = keys.getOrNull(keys.indexOf(key) + 1)
                onDeadKey(key)
                key = next ?: throw CaptionException("Google no longer accepts your Gemini key. Please add a new one.")
                continue
            }
            if (code == 404 || code == 429 && text.contains("PerDay")) {
                val next = models.getOrNull(models.indexOf(model) + 1)
                if (next != null) {
                    model = next
                    busyTries = 0
                    onModel(next)
                    continue
                }
            }
            if (!patient && busyTries >= 1) throw CaptionException("Google is busy. Please try again later.")
            val waitMs = waitFor(code, text, busyTries++)
            val why = when (code) {
                0 -> "No connection"
                429 -> "Free limit reached for this minute"
                else -> "Google is busy"
            }
            onWait("$why.")
            sleep(waitMs)
        }
    }

    /** The key itself is wrong, deleted, expired or blocked. Reaching a limit is something else. */
    private fun isDeadKey(code: Int, text: String) =
        code == 401 || code == 403 || code == 400 && (text.contains("API_KEY_INVALID") || text.contains("API key expired"))

    private fun waitFor(code: Int, text: String, tries: Int): Long {
        if (code == 429) {
            if (text.contains("PerDay")) throw CaptionException(
                "Today's free limit is used up. The finished parts are saved, so you can go on from there tomorrow, or choose another model in Settings."
            )
            if (tries >= 10) throw CaptionException("The free limit is still reached. Please try again later.")
            val asked = Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
            return ((asked ?: 30.0) * 1000).toLong().coerceIn(1_000, 120_000) + 1_000
        }
        if (code == 0 || code >= 500) {
            if (tries >= 20) throw CaptionException(
                if (code == 0) "Could not reach Google. Check your internet connection."
                else "Google is too busy right now. Please try again later."
            )
            // Short waits at first, then every two minutes, for about half an hour in all.
            return minOf(120_000L, 5_000L shl minOf(tries, 5))
        }
        if (code == 404) throw CaptionException("The model $model is not available. Choose another model.")
        val detail = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault("")
        throw CaptionException("Gemini refused the request ($code). $detail".trim())
    }

    private fun post(body: ByteArray): Pair<Int, String> {
        val connection = URL("$baseUrl/models/$model:generateContent").openConnection() as HttpURLConnection
        asking = connection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 30_000
            connection.readTimeout = 300_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            return code to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            asking = null
            connection.disconnect()
        }
    }

    companion object {
        const val GOOGLE = "https://generativelanguage.googleapis.com/v1beta"

        fun requestBody(prompt: String, wav: ByteArray?, schema: JSONObject): JSONObject {
            val parts = JSONArray()
            if (wav != null) parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", "audio/wav").put("data", Base64.getEncoder().encodeToString(wav))
                )
            )
            parts.put(JSONObject().put("text", prompt))
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema)
                )
        }

        fun parseAnswer(response: String): JSONObject {
            val candidate = JSONObject(response).optJSONArray("candidates")?.optJSONObject(0)
                ?: throw CaptionException("Gemini did not answer for this video. It may have been blocked by its safety rules.")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")?.objects().orEmpty()
            val text = parts.filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
            if (text.isBlank()) {
                val reason = candidate.optString("finishReason", "UNKNOWN")
                if (reason == "STOP") throw JSONException("empty answer")
                throw CaptionException("Gemini stopped without an answer ($reason).")
            }
            return JSONObject(text)
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
internal fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it).trim() }.filter { it.isNotEmpty() }
