package app.sinhalacaptions.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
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

    private val spoken = Words.fromLines(listOf(
        Caption(0, 2000, "අද උදේ ඉඳන් A/L"), Caption(2000, 3500, "result pass වෙච්ච", doubts = listOf("pass")), Caption(5000, 6000, "video මං"),
    ))

    @Test fun wordsShareTheTimeOfTheirLine() {
        assertEquals(9, spoken.size)
        assertEquals(0, spoken.first().startMs); assertEquals(2000, spoken[3].endMs); assertEquals(2000, spoken[4].startMs)
        assertTrue(spoken.zipWithNext().all { (a, b) -> a.endMs <= b.startMs && a.startMs < a.endMs })
        assertEquals(listOf("pass"), spoken.filter { it.unsure }.map { it.text })
    }

    @Test fun captionsRegroupByWordsAtATime() {
        assertEquals(listOf(4, 3, 2), Words.group(spoken, Words.AUTO).map { it.words.size })
        assertEquals(listOf(2, 2, 3, 2), Words.group(spoken, 3).map { it.words.size }, "seven words, a pause, then two")
        assertEquals(List(9) { 1 }, Words.group(spoken, 1).map { it.words.size })
        for (n in 0..6) {
            val cues = Words.group(spoken, n)
            assertEquals(spoken, cues.flatMap { it.words }); assertTrue(cues.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })
        }
        val cues = Words.group(spoken, 3)
        assertEquals(cues[1], Words.at(cues, cues[1].startMs)); assertNull(Words.at(cues, 4500)); assertNull(Words.at(cues, 6000))
        assertEquals(2, cues[2].activeWord(cues[2].endMs - 1))
    }

    @Test fun editingChangesOnlyThatCaption() {
        val cues = Words.group(spoken, 3)
        val same = Words.edit(spoken, cues[2], "result fail වෙච්ච")
        assertEquals("fail", same[5].text); assertFalse(same[5].unsure); assertEquals(spoken[5].startMs, same[5].startMs)
        val longer = Words.edit(spoken, cues[1], "ඉඳන් මගේ A/L exam")
        assertEquals(11, longer.size); assertEquals(spoken.last(), longer.last())
        assertEquals(cues[1].startMs, longer[2].startMs); assertEquals(cues[1].words.last().endMs, longer[5].endMs)
        assertEquals(7, Words.edit(spoken, cues[0], " ").size)
        assertEquals(listOf("අද උදේ ඉඳන් A/L", "result pass වෙච්ච", "video මං"), Words.toLines(spoken).map { it.text })
    }

    @Test fun singlishBecomesSinhala() {
        for ((typed, sinhala) in mapOf(
            "ayubowan" to "ආයුබෝවන්", "mama" to "මම", "aayuboowan" to "ආයුබෝවන්", "krama" to "ක්\u200dරම", "vidhyaa" to "විද්\u200dයා",
            "potha" to "පොත", "gaama" to "ගාම", "sangiithaya" to "සංගීතය", "mangala" to "මංගල", "Kaema" to "කැම", "A/L" to "A/L", "2026" to "2026", "අද" to "අද", "mama." to "මම.",
            "rata" to "රට", "wathura" to "වතුර", "amma" to "අම්ම", "kaemathi" to "කැමති",
        )) assertEquals(sinhala, Singlish.word(typed), typed)
        assertEquals("මම අද", Singlish.text("mama ada"))
        for (w in listOf("video", "Phone", "subscribe!")) assertTrue(Singlish.staysEnglish(w), w)
        for (w in listOf("mama", "eka", "lassanai", "one", "api", "me")) assertFalse(Singlish.staysEnglish(w), w)
        assertTrue(Singlish.staysEnglish("Akuru", setOf("akuru")))
    }

    @Test fun removesOnlyThinkingSounds() {
        for (w in listOf("um", "Uhh,", "umm", "hmm", "අ", "අහ්", "අම්...", "ම්ම්", "හ්ම්", "ආහ්", "අාා")) assertTrue(Fillers.isFiller(w), w)
        for (w in listOf("ආ", "ඒ", "ම", "මම", "අපි", "අම්මා", "එක", "hey", "me", "oh", "ඉතින්", "A", "ඔව්", "මම්", "2")) assertFalse(Fillers.isFiller(w), w)
        val words = Words.fromLines(listOf(Caption(0, 900, "අ අද umm"), Caption(1000, 1500, "ම්ම්"), Caption(2000, 3000, "ලස්සන video")))
        val left = Fillers.remove(words)
        assertEquals(3, Fillers.count(words)); assertEquals(listOf("අද", "ලස්සන", "video"), left.map { it.text })
        assertEquals(words[1], left[0])
    }

    @Test fun remembersCorrections() {
        val made = Corrections.between(Words.split("මේ මාවල් film එක iphone. බලන්න"), Words.split("මේ Marvel film එක iPhone. බලන්නේ"))
        assertEquals(listOf(Correction("මාවල්", "Marvel", true), Correction("iphone", "iPhone", true), Correction("බලන්න", "බලන්නේ", false)), made)
        assertEquals("(Marvel) iPhone! බලන්න මාවල්ගේ", Corrections.apply("(මාවල්) Iphone! බලන්න මාවල්ගේ", made))
        assertEquals(emptyList(), Corrections.between(listOf("a"), listOf("b", "c")))
        assertEquals(false, Corrections.between(listOf("in"), listOf("on")).single().always)
        val known = Corrections.learn(emptyList(), made, emptySet())
        // Changing the word again in the same video corrects the correction, and changing it back forgets it.
        assertTrue(Correction("මාවල්", "MARVEL", true) in Corrections.learn(known, listOf(Correction("Marvel", "MARVEL", true)), known.toSet()))
        assertTrue(Corrections.learn(known, listOf(Correction("Marvel", "මාවල්", true)), known.toSet()).none { it.heard == "මාවල්" })
        // In another video it is a new correction.
        assertEquals(4, Corrections.learn(known, listOf(Correction("Marvel", "Morbius", false)), emptySet()).size)
        assertEquals(known, Corrections.fromJson(Corrections.toJson(known)))
        val prompt = Prompts.check(listOf(Caption(0, 1, "a")), Topic("t", emptyList()), known)
        assertTrue("- මාවල් → Marvel" in prompt)
        assertFalse("→" in Prompts.check(listOf(Caption(0, 1, "a")), Topic("t", emptyList())))
    }

    @Test fun writesEnglishSentences(): Unit = withServer(200 to answer("""{"subtitles":[{"from":0,"to":1,"text":" Today we watch "},{"from":1,"to":2,"text":"overlap"},{"from":2,"to":2,"text":"a video."},{"from":9,"to":9,"text":"no such line"}]}""")) { url, bodies ->
        val words = Words.fromLines(listOf(Caption(0, 900, "අද අපි"), Caption(900, 1500, "බලමු"), Caption(3000, 4000, "ලස්සන video එකක්")))
        val english = Gemini(listOf("k"), listOf("m"), url).english(words, Topic("t", listOf("n")))
        assertEquals(listOf(English(0, 1, "Today we watch"), English(2, 2, "a video.")), english)
        assertEquals(listOf("Today we watch", "a video."), Words.group(words, 3, english).map { it.english })
        assertEquals(listOf(English(0, 1, "Hi"), english[1]), Translation.edit(english, 1, "Hi "))
        assertEquals(listOf(english[1]), Translation.edit(english, 0, ""))
        assertEquals(3, Translation.edit(english, 5, "New").size)
    }

    @Test fun projectsComeBackTheSame() {
        val p = Project("1", "n", "content://v", 5, 6000, "h", "t", "a, b", true, spoken.map { it.copy(strong = it.line == 1, emoji = "🎬") }, Style.PRESETS[2].copy(across = 0.4f, strong = false, strongColor = 7, emojis = true),
            listOf(Sound(3, "ding", "Ding", 900, 0.5f, 1064, true), Sound(4, "/files/a.m4a", "a", 100, 1f, 60, false)), autoSounds = true, decorated = true, english = listOf(English(0, 1, "Hi")))
        assertEquals(listOf(900L, 100L), p.heard.map { it.atMs }); assertEquals(1, p.copy(autoSounds = false).heard.size)
        assertEquals(p, Project.fromJson(p.toJson()))
    }

    @Test fun suggestsImportantWordsEmojisAndSounds(): Unit = withServer(200 to answer(JSONObject("""{"strong":[0,3,99],
        "emojis":[{"id":3,"emoji":"🎓"},{"id":4,"emoji":"yes"},{"id":-1,"emoji":"🎬"}],
        "sounds":[{"id":3,"sound":"tada"},{"id":4,"sound":"clap"},{"id":7,"sound":"camera"},{"id":8,"sound":"bang"}]}""")), 503 to "{}") { url, seen ->
        val gemini = Gemini(listOf("k"), listOf("m"), url, sleep = {}, patient = false)
        val extras = gemini.suggest(spoken, Topic("exam results", emptyList()))
        assertEquals(Extras(setOf(0, 3), mapOf(3 to "🎓"), mapOf(3 to "tada", 4 to "clap", 7 to "camera")), extras)
        assertTrue(seen[0].toString().contains("3:A/L") && !seen[0].toString().contains("inlineData"))

        val mine = Sound(5, "boom", "Boom", 50, 1f, 1693, false)
        val old = Sound(6, "ding", "Ding", 60, 1f, 1064, true)
        val p = Effects.apply(Project("1", "n", "v", 0, 6000, words = spoken, sounds = listOf(mine, old)), extras)
        assertEquals(listOf("boom", "tada", "camera"), p.sounds.map { it.effect }) // The clap came too soon after the ta-da.
        assertEquals(spoken[3].startMs, p.sounds[1].atMs)
        assertEquals("🎓", p.words[3].emoji); assertTrue(p.words[0].strong)
        val later = p.words.map { it.copy(startMs = it.startMs + 300) }
        assertEquals(listOf(50L, spoken[3].startMs + 300, spoken[7].startMs + 300), Effects.follow(p.sounds, p.words, later).map { it.atMs })

        // This is a nice extra, so it does not make anyone wait long.
        assertFailsWith<CaptionException> { gemini.suggest(spoken, Topic("", emptyList())) }; Unit
    }

    @Test fun knowsWhatAnEmojiIs() {
        for (e in listOf("🎬", "❤️", "👨‍👩‍👧", "🇱🇰", "1️⃣", "⏰")) assertTrue(isEmoji(e), e)
        for (e in listOf("", "a", "අ", "12", "🎬a", "🎬 🎬")) assertFalse(isEmoji(e), e)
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
        val g = Gemini(listOf("k"), listOf("m"), url)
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
        assertEquals(Topic("t", listOf("a")), Gemini(listOf("k"), listOf("m"), url, { waits += it }).findTopic("x", ""))
        assertEquals(listOf(5_000L, 8_000L), waits)
    }

    @Test fun keepsTryingWhileGoogleIsBusyThenSaysSo() = withServer(*Array(21) { 503 to "{}" }) { url, _ ->
        val waits = mutableListOf<Long>()
        val notes = mutableSetOf<String>()
        val e = assertFailsWith<CaptionException> { Gemini(listOf("k"), listOf("m"), url, { waits += it }, { notes += it }).findTopic("x", "") }
        assertContains(e.message!!, "too busy")
        assertEquals(setOf("Google is busy."), notes)
        assertTrue(waits.sum() in 30 * 60_000L..45 * 60_000L)
    }

    @Test fun usesTheNextKeyOnlyWhenAKeyHasStoppedWorking() {
        val topic = answer(JSONObject("""{"topic":"t","words":["a"]}"""))
        withServer(403 to "{}", 200 to topic) { url, seen ->
            val dead = mutableListOf<String>()
            Gemini(listOf("one", "two"), listOf("m"), url, onDeadKey = { dead += it }).findTopic("x", "")
            assertEquals(listOf("one"), dead)
            assertEquals(listOf("one", "two"), seen.map { it.getString("key") })
        }
        withServer(429 to """{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}""") { url, seen ->
            assertFailsWith<CaptionException> { Gemini(listOf("one", "two"), listOf("m"), url).findTopic("x", "") }
            assertEquals(listOf("one"), seen.map { it.getString("key") }, "a limit never moves to another key")
        }
        withServer(429 to """{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}""", 200 to topic) { url, _ ->
            val models = mutableListOf<String>()
            Gemini(listOf("one"), listOf("m", "n"), url, onModel = { models += it }).findTopic("x", "")
            assertEquals(listOf("n"), models)
        }
    }

    @Test fun stopEndsARequestThatIsStillWaitingForItsAnswer() {
        val silent = java.net.ServerSocket(0)
        val waits = AtomicInteger()
        val gemini = Gemini(listOf("k"), listOf("m"), "http://127.0.0.1:${silent.localPort}", sleep = { waits.incrementAndGet() })
        var ended: Throwable? = null
        val asking = Thread { ended = runCatching { gemini.findTopic("a", "") }.exceptionOrNull() }.apply { start() }
        silent.accept()
        Thread.sleep(300)
        gemini.stop()
        asking.join(3_000)
        silent.close()
        assertTrue(ended is InterruptedException)
        assertEquals(0, waits.get()) // It must not be tried again.
    }

    /** Made-up speech: each kind of letter is a noise or a chord of its own, and there are pauses that nobody mentioned. */
    @Test fun findsWhenEachWordIsSaid() {
        val random = java.util.Random(4)
        val text = "සමන් mata ලොකු film එක pennanna හිතුවා shop මම නිසා kema බලන්න කියලා sudu අපි".split(" ")
        val pcm = SpeechBuffer()
        val said = mutableListOf<Word>()
        repeat(60) { i ->
            val word = text[random.nextInt(text.size)]
            if (random.nextInt(4) == 0) repeat(SPEECH_RATE * (2 + random.nextInt(8)) / 10) { pcm.add(random.nextGaussian() * 8, SPEECH_RATE) }
            val from = pcm.size
            for (sound in Aligner.sounds(word)) repeat(SPEECH_RATE * (6 + random.nextInt(8)) / 100) { n ->
                val t = n.toDouble() / SPEECH_RATE * 2 * Math.PI
                pcm.add(if (sound >= 7) random.nextGaussian() * 200 * (sound - 5) else 2500 * (Math.sin(t * 180) + Math.sin(t * (300 + 160 * sound)) + Math.sin(t * (3400 - 300 * sound))), SPEECH_RATE)
            }
            said += Word(word, from / 16L, pcm.size / 16L, i / 4)
        }
        // Gemini's times: only for lines, all of them late, and none of them exact.
        val lines = said.groupBy { it.line }.values.map { l ->
            Caption(maxOf(0, l.first().startMs + 150 + random.nextInt(200)), l.last().endMs + 150 + random.nextInt(200), l.joinToString(" ") { it.text })
        }
        fun typicalError(words: List<Word>) = words.zip(said) { a, b -> Math.abs(a.startMs - b.startMs) }.sorted().let { it[it.size * 8 / 10] }
        val rough = Words.fromLines(lines)
        val found = Aligner.align(pcm.samples(), rough)
        assertEquals(rough.map { it.text to it.line }, found.map { it.text to it.line })
        assertTrue(found.zipWithNext().all { (a, b) -> a.startMs < a.endMs && a.endMs <= b.startMs })
        assertTrue(typicalError(rough) > 200)
        assertTrue(typicalError(found) <= 120)
        assertEquals(rough, Aligner.align(ShortArray(100), rough))
    }

    @Test fun finishedPartsAreNotAskedForAgain() {
        val file = Files.createTempFile("parts", ".json").toFile().apply { delete() }
        val lines = listOf(Caption(5, 900, "අද video", doubts = listOf("අද")))
        assertEquals(lines, Parts(file).lines("a") { lines })
        assertEquals(lines, Parts(file).lines("a") { fail("asked again") })
        Parts(file).clear()
        assertEquals(emptyList(), Parts(file).lines("a") { emptyList() })
    }

    @Test fun styleNamesAreUniqueAndSurviveSaving() {
        assertEquals(Style.PRESETS.size, Style.PRESETS.map { it.preset }.toSet().size)
        Style.PRESETS.forEach { assertEquals(it, Style.fromJson(it.toJson())) }
    }

    @Test fun explainsErrorsThatWaitingCannotFix() {
        for ((reply, words) in listOf(
            (400 to """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""") to "no longer accepts",
            (429 to """{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}""") to "free limit is used up",
            (404 to "{}") to "not available", (200 to """{"promptFeedback":{"blockReason":"OTHER"}}""") to "did not answer",
        )) withServer(reply) { url, _ ->
            val e = assertFailsWith<CaptionException> { Gemini(listOf("k"), listOf("m"), url, { fail("should not wait") }).findTopic("x", "") }
            assertContains(e.message!!, words)
        }
    }

    @Test fun checksTheKeyBeforeSavingIt() {
        withServer(200 to "{}") { url, seen -> Gemini(listOf("good"), listOf("m"), url).checkKey(); assertEquals("good", seen[0].getString("key")) }
        withServer(400 to """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""") { url, _ ->
            assertContains(assertFailsWith<CaptionException> { Gemini(listOf("bad"), listOf("m"), url).checkKey() }.message!!, "does not recognise")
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

    @Test fun captionsMoveAwayFromFacesAndStayStill() {
        fun cue(i: Int) = Cue(i, listOf(Word("a", i * 1000L, i * 1000L + 1000, 0)), i * 1000L + 1000)
        val cues = (0 until 9).map(::cue)
        val room = { _: Cue, y: Float, _: Int -> Box(0.1f, y - 0.05f, 0.9f, y + 0.05f) }
        fun face(y: Float) = Box(0.3f, y - 0.1f, 0.7f, y + 0.1f)
        // The face is where the captions are, except in the middle three seconds.
        val looks = (0 until 30).map { it * 300L }.map { it to listOf(face(if (it in 3000..5999) 0.2f else 0.72f)) }
        val faces = Faces.follow(looks)
        val places = Faces.places(cues, faces, 300, 0.72f, follow = true, room = room).map { it.at }
        places.forEachIndexed { i, y ->
            val at = room(cues[i], y ?: 0.72f, 0)
            Faces.during(faces, cues[i].startMs, cues[i].endMs, 300).forEach { assertEquals(0f, Faces.whole(it.box).under(at), 0.01f, "caption $i at $y") }
        }
        assertTrue(places.toSet().size <= 3, "it does not wander: $places")
        // Without a face in the way nothing moves.
        assertTrue(Faces.places(cues, Faces.follow(looks.map { it.first to listOf(face(0.3f)) }), 300, 0.72f, room = room).all { it == Spot(null) })
        assertTrue(Faces.places(cues, emptyList(), 300, 0.72f, room = room).all { it == Spot(null) })
        // When a face fills the picture, a place is still found.
        assertEquals(9, Faces.places(cues, Faces.follow(looks.map { it.first to listOf(Box(0f, 0f, 1f, 1f)) }), 300, 0.72f, room = room).size)
    }

    @Test fun facesAreFollowed() {
        val left = { x: Float -> Box(x, 0.3f, x + 0.2f, 0.5f) }
        val faces = Faces.follow(listOf(0L to listOf(left(0.1f), left(0.6f)), 300L to listOf(left(0.62f), left(0.13f)), 600L to listOf(left(0.15f)), 5000L to listOf(left(0.15f))))
        assertEquals(listOf(0, 1), faces.filter { it.atMs == 0L }.map { it.person })
        assertEquals(mapOf(0 to 0.13f, 1 to 0.62f), faces.filter { it.atMs == 300L }.associate { it.person to it.box.left })
        assertEquals(0, faces.first { it.atMs == 600L }.person)
        assertEquals(2, faces.last().person, "after a long time it may be someone else")
        val text = Faces.toJson(faces).toString()
        assertEquals(text, Faces.toJson(Faces.fromJson(org.json.JSONArray(text))).toString())
        assertEquals(0.13f, Faces.fromJson(org.json.JSONArray(text))[3].box.left, 0.001f)
    }

    @Test fun captionsStayInOnePlaceAndOffTheTrailer() {
        val cues = (0 until 20).map { Cue(it, listOf(Word("a", it * 1000L, it * 1000L + 1000, 0)), it * 1000L + 1000) }
        val room = { _: Cue, y: Float, _: Int -> Box(0.1f, y - 0.05f, 0.9f, y + 0.05f) }
        // A trailer at the top with faces that come and go, and a person below who moves a little.
        val looks = (0 until 66).map { i -> i * 300L to listOfNotNull(
            Box(0.4f, 0.62f + i % 5 * 0.01f, 0.65f, 0.8f + i % 5 * 0.01f), if (i / 7 % 2 == 0) Box(0.2f + i % 3 * 0.2f, 0.05f, 0.4f + i % 3 * 0.2f, 0.25f) else null) }
        val faces = Faces.follow(looks)
        val trailer = Box(0f, 0f, 1f, 0.32f)
        fun check(places: List<Float?>, closed: Box?) {
            assertEquals(1, places.toSet().size, "one place: $places")
            val at = room(cues[0], places[0] ?: 0.72f, 0)
            if (closed != null) assertEquals(0f, at.under(closed))
            faces.filter { closed?.holds(it.box) != true }.forEach { assertEquals(0f, it.box.under(at), 0.01f) }
        }
        check(Faces.places(cues, faces, 300, 0.72f, closed = trailer, room = room).map { it.at }, trailer)
        check(Faces.places(cues, faces, 300, 0.72f, room = room).map { it.at }, null)
        // Also when they may move, they do not go onto the trailer, and not without a face in the video either.
        for (wanted in listOf(0.1f, 0.72f)) for (some in listOf(faces, emptyList())) for (follow in listOf(true, false))
            Faces.places(cues, some, 300, wanted, follow, trailer, room).forEach { assertEquals(0f, room(cues[0], it.at ?: wanted, 0).under(trailer)) }
    }

    @Test fun theClosedPartCanBeChanged() {
        val part = Box(0f, 0f, 1f, 0.32f)
        val bottom = part.grip(0.5f, 0.33f, 0.1f, 0.05f)
        assertEquals(listOf(false, false, false, true), bottom)
        assertEquals(Box(0f, 0f, 1f, 0.42f), part.pull(bottom, 0.2f, 0.1f))
        assertEquals(0.1f, part.pull(bottom, 0f, -0.9f).bottom, 0.001f)
        val small = Box(0.2f, 0.2f, 0.6f, 0.5f)
        assertTrue(small.grip(0.4f, 0.35f, 0.1f, 0.05f).none { it })
        assertEquals(1f, small.pull(small.grip(0.4f, 0.35f, 0.1f, 0.05f), 0.9f, 0f).right, 0.001f)
        val p = Project("1", "n", "v", 1, 2, closed = Box(0f, 0f, 1f, 0.32f), follow = true)
        assertEquals(p, Project.fromJson(p.toJson()))
        // A project from before 0.6.6 gets the face below its trailer protected as well, and keeps a later choice.
        assertTrue(Project.fromJson(p.toJson().replace("\"made\":1,", "").replace(",\"made\":1", "")).avoidFaces)
    }

    /** A trailer on top, a face right below it, and TikTok's text at the bottom leave only a low strip for captions. */
    @Test fun tallCaptionsBecomeSmallerNextToAFace() {
        val cues = (0 until 6).map { Cue(it, listOf(Word("a", it * 1000L, it * 1000L + 1000, 0)), it * 1000L + 1000) }
        val faces = (0..20).map { Face(0, it * 300L, Box(0.35f, 0.49f, 0.65f, 0.69f)) }
        val trailer = Box(0f, 0f, 1f, 0.4f)
        // The first caption is low enough with its words next to each other, the others need to be smaller too.
        val room = { c: Cue, y: Float, f: Int ->
            val tall = (if (f == 0) 0.34f else if (c.first == 0) 0.1f else 0.24f) * Fit.ALL[f].size - if (Fit.ALL[f].emoji) 0f else 0.07f
            val middle = y.coerceIn(tall / 2, 0.88f - tall / 2)
            Box(0.3f, middle - tall / 2, 0.7f, middle + tall / 2)
        }
        val spots = Faces.places(cues, faces, 300, 0.72f, closed = trailer, room = room)
        assertEquals(1, spots.map { it.at }.toSet().size)
        assertEquals(1, spots[0].fit)
        for ((cue, spot) in cues.zip(spots)) {
            val at = room(cue, spot.at ?: 0.72f, spot.fit)
            assertEquals(0f, Faces.whole(faces[0].box).under(at), 0.005f, "$spot")
            assertEquals(0f, at.under(trailer), 0.005f)
        }
    }

    @Test fun everyCaptionHasAKeyWordWhenTheLookNeedsOne() {
        val words = listOf("අද", "ලස්සන", "video").map { Word(it, 0, 1, 0) }
        assertTrue(Style().keyWords(words).none { it })
        val look = Style(strongFont = "AbhayaLibre")
        assertEquals(listOf(false, true, false), look.keyWords(words))
        assertEquals(listOf(true, false, false), look.keyWords(words.mapIndexed { i, w -> w.copy(strong = i == 0) }))
        for (one in Style.PRESETS + look) assertEquals(one, Style.fromJson(one.toJson()))
        assertEquals(Style.PRESETS.size, Style.PRESETS.map { it.preset }.toSet().size)
        // A style saved by an older version has no second font.
        assertEquals("", Style.fromJson(Style().toJson().apply { remove("strongFont") }).strongFont)
    }
}
