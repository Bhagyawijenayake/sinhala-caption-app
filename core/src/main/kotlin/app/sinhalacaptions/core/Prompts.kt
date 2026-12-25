package app.sinhalacaptions.core

import org.json.JSONArray
import org.json.JSONObject

object Prompts {
    private const val WRITING_RULES = """Writing rules:
- Write Sinhala words in Sinhala letters, with correct standard spelling (ණ/න, ළ/ල, ශ/ෂ/ස, long and short vowels).
- Write English words in English letters, even inside a Sinhala sentence. Example: "A/L result pass වෙච්ච video මං".
- When a Sinhala ending is attached to an English word, keep the word in English and the ending in Sinhala. Example: "phone එක", "video එකේ".
- Never write Sinhala words in English letters, and never write English words in Sinhala letters.
- Keep the speaker's own spoken Sinhala. Do not translate, summarise, make it formal, or add words that were not said."""

    fun listen(hint: String) = """Transcribe this audio for video captions. The speaker mostly uses Sinhala and often mixes in English words.

$WRITING_RULES

Line rules:
- Split the speech into short caption lines of 2 to 5 words, breaking where the speaker naturally pauses.
- "start" and "end" are seconds from the beginning of this audio, with two decimals. For example 7.35. Never use minutes.
- Cover all of the speech in order. Leave out silence, music and noises. If nobody speaks, return no lines.
${hintLine(hint)}"""

    fun topic(transcript: String, hint: String) = """Below is a rough automatic transcript of a Sinhala video. It contains mishearings.

1. In "topic", say in one or two English sentences what the video is about. If it is about a particular film, person, product, match or event, name it.
2. In "words", list up to 40 names and terms that are likely to be spoken in this video, each spelled correctly. Include the ones in the transcript, with mishearings corrected. For a film, include its title, main actors, characters, director and film terms. For other topics, include the matching people, brands, places and technical terms.
- Write English names and terms in English letters. Write Sinhala names, such as Sinhala film titles, in Sinhala letters.
- Only list names you are sure are real and connected to this topic. Do not guess.
${hintLine(hint)}
Transcript:
$transcript"""

    fun check(lines: List<Caption>, topic: Topic, known: List<Correction> = emptyList()): String {
        val numbered = JSONArray()
        lines.forEachIndexed { i, line -> numbered.put(JSONObject().put("id", i).put("text", line.text)) }
        return """You are checking captions for a video that mixes Sinhala and English. Listen to the audio again and compare it with every caption line below.

Video topic: ${topic.summary}
Names and terms that may be spoken: ${topic.words.joinToString(", ")}

Fix misheard words, spelling mistakes, and words written in the wrong alphabet. Use the topic to decide between words that sound alike. If a word sounds like a name or term in the list, use that spelling. Never insert a listed name that is not heard in the audio.
${if (known.isEmpty()) "" else "\nThe person corrected these words in earlier videos, from the wrong form to the right one. Expect the right form here too. Keep the other form only when the audio and the sentence clearly need it.\n${Corrections.forPrompt(known)}\n"}
$WRITING_RULES

Answer rules:
- Return every line with the same "id". Do not merge, split, reorder or drop lines, and do not move words between lines.
- If a line is already right, return it unchanged.
- In "doubts", list the words from your corrected line that you could not hear clearly or are not sure about, exactly as written in "text". Use an empty list when you are sure.

Caption lines:
$numbered"""
    }

    fun extras(words: List<Word>, topic: Topic): String {
        val lines = JSONArray()
        words.withIndex().groupBy { it.value.line }.toSortedMap().values.forEach { line -> lines.put(line.joinToString(" ") { "${it.index}:${it.value.text}" }) }
        val sounds = Effects.byId.values.joinToString("\n") { "- ${it.id}: ${it.use}" }
        val some = words.size / 12 + 1
        return """These are the captions of a short video in Sinhala and English. Each word has its number in front. Suggest small touches that make the captions livelier, like a good video editor would.

Video topic: ${topic.summary}

1. "strong": the numbers of the words that carry the message, such as names, numbers, results, strong feelings and surprises. About one word in every six, never small words such as එක, සහ, මේ, a or the, and never two in a row unless they belong to one name.
2. "emojis": at most $some words for which one emoji clearly shows the meaning. Exactly one emoji each. No emoji for sad news, deaths, illness or accidents.
3. "sounds": at most $some words where a short sound effect clearly fits what is said at that moment, using the sound names below. The meaning of the whole sentence counts, not only the word. No funny or happy sounds in serious or sad parts. Leave the list empty if none fit.

Sound names:
$sounds

Captions:
${(0 until lines.length()).joinToString("\n") { lines.getString(it) }}"""
    }

    fun english(lines: List<Caption>, ids: List<Int>, topic: Topic): String {
        val numbered = lines.indices.joinToString("\n") { "${ids[it]}: ${lines[it].text}" }
        return """These are the captions of a video in spoken Sinhala mixed with English, one short line after another. Write English subtitles for them.

Video topic: ${topic.summary}
Names and terms: ${topic.words.joinToString(", ")}

- One subtitle covers the neighbouring lines that belong together, because a single line is often only a part of a sentence. "from" and "to" are the numbers of its first and last line.
- Cover all lines in order, without overlaps. At most 12 English words in one subtitle. Split longer sentences where it sounds natural.
- Write natural, everyday English with the same feeling as the speaker. Say what is meant, not word for word, and add nothing.
- Keep names and terms as they are spelled above.
- Leave out lines that are already completely in English.

Lines:
$numbered"""
    }

    private fun hintLine(hint: String) =
        if (hint.isBlank()) "" else "\nThe person who made the video says this about its topic, names and words: ${hint.trim()}\n"

    private fun type(name: String) = JSONObject().put("type", name)
    private fun list(items: JSONObject) = type("ARRAY").put("items", items)
    private fun obj(vararg fields: Pair<String, JSONObject>): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        fields.forEach { (name, schema) -> properties.put(name, schema); required.put(name) }
        return type("OBJECT").put("properties", properties).put("required", required)
    }

    val linesSchema = obj("lines" to list(obj("start" to type("NUMBER"), "end" to type("NUMBER"), "text" to type("STRING"))))
    val topicSchema = obj("topic" to type("STRING"), "words" to list(type("STRING")))
    val extrasSchema = obj(
        "strong" to list(type("INTEGER")),
        "emojis" to list(obj("id" to type("INTEGER"), "emoji" to type("STRING"))),
        "sounds" to list(obj("id" to type("INTEGER"), "sound" to type("STRING").put("enum", JSONArray(Effects.byId.keys)))),
    )
    val englishSchema = obj("subtitles" to list(obj("from" to type("INTEGER"), "to" to type("INTEGER"), "text" to type("STRING"))))
    val checkSchema = obj(
        "lines" to list(obj("id" to type("INTEGER"), "text" to type("STRING"), "doubts" to list(type("STRING"))))
    )
}
