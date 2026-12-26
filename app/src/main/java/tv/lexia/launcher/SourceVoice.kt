package tv.lexia.launcher

/**
 * Which voice and subtitles a source tells of in its own words (26 Aralık): "Türkçe Dublaj", "TR-EN Dual",
 * "Ses: Türkçe", "TR Altyazı"... Only the word "dublaj" counted before, so a copy that said "Türkçe" was
 * missed and "Hindi Dubbed" passed for a Turkish one. What does not tell its language ("Dual", "Multi Sub",
 * a site's flag) is not guessed; "dublaj" and "altyazılı" on their own are Turkish, as sites here write them.
 */
internal object SourceVoice {
    // The TV's regular expressions (ICU) are stricter than the tests' own: no "?" or "{0,2}" straight after
    // a look-ahead or look-behind ("$E?"), or the page does not open there.

    /** [dub]: Turkish sound; [sub]: Turkish subtitles; [otherDub]: dubbed into another language. */
    class Told(val dub: Boolean, val sub: Boolean, val otherDub: Boolean)

    private val NOTHING = Told(dub = false, sub = false, otherDub = false)

    // A word's edges, with the Turkish letters.
    private const val B = "(?<![a-zçğıöşü0-9])"
    private const val E = "(?![a-zçğıöşü0-9])"
    private const val GAP = """[ ._\-:/&+,'()\[\]]{0,3}"""
    private const val FLAG = "\uD83C\uDDF9\uD83C\uDDF7"
    /** Turkish by its name, by its code or by its flag. */
    private const val TR = "(?:t[uü]rk[cç]e|turkish|tr|tur|$FLAG)"
    private const val INDIAN = "hindi|hint[cç]e|tamil|telugu|kannada|malayalam|bengali|marathi|punjabi|urdu"
    private const val OTHER = "(?:$INDIAN|english|ingilizce|eng|ing|en|german|almanca|deutsch|ger|deu|french|frans[ıi]zca|" +
        "fre|fra|fr|spanish|ispanyolca|spa|esp|es|italian|italyanca|ita|russian|rus[cç]a|rus|ru|arabic|arap[cç]a|ar|" +
        "japanese|japonca|jpn|jp|korean|korece|kr|chinese|[cç]ince|polish|portuguese|latino|" +
        "azerice|azerbaycanca|fars[cç]a|persian|k[uü]rt[cç]e|ukrainian|hungarian|czech|romanian|thai|vietnamese|indonesian|" +
        "(?!$FLAG)[\\x{1F1E6}-\\x{1F1FF}]{2})"
    private const val ANY = "(?:$TR|$OTHER)"
    private const val DUB = "(?:dublaj(?!s[ıi]z)[a-zçğıöşü]*|dub(?:bed)?$E)"
    private const val SUB = "(?:alt ?yaz[ıi][a-zçğıöşü]*|(?:hard|soft)?-?sub(?:s|bed|title[sd]?)?$E)"
    /** Subtitles whose language is not told, or not Turkish. */
    private const val MANY = "(?:multi|m|e)[ .-]?subs?$E"
    private const val SUB_KIND = "(?:full|forced|hard|soft|hc|g[oö]m[uü]l[uü]|ve|and)"

    /** Cheap look first: most names say nothing of a language. */
    private val hint = Regex("dub|sub|t[uü]r|tr|yaz[ıi]|$FLAG")
    private val line = Regex("\n")
    /** Parts of a line that speak of different things ("Türkçe Dublaj | English Sub"). */
    private val part = Regex("""[|•·;]|\s[-–—]\s""")

    /** "Dublaj yok", "Altyazı: Yok". */
    private val none = Regex("(?:$ANY$GAP)?(?:$B$DUB|$SUB) ?:? ?(?:yok|hay[ıi]r|none)$E")
    /** "Türkçe Dublaj", "TR-EN Dub", "Turkish Audio", "Türkçe Ses". */
    private val turkishVoice = Regex("$B$TR$GAP(?:$ANY$GAP){0,3}(?:$DUB|(?:audio|ses(?:li|i)?|seslendirme)$E)")
    /** "Dub: TR"; not "Hindi Dubbed TR Altyazı". */
    private val voiceTurkish = Regex("$B$DUB$GAP$TR$E(?!$GAP(?:$ANY$GAP){0,3}$SUB)")
    /** "Ses: İngilizce, Türkçe". */
    private val voiceList = Regex("$B(?:ses|audio) ?:$GAP((?:$ANY$E$GAP){1,5})")
    private val dual = Regex("${B}dual(?:$GAP(?:audio|ses))?$GAP(?:$OTHER$E$GAP){0,2}$TR$E(?!$GAP(?:$ANY$GAP){0,3}$SUB)|$B$TR$GAP(?:$OTHER$E$GAP){0,2}dual$E")
    /** "TR Altyazı", "Subs: TR, EN": the languages stand beside the word. */
    private val subtitles = Regex("((?:$B(?:$ANY|$SUB_KIND)$GAP){0,5})$SUB((?:$GAP$ANY$E){0,5})")
    private val manySubtitles = Regex("$B$MANY")
    private val turkishWord = Regex("$B$TR$E")
    // "TRSub": the code runs into the word.
    private val turkishRun = Regex("$B$TR")
    private val otherWord = Regex("$B$OTHER$E")
    /** "TR-EN", "🇬🇧 / 🇹🇷": the sounds one after the other. */
    private val pair = Regex("$B$TR[ ._\\-/&+,]{1,3}$OTHER$E|$B$OTHER[ ._\\-/&+,]{1,3}$TR$E")
    /** "Hindi Dubbed", "Hindi (ORG) Dubbed", "Almanca Dublaj", "Dubbed in Hindi". */
    private val otherVoice = Regex("$B$OTHER$GAP(?:org$GAP)?$DUB|${B}dub(?:bed)?$GAP(?:in )?$OTHER$E(?!$GAP$SUB)")
    private val indian = Regex("$B(?:$INDIAN)$E")
    private val anyDub = Regex("(?:${B}dub(?:bed)?$E|dublaj(?!s[ıi]z))")
    private val turkishName = Regex("${B}t[uü]rk[cç]e$E")
    /** "WEB-DL.TR.mkv", "1080p [TR]", "Turkish 1080p": a release's language, not a site's or a film's name. */
    private const val PICTURE = """(?:\d{3,4}[pi]|4k|uhd|fhd|hd|web|blu|bd|x26|h\.?26|hevc|aac|dd|ac3|dual)"""
    private val release = Regex(
        """(?<=[a-z0-9)\]][._\-])(?<!com\.)(?<!net\.)(?<!org\.)(?<!gen\.)(?<!tv\.)tr(?=[._\-\])])|(?<=[a-z0-9.] ?)[(\[]tr[)\]]|""" +
            """${B}turkish(?=[)\]]|\s*$|$GAP$PICTURE)|(?<=[a-z0-9)\]][._\-])tur(?=[._\-]$PICTURE)"""
    )
    private val pictureWords = Regex("""\d{3,4}[pi]|[^a-zçğıöşü0-9$FLAG]|(?<![a-z])(?:4k|uhd|fhd|full|hd|web|dl)(?![a-z])""")

    /** [text]: lower case, with "İ" and "I" both "i" ([StreamTags.of]). */
    fun of(text: String): Told {
        if (!hint.containsMatchIn(text)) return NOTHING
        var dub = false
        var sub = false
        var otherDub = false
        // The language is named, but not whether it is the sound's or the subtitles'.
        var named = false
        for (whole in text.split(line)) {
            var l = whole
            l = l.replace(none, " | ")
            fun take(r: Regex): Boolean = r.containsMatchIn(l).also { if (it) l = l.replace(r, " | ") }
            if (take(turkishVoice) or take(voiceTurkish) or take(dual)) dub = true
            l = l.replace(voiceList) { m -> if (turkishWord.containsMatchIn(m.groupValues[1])) dub = true; " | " }
            if (take(otherVoice)) otherDub = true
            else if (!dub && indian.containsMatchIn(l) && anyDub.containsMatchIn(l)) {
                otherDub = true
                l = l.replace(anyDub, " | ")
            }
            for (p in l.split(part)) {
                val rest = p.replace(manySubtitles, " | ").replace(subtitles) { m ->
                    val beside = m.groupValues[1] + " " + m.groupValues[2]
                    if (turkishRun.containsMatchIn(beside) || !otherWord.containsMatchIn(beside)) sub = true
                    " | "
                }
                if (anyDub.containsMatchIn(rest) || pair.containsMatchIn(rest)) dub = true
                if (turkishName.containsMatchIn(rest) || release.containsMatchIn(rest)) named = true
            }
            if (l == whole && pictureWords.replace(whole, "").let { it == "tr" || it == FLAG }) named = true
        }
        return Told(dub || (named && !sub && !otherDub), sub, otherDub)
    }
}
