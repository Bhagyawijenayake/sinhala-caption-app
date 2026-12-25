package app.sinhalacaptions.core

/** Turns Sinhala typed in English letters into Sinhala letters, word by word. */
object Singlish {
    /** Everyday words that people type loosely, so the letter rules alone would get them wrong. */
    private val common = """
        ayubowan ආයුබෝවන්|mama මම|mata මට|mage මගේ|oya ඔයා|oyaa ඔයා|oyata ඔයාට|oyage ඔයාගේ|api අපි|apita අපිට|ape අපේ
        eka එක|ekak එකක්|eke එකේ|ekata එකට|eken එකෙන්|meka මේක|me මේ|eeka ඒක|kiyala කියලා|kiyanne කියන්නේ|kiyanawa කියනවා|kiyanna කියන්න
        karanna කරන්න|karanne කරන්නේ|karanawa කරනවා|karala කරලා|hari හරි|habai හැබැයි|dan දැන්|ada අද|heta හෙට|iye ඊයේ|ude උදේ|indan ඉඳන්
        kohomada කොහොමද|mokakda මොකක්ද|mokada මොකද|koheda කොහෙද|kawda කවුද|nisa නිසා|lassanai ලස්සනයි|godak ගොඩක්|sinhala සිංහල
        lanka ලංකා|lankawa ලංකාව|lankawe ලංකාවේ|sri ශ්‍රී|sthuthi ස්තුති|naha නැහැ|na නෑ|ow ඔව්|wage වගේ|balanna බලන්න|balamu බලමු
        yanna යන්න|enna එන්න|inna ඉන්න|innawa ඉන්නවා|thiyenawa තියෙනවා|hithenawa හිතෙනවා|ehema එහෙම|mehema මෙහෙම|gedara ගෙදර
        yaluwo යාලුවෝ|yaluwa යාලුවා|honda හොඳ|hondai හොඳයි
    """.trim().split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        .associate { it.substringBefore(' ') to it.substringAfter(' ') }

    /** English words that are common in Sinhala speech. They stay English. Words that also spell a Sinhala word are not here. */
    private val english = """
        video videos vlog channel subscribe like share comment comments follow follower followers page post story reel reels live link bio update upload download
        app apps phone phones camera laptop computer internet wifi data online offline website google youtube facebook tiktok instagram whatsapp messenger netflix android
        iphone samsung battery charger screen display budget price offer discount sale order delivery shop shopping online brand model review unboxing setup system software
        game games gaming player players match team cricket football world cup final winner score sport sports gym fitness workout music song songs album concert guitar
        film films movie movies trailer actor actress director scene series episode season drama comedy horror action hero story theater cinema ticket tickets hall
        school class teacher student exam exams result results pass fail university campus degree course english maths science history subject notes tuition project
        office work job business company boss meeting interview salary bank loan money cash card account money market customer customers service plan target
        car bus train bike van road traffic petrol diesel fuel driver flight airport hotel room beach trip tour travel visa passport ticket photo photos picture
        food rice pizza burger chicken cake chocolate coffee tea juice restaurant kitchen recipe cook party birthday wedding gift dress fashion makeup skin hair
        doctor hospital medicine health hello hi hey bye sorry please thanks thank you welcome okay ok yes super best good bad nice great cute happy sad love hate
        new old first last next top full free real fake easy hard big small hot cool fast slow ready start stop end part time today tomorrow week weekend month year
        problem problems question answer idea ideas point reason example tips trick tricks step steps level number percent feature features quality speed sound voice
        baby friend friends family girl boy guys bro sir miss boyfriend girlfriend mood feeling feel relax stress challenge prank fun funny joke
        the and for with this that what when where why how is are was not but from about very really actually because
    """.trim().split(Regex("\\s+")).toSet()

    private val consonants = listOf(
        "zdh" to "ඳ", "zb" to "ඹ", "zg" to "ඟ", "zd" to "ඬ", "kh" to "ඛ", "gh" to "ඝ", "Ch" to "ඡ", "ch" to "ච", "Th" to "ථ", "th" to "ත",
        "Dh" to "ධ", "dh" to "ද", "Sh" to "ෂ", "sh" to "ශ", "ph" to "ඵ", "bh" to "භ", "k" to "ක", "g" to "ග", "j" to "ජ",
        "t" to "ට", "d" to "ඩ", "N" to "ණ", "n" to "න", "p" to "ප", "b" to "බ", "m" to "ම", "y" to "ය", "r" to "ර", "L" to "ළ", "l" to "ල",
        "v" to "ව", "w" to "ව", "s" to "ස", "h" to "හ", "f" to "ෆ", "c" to "ක",
    )
    /** Typed vowel, then the letter used at the start of a word, then the sign added to a consonant. */
    private val vowels = listOf(
        Triple("aae", "ඈ", "ෑ"), Triple("aa", "ආ", "ා"), Triple("ae", "ඇ", "ැ"), Triple("ai", "ඓ", "ෛ"), Triple("au", "ඖ", "ෞ"),
        Triple("ii", "ඊ", "ී"), Triple("uu", "ඌ", "ූ"), Triple("ee", "ඒ", "ේ"), Triple("oo", "ඕ", "ෝ"),
        Triple("a", "අ", ""), Triple("i", "ඉ", "ි"), Triple("u", "උ", "ු"), Triple("e", "එ", "ෙ"), Triple("o", "ඔ", "ො"),
    )
    private const val HAL = "්"
    private const val JOIN = "\u200d"

    fun word(typed: String): String {
        // Words that already hold Sinhala, numbers or symbols such as A/L are left as they are.
        val core = typed.trimEnd('.', ',', '?', '!')
        if (core.isEmpty() || !core.all { it in 'a'..'z' || it in 'A'..'Z' }) return typed
        return (common[core.lowercase()] ?: spell(core)) + typed.substring(core.length)
    }

    /** True for words such as "video" that people mean in English even while typing Singlish. [own] are the ones this person keeps in English. */
    fun staysEnglish(typed: String, own: Set<String> = emptySet()): Boolean =
        typed.trimEnd('.', ',', '?', '!').lowercase().let { it in own || it in english }

    fun text(typed: String): String = typed.split(' ').joinToString(" ", transform = ::word)

    private fun spell(typed: String): String {
        val out = StringBuilder()
        var i = 0
        var open = false // The last letter is a consonant that has no vowel yet.
        while (i < typed.length) {
            val rest = typed.substring(i).let { if (it[0] in "NLSTDC") it else it.replaceFirstChar(Char::lowercase) }
            val vowel = vowels.firstOrNull { rest.startsWith(it.first) }
            if (vowel != null) {
                out.append(if (open) vowel.third else vowel.second)
                open = false
                i += vowel.first.length
                continue
            }
            if (rest.startsWith("ng")) {
                // The nasal sound, as in සිංහල. Before a vowel the ග is heard too, as in මංගල.
                if (open) out.append(HAL)
                out.append("ං")
                open = false
                i += if (rest.length > 2 && rest[2] in "aeiou") 1 else 2
                continue
            }
            val consonant = consonants.firstOrNull { rest.startsWith(it.first) }
            if (consonant == null) {
                if (open) out.append(HAL)
                out.append(rest[0]); open = false; i++
                continue
            }
            // ර and ය after another consonant join it, as in ක්‍ර and ද්‍ය.
            if (open) out.append(if (consonant.second == "ර" || consonant.second == "ය" && !out.endsWith("ය") && !out.endsWith("ර")) HAL + JOIN else HAL)
            out.append(consonant.second)
            open = true
            i += consonant.first.length
        }
        if (open) out.append(HAL)
        return out.toString()
    }
}
