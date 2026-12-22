package app.sinhalacaptions.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class CoreTest {
    private fun answer(json: Any) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", json.toString())))))).toString()

    /** Runs [block] against a local stand-in for Google that gives these replies in order. */
    private fun <T> withServer(vararg replies: Pair<Int, String>, block: (String, List<JSONObject>) -> T): T {
        val seen = mutableListOf<JSONObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            seen += JSONObject(x.requestBody.readBytes().decodeToString().ifEmpty { "{}" }).put("key", x.requestHeaders.getFirst("x-goog-api-key"))
            val (code, text) = replies[minOf(seen.size, replies.size) - 1]
            val bytes = text.toByteArray()
            x.sendResponseHeaders(code, bytes.size.toLong()); x.responseBody.use { it.write(bytes) }
        }
        server.start()
        try { return block("http://127.0.0.1:${server.address.port}", seen) } finally { server.stop(0) }
    }

    @Test fun linesStayInOrderInsideThePiece() {
        val placed = Timing.place(listOf(RawLine(0.0, 1.5, "අද උදේ ඉඳන්"), RawLine(1.0, 2.0, "A/L result pass"), RawLine(2.0, 2.0, "x")), 60_000, 10_000)
        assertEquals(listOf(60_000L to 61_000L, 61_000L to 62_000L, 62_000L to 62_250L), placed.map { it.startMs to it.endMs })
    }

    @Test fun clockThatRunsLongIsScaledBack() {
        val placed = Timing.place(listOf(RawLine(0.0, 10.0, "a"), RawLine(10.0, 20.0, "b")), 0, 10_000)
        assertEquals(5_000, placed[1].startMs); assertEquals(10_000, placed[1].endMs)
    }

    @Test fun activeWordMovesThroughTheLine() {
        val c = Caption(1000, 2000, "අද උදේ ඉඳන්")
        assertEquals(listOf(0, 1, 2), listOf(1000L, 1500L, 1999L).map { Timing.activeWord(c, it) })
        assertNull(Timing.at(listOf(c), 2000)); assertEquals(c, Timing.at(listOf(c), 1000))
    }

    @Test fun splitsAtQuietMoment() {
        val pcm = ShortArray(100 * SPEECH_RATE) { 5000 }
        for (i in 50 * SPEECH_RATE until 51 * SPEECH_RATE) pcm[i] = 0
        val pieces = Audio.split(pcm)
        assertEquals(2, pieces.size)
        assertTrue(pieces[0].lengthMs in 50_000..51_000)
        assertEquals(pieces[0].to, pieces[1].from); assertEquals(pcm.size, pieces[1].to)
    }

    @Test fun resamplesToTheRightLength() {
        for (rate in listOf(8000, 16000, 44100, 48000)) {
            val b = SpeechBuffer(); b.addSilence(500)
            repeat(rate * 2) { b.add(1000.0, rate) }
            assertTrue(b.size in 39_998..40_002, "$rate gave ${b.size}")
            assertEquals(1000, b.samples()[20_000].toInt())
        }
        assertEquals(44 + 2 * 100, Audio.wav(ShortArray(100), Piece(0, 100)).size)
    }

    @Test fun listensThenChecks() = withServer(
        200 to answer(JSONObject("""{"lines":[{"start":0.1,"end":1,"text":"ඒ ලෙවල් රිසල්ට්"}]}""")),
        200 to answer(JSONObject("""{"lines":[{"id":0,"text":"A/L result","doubts":["result"]}]}""")),
    ) { url, seen ->
        val g = Gemini("k", "m", url)
        val lines = Timing.place(g.listen(ByteArray(4), "exam"), 0, 5000)
        val fixed = g.check(ByteArray(4), lines + Caption(1000, 2000, "මග හැරුණු"), Topic("Exams", listOf("A/L")))
        assertEquals("ඒ ලෙවල් රිසල්ට්", fixed[0].heard); assertEquals("A/L result", fixed[0].text)
        assertEquals(listOf("result"), fixed[0].doubts)
        assertEquals(listOf("මග", "හැරුණු"), fixed[1].doubts, "a skipped line keeps its text and is marked")
        assertEquals("k", seen[0].getString("key"))
        assertTrue(seen[1].toString().contains("Exams"))
    }

    @Test fun waitsWhenBusyThenGoesOn() = withServer(
        503 to "{}", 429 to """{"error":{"details":[{"retryDelay":"7s"}]}}""", 200 to answer(JSONObject("""{"topic":"t","words":["a"]}""")),
    ) { url, _ ->
        val waits = mutableListOf<Long>()
        assertEquals(Topic("t", listOf("a")), Gemini("k", "m", url, { waits += it }).findTopic("x", ""))
        assertEquals(listOf(5_000L, 8_000L), waits)
    }

    @Test fun explainsErrorsThatWaitingCannotFix() {
        for ((reply, words) in listOf(
            (400 to """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""") to "not valid",
            (429 to """{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}""") to "today's free limit",
            (404 to "{}") to "not available", (200 to """{"promptFeedback":{"blockReason":"OTHER"}}""") to "did not answer",
        )) withServer(reply) { url, _ ->
            val e = assertFailsWith<CaptionException> { Gemini("k", "m", url, { fail("should not wait") }).findTopic("x", "") }
            assertContains(e.message!!, words)
        }
    }

    @Test fun checksTheKeyBeforeSavingIt() {
        withServer(200 to "{}") { url, seen -> Gemini("good", "m", url).checkKey(); assertEquals("good", seen[0].getString("key")) }
        withServer(400 to """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""") { url, _ ->
            assertContains(assertFailsWith<CaptionException> { Gemini("bad", "m", url).checkKey() }.message!!, "does not recognise")
        }
    }

    @Test fun offersOnlyNewerVersionsAndRejectsDamagedDownloads() {
        val apk = "app contents"
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(apk.toByteArray()).joinToString("") { "%02x".format(it) }
        fun latest(hash: String) = """{"versionCode":3,"versionName":"0.3","notes":"n","apk":"app.apk","sha256":"$hash"}"""
        val file = java.io.File.createTempFile("update", ".apk")
        withServer(200 to latest(sha), 200 to latest(sha), 200 to apk) { url, _ ->
            assertNull(Updates.newer("$url/latest.json", 3))
            val r = Updates.newer("$url/latest.json", 2)!!
            assertEquals("$url/app.apk", r.apkUrl)
            Updates.download(r, file) {}
            assertEquals(apk, file.readText())
        }
        withServer(200 to latest("00"), 200 to apk) { url, _ ->
            val r = Updates.newer("$url/latest.json", 2)!!
            assertFailsWith<CaptionException> { Updates.download(r, file) {} }
            assertFalse(file.exists())
        }
        withServer(404 to "") { url, _ -> assertFailsWith<CaptionException> { Updates.newer(url, 1) } }
    }

    @Test fun savedWorkComesBackTheSame() {
        val d = Draft("content://v", "h", "t", "a, b", listOf(Piece(0, 5), Piece(5, 9)), listOf(1, 1),
            listOf(Caption(0, 1, "අද", "අද video", listOf("අද")), Caption(1, 2, "x")))
        assertEquals(d, Draft.fromJson(d.toJson()))
    }

    /** Saves the real requests so they can be compared with what Google accepts. */
    @Test fun writesSampleRequests() {
        val dir = Files.createDirectories(Path.of("build/requests"))
        val wav = Audio.wav(ShortArray(1600), Piece(0, 1600))
        mapOf(
            "listen" to Gemini.requestBody(Prompts.listen("film"), wav, Prompts.linesSchema),
            "topic" to Gemini.requestBody(Prompts.topic("t", ""), null, Prompts.topicSchema),
            "check" to Gemini.requestBody(Prompts.check(listOf(Caption(0, 1, "අද")), Topic("a", listOf("b"))), wav, Prompts.checkSchema),
        ).forEach { (n, j) -> Files.writeString(dir.resolve("$n.json"), j.toString()) }
    }
}
