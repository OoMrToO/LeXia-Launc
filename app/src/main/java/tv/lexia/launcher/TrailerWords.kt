package tv.lexia.launcher

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** One of the texts YouTube lists for a trailer: its language, whether a machine wrote it down by ear, its address. */
internal data class TrailerText(val language: String, val heard: Boolean, val address: String) {
    val turkish get() = language.startsWith("tr", ignoreCase = true)
    val english get() = language.startsWith("en", ignoreCase = true)
    /** A plain subtitle file (Dailymotion's), not YouTube's. */
    val srt get() = own || address.substringBefore('?').endsWith(".srt")
    /** Written down for LeXia ([OwnWords]). */
    val own get() = address.startsWith(OwnWords.ADDRESS)
}

/** A line on the screen, in ms from the video's start; at most two rows. */
internal data class TrailerLine(val from: Long, val to: Long, val text: String)

/** A trailer's Turkish lines, and how they are shown. */
internal class TrailerLines(
    val lines: List<TrailerLine>,
    /** The trailer speaks Turkish: these are its own words, for the silence only (kullanıcı, 25 Aralık). */
    val spoken: Boolean = false,
    /** Its picture has lines of its own at the foot, in English: these stand above them. */
    val high: Boolean = false
)

/**
 * What is known of a trailer: its title and channel on YouTube, the texts it carries, and what the
 * catalogue calls it ("Türkçe dublaj fragman"). The video itself is believed first: TMDB sometimes calls
 * a subtitled trailer dubbed, or an English one Turkish. Checked on 873 trailers (24 Aralık).
 */
internal data class TrailerFacts(
    val title: String,
    val channel: String,
    val texts: List<TrailerText>,
    val label: String = "",
    /** Its Turkish sound track is the one that plays. */
    val turkishSound: Boolean = false
) {
    /** A trailer for LeXia's own player. */
    constructor(s: TrailerSource, label: String) : this(s.title, s.channel, s.texts, label, s.turkishAudio)

    /** It speaks another language and there is nothing to read, in its picture or from anyone's hand. */
    val wordless: Boolean get() = !spoken && !subtitled && TrailerWords.pick(this) == null

    private val name get() = title.lowercase(TR)
    private val called get() = label.lowercase(TR)
    private val heard get() = texts.filter { it.heard }

    /** Put on YouTube for Turkey: a Turkish title, or a Turkish page. Without a title, what the catalogue says; with neither, it may be. */
    private val turkishPage: Boolean
        get() = if (title.isBlank()) label.isBlank() || "türkçe" in called || "altyaz" in called
        else TURKISH_LETTERS.containsMatchIn(title) || TURKISH_WORDS.containsMatchIn(name) || TURKISH_PAGES.containsMatchIn(channel.lowercase(Locale.ROOT))

    /** Turkish is spoken in it: dubbed, or a Turkish film's. */
    val spoken: Boolean
        get() = when {
            turkishSound || heard.any { it.turkish } -> true
            // Nothing is written down of one that speaks Turkish.
            texts.any { it.own } -> false
            SUBTITLED.containsMatchIn(name) || "orijinal" in name -> false
            "dubla" in name -> true
            // Another language was heard in it.
            heard.isNotEmpty() -> false
            "dubla" in called && !SUBTITLED.containsMatchIn(called) -> true
            // A Turkish page writes down its own Turkish films (Netflix Türkiye); a foreign one's words are in the picture.
            else -> turkishPage && texts.any { it.turkish }
        }

    /** Turkish subtitles are in its picture: every foreign trailer put on YouTube for Turkey, unless it brings them as a text. */
    val subtitled: Boolean
        get() = !spoken && "orijinal" !in name && texts.none { it.own } && texts.none { it.turkish } && (turkishPage || SUBTITLED.containsMatchIn(name))

    /** English subtitles are in its picture: a third language is spoken, on an English page. */
    val foreignWords: Boolean
        get() = !spoken && !subtitled && heard.isNotEmpty() && texts.none { it.english } && ENGLISH_WORDS.containsMatchIn(name)

    private companion object {
        val TR = Locale("tr", "TR")
        val TURKISH_LETTERS = Regex("[ğĞşŞıİ]")
        val TURKISH_WORDS = Regex("fragman|tanıtım|sinemalarda|vizyonda|yakında|yayında|duyuru|bölüm|türkçe|altyaz|alt yaz|dubla")
        val TURKISH_PAGES = Regex("t[uü]rk(?:iye|ey|ish)")
        val SUBTITLED = Regex("alt ?yaz|subtitle")
        val ENGLISH_WORDS = Regex("official|offıcıal|trailer|traıler|theaters|cinemas|cınemas|streaming|streamıng|coming|comıng")
    }
}

/**
 * A trailer's Turkish subtitles (kullanıcı, 24 Aralık: "otomatik çeviri … altyazı bulamadığımız
 * fragmanlara", for the foreign ones in their own language). Its own Turkish text as it is; else what is
 * said in its own language, put together sentence by sentence and translated whole, for the whole trailer
 * at once, and written where it is said.
 *
 * YouTube translates each row by itself (half sentences), and refuses the translation (429) more often
 * than not; the text itself it gives. Measured on 213 foreign trailers (24 Aralık): the text 0.46 s, the
 * translation 0.28 s. Google Translate's own two doors are asked in turn, YouTube's translation last.
 */
internal object TrailerWords {
    /** How long the first door is waited for alone. */
    private const val DOOR_MS = 2_500L
    private const val FIRST = "https://translate-pa.googleapis.com/v1/translateHtml"
    private const val SECOND = "https://translate.googleapis.com/translate_a/single?client=gtx&tl=tr&dt=t&dj=1"
    /** The key Google's website translator carries on every page that uses it; not a secret, not LeXia's. */
    private const val PAGE_KEY = "AIzaSyATBXajvzQLTDHEQbcpq0Ihe0vWDHmO520"
    private const val KEEP = 200
    private const val ROW = 42
    /** How many letters are translated as one talk: a whole trailer's, most of the time. */
    private const val TALK = 2_400

    private val TR = Locale("tr", "TR")
    private val http get() = YouTubeStreams.http
    private val workers by lazy { Workers.cached() }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private var first = FIRST
    private var second = SECOND
    private var folder: File? = null
    private var foldered = false
    private val kept = object : LinkedHashMap<String, TrailerLines>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, TrailerLines>) = size > 40
    }

    /** For tests: other doors, another folder (null: none), nothing remembered. */
    internal fun reset(first: String, second: String, folder: File?) {
        this.first = first
        this.second = second
        this.folder = folder
        foldered = true
        synchronized(kept) { kept.clear() }
    }

    /**
     * Which of a trailer's texts becomes its Turkish lines: its own Turkish one; of Turkish speech, what
     * YouTube heard; else another language's (people-made before machine-made, English first). None when
     * its picture carries the Turkish words already.
     */
    fun pick(f: TrailerFacts): TrailerText? {
        val texts = f.texts.filter { it.address.startsWith("http") }
        texts.firstOrNull { it.turkish && !it.heard }?.let { return it }
        if (f.spoken) return texts.firstOrNull { it.turkish }
        if (f.subtitled) return null
        return texts.minWithOrNull(compareBy({ it.heard }, { !it.english }))
    }

    /**
     * The Turkish lines of trailer [id], in the background; [done] on the main thread: none when it needs
     * none (they are in its picture, or nobody wrote it down), null when they could not be had. [agent]: the
     * browser its addresses were given to.
     */
    fun get(id: String, facts: TrailerFacts, agent: String, done: (TrailerLines?) -> Unit) {
        synchronized(kept) { kept[id] }?.let { done(it); return }
        workers.execute {
            val lines = try { load(id, facts, agent) } catch (_: Exception) { null }
            main.post { done(lines) }
        }
    }

    /** [get], here and now; not on the main thread. */
    internal fun load(trailer: String, facts: TrailerFacts, agent: String): TrailerLines? {
        // A title's own trailer may be another video tomorrow: its lines are kept by the video.
        val id = facts.texts.firstOrNull { it.own }?.let { "LXA" + it.address.substringAfter('#') } ?: trailer
        remembered(id)?.let { return it }
        var left = facts
        while (true) {
            val text = pick(left) ?: break
            val json = (if (text.srt) (if (text.own) OwnWords.of(text.address) else fetch(text.address, agent))?.let { fromSrt(it) } else fetch(json3(text.address), agent)) ?: return null
            val lines = when {
                text.turkish && text.heard -> heardTurkish(json)
                text.turkish -> written(json)
                else -> translated(text, json, agent) ?: return null
            }
            if (lines.isNotEmpty()) return TrailerLines(lines, facts.spoken, facts.foreignWords).also { remember(id, it) }
            // Another language's text is no use over Turkish speech.
            if (facts.spoken && text.heard) break
            // YouTube sometimes lists a text whose file is empty: the next best one.
            left = left.copy(texts = left.texts - text)
        }
        return TrailerLines(emptyList(), facts.spoken, facts.foreignWords).also { synchronized(kept) { kept[id] = it } }
    }

    /**
     * What YouTube heard of Turkish speech. Its newer ear writes sentences; the older one, with no full
     * stops, was wrong too often to be shown (Çizmeli Kedi: "sen beni Alıçlı kelime ama çok süt").
     */
    private fun heardTurkish(json: String): List<TrailerLine> {
        val said = sentences(json).filter { s -> s.text.count { it.isLetter() } > 1 }
        val words = said.sumOf { it.words.size }
        val ends = said.sumOf { s -> s.words.count { END.containsMatchIn(it.text) } }
        // English in a file called Turkish (its picture carries the Turkish words).
        val turkish = said.sumOf { s -> s.words.count { w -> w.text.any { it in "çğışöüÇĞİŞÖÜ" } } }
        return if (words == 0 || ends * 25 < words || turkish * 10 < words) emptyList() else settle(said.flatMap { spread(it, it.text) })
    }

    private fun translated(text: TrailerText, json: String, agent: String): List<TrailerLine>? {
        val said = sentences(json)
        if (said.isEmpty()) return emptyList()
        val turkish = translate(said.map { it.text }, text.language)
            // Both doors shut: YouTube's own translation, when it gives it.
            ?: return if (text.srt) null else fetch(json3(text.address) + "&tlang=tr", agent)?.let { written(it) }?.takeIf { it.isNotEmpty() }
        return settle(said.indices.flatMap { i -> spread(said[i], calm(said[i].text, turkish[i].trim())) })
    }

    /** The translator shouts short words ("No!" → "HAYIR!"); what is shouted in the trailer stays so. */
    private fun calm(said: String, turkish: String): String {
        val t = if (turkish == turkish.uppercase(TR) && said != said.uppercase(Locale.ROOT)) turkish.lowercase(TR) else turkish
        // "Bu Aralık ayında," before the next line's "yalnızca sinemalarda."
        return (if (said.endsWith(',')) t else t.trimEnd(',')).replaceFirstChar { it.titlecase(TR) }
    }

    // ---------- What is said ----------

    internal class Word(val text: String, val from: Long, val to: Long, val turn: Boolean)
    internal class Sentence(val words: List<Word>) { val text = words.joinToString(" ") { it.text } }

    /** What stands beside the words: [music], (sighs). */
    private val ASIDE = Regex("""\[[^]]*]|\([^)]*\)|（[^）]*）|【[^】]*】|</?(?:i|b|u|font)\b[^>]*>""")
    private val TURN = Regex("""^\s*(?:-|–|—|>>)\s*""")
    private val SHOUTED_NAME = Regex("""^[\p{Lu}\d][\p{Lu}\d .'’#-]{1,24}:\s+""")
    private val NAME = Regex("""^\p{Lu}[\p{L}'’]+(?: \p{Lu}[\p{L}'’]+)?:\s+""")
    /** A name on a row of its own; the words under it are that person's. */
    private val NAME_ROW = Regex("""^\p{Lu}[\p{L}\d .'’#-]{0,24}:$""")
    private val END = Regex("""[.!?…。！？]["”’')\]]*$""")
    private val SHORT = setOf("mr.", "mrs.", "ms.", "dr.", "st.", "vs.", "jr.", "sr.", "no.")

    private fun plain(t: String) = t.replace("&amp;", "&").replace("&nbsp;", " ").replace("\u200b", "").replace('\u00a0', ' ')

    /** [text]'s rows with only what is said in them; `true`: another one speaks. */
    private fun rowsOf(text: String, named: Boolean): List<Pair<Boolean, String>> {
        if ('♪' in text || '♫' in text) return emptyList()
        var next = false
        return ASIDE.replace(plain(text), " ").split('\n').mapNotNull { row ->
            var turn = next
            var t = row.trim()
            next = false
            for (mark in listOf(TURN, SHOUTED_NAME, NAME)) {
                if (mark === NAME && !named) continue
                mark.find(t)?.let { turn = true; t = t.substring(it.range.last + 1) }
            }
            t = t.replace(Regex("\\s+"), " ").trim()
            if (NAME_ROW.matches(t)) { next = true; null }
            else if (t.any { it.isLetterOrDigit() }) turn to t else null
        }
    }

    private class Event(val from: Long, val lasts: Long, val timed: Boolean, val pieces: List<Pair<String, Long>>) {
        val text get() = pieces.joinToString("") { it.first }
    }

    private fun events(json: String): List<Event> {
        val all = JSONObject(json).optJSONArray("events") ?: return emptyList()
        return (0 until all.length()).mapNotNull { i ->
            val e = all.optJSONObject(i) ?: return@mapNotNull null
            val segs = e.optJSONArray("segs") ?: return@mapNotNull null
            val list = (0 until segs.length()).mapNotNull { segs.optJSONObject(it) }
            Event(e.optLong("tStartMs"), e.optLong("dDurationMs"), e.has("wWinId") || list.any { it.has("tOffsetMs") },
                list.map { it.optString("utf8") to it.optLong("tOffsetMs") }).takeIf { it.text.isNotBlank() }
        }
    }

    /** Two or more rows open with a name ("Drasa: …"): this text says who speaks. */
    private fun named(events: List<Event>) = events.sumOf { e -> e.text.split('\n').count { NAME.containsMatchIn(it.trim()) } } >= 2

    private fun words(json: String): List<Word> {
        val events = events(json)
        val named = named(events)
        class Raw(var text: String, val from: Long, val to: Long, val turn: Boolean)
        val raw = ArrayList<Raw>()
        for (e in events) {
            if (e.timed) {
                // By ear: every word with its own moment; one without a space before it belongs to the last.
                var fresh = true
                for ((t, at) in e.pieces) {
                    val turn = TURN.containsMatchIn(t) && ">>" in t
                    val w = ASIDE.replace(plain(t).replace(">>", ""), " ").trim()
                    if (w.none { it.isLetterOrDigit() } || '♪' in w) continue
                    if (!fresh && !t.startsWith(' ') && raw.isNotEmpty()) raw.last().text += w
                    else raw += Raw(w, e.from + at, 0L, turn)
                    fresh = false
                }
                continue
            }
            // Written by people: a line's words share its time by their length.
            val rows = rowsOf(e.text, named)
            val all = rows.sumOf { it.second.length + 1 }
            var done = 0
            for ((turn, row) in rows) row.split(' ').forEachIndexed { k, w ->
                val from = e.from + e.lasts * done / all
                done += w.length + 1
                raw += Raw(w, from, e.from + e.lasts * done / all, turn && k == 0)
            }
        }
        return raw.mapIndexed { i, w ->
            val next = raw.getOrNull(i + 1)?.from ?: Long.MAX_VALUE
            Word(w.text, w.from, if (w.to > 0L) w.to else minOf(maxOf(next, w.from), w.from + 120 + 70L * w.text.length), w.turn)
        }
    }

    /**
     * What is said, sentence by sentence: a sentence runs over rows and lines, and another speaker or a
     * long silence ends it. An older machine text has no full stops: it is cut where the speaker takes a breath.
     */
    internal fun sentences(json: String): List<Sentence> {
        val all = words(json)
        val bare = all.size >= 12 && events(json).any { it.timed } && all.count { END.containsMatchIn(it.text) } * 25 < all.size
        val out = ArrayList<Sentence>()
        var now = ArrayList<Word>()
        for ((i, w) in all.withIndex()) {
            now += w
            val next = all.getOrNull(i + 1)
            val rest = if (next == null) Long.MAX_VALUE else next.from - w.to
            val over = END.containsMatchIn(w.text) && w.text.lowercase(Locale.ROOT) !in SHORT &&
                // "Wait... what?" goes on; "Wait..." and a silence does not.
                (rest >= 400 || !(w.text.endsWith("...") || w.text.endsWith("…")))
            if (next == null || next.turn || over || rest > (if (bare) 1_100 else 2_500) || (bare && now.size >= 8 && rest >= 300)) {
                out += Sentence(now)
                now = ArrayList()
            } else if (bare && now.size >= 18) {
                // No breath at all: at the longest one of the last ten words.
                val cut = (now.size - 10 until now.size - 1).maxByOrNull { now[it + 1].from - now[it].to }!! + 1
                out += Sentence(now.subList(0, cut).toList())
                now = ArrayList(now.subList(cut, now.size))
            }
        }
        // A word or two by themselves, with no full stop: what was heard there is anyone's guess.
        return if (bare) out.filter { it.words.size > 2 } else out
    }

    /** A Turkish text as it was written, line by line. */
    internal fun written(json: String): List<TrailerLine> {
        val events = events(json)
        // Heard by a machine (or YouTube's translation of such): rows of words, put together like the rest.
        if (events.any { it.timed }) return settle(sentences(json).flatMap { spread(it, it.text) })
        val named = named(events)
        return events.mapNotNull { e ->
            val rows = rowsOf(e.text, named)
            val talk = rows.size > 1 && rows.count { it.first } > 0
            if (rows.isEmpty()) null
            else TrailerLine(e.from, e.from + e.lasts, rows.joinToString("\n") { (turn, t) -> if (talk && turn) "- $t" else t })
        }
    }

    // ---------- Into Turkish ----------

    /**
     * [lines] in Turkish, one for one; null when neither door answers as it should. They are asked as the one talk they
     * are, each marked with its number, so that every line is understood by those around it (26 Aralık: "Run!" was
     * "Koşmak!", "I've got you" "Seni anladım", and one person was "sen" in a line and "siz" in the next). Each stands
     * by itself in the same question too: where the talk came back with a line's end in the next one, that is used.
     */
    private fun translate(lines: List<String>, language: String): List<String>? {
        val best = workers.submit(java.util.concurrent.Callable { inTalks(lines, language) })
        val soon = try { best.get(DOOR_MS, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.TimeoutException) { null }
        if (soon != null) return soon
        // It says nothing: the other door is asked meanwhile. Whoever is here first; the better one when both are.
        val other = byLine(lines)
        return if (other == null || best.isDone) best.get() ?: other else other
    }

    private fun inTalks(lines: List<String>, language: String): List<String>? {
        val from = if (language.startsWith("zh")) "zh-CN" else language.substringBefore('-').ifBlank { "auto" }
        try {
            val talks = talks(lines)
            val body = JSONArray().put(JSONArray().put(JSONArray(talks + lines.map { TextUtils.htmlEncode(it) })).put(from).put("tr")).put("wt_lib")
            send(Request.Builder().url(first).header("X-Goog-Api-Key", PAGE_KEY)
                .post(body.toString().toByteArray().toRequestBody("application/json+protobuf".toMediaType())).build())?.let { answer ->
                val out = JSONArray(answer).getJSONArray(0)
                if (out.length() == talks.size + lines.size) {
                    val told = HashMap<Int, String>()
                    for (i in talks.indices) told.putAll(untangled(out.getString(i), lines))
                    return lines.indices.map { told[it] ?: unmarked(out.getString(talks.size + it)) }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun byLine(lines: List<String>): List<String>? =
        try {
            send(Request.Builder().url("$second${if ('?' in second) "&" else "?"}sl=auto")
                .post(okhttp3.FormBody.Builder().add("q", lines.joinToString("\n")).build()).build())?.let { answer ->
                val parts = JSONObject(answer).getJSONArray("sentences")
                (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("trans") }.trim('\n').split('\n')
                    .takeIf { it.size == lines.size }
            }
        } catch (_: Exception) {
            null
        }

    /** [lines] as talks of about [TALK] letters at most: `<a i=0>Did you hear that?</a> <a i=1>Hear what?</a>`. */
    private fun talks(lines: List<String>): List<String> {
        val out = ArrayList<StringBuilder>()
        lines.forEachIndexed { i, l ->
            if (out.isEmpty() || out.last().length + l.length > TALK) out += StringBuilder()
            out.last().append("<a i=").append(i).append('>').append(TextUtils.htmlEncode(l)).append("</a> ")
        }
        return out.map { it.toString().trim() }
    }

    private val MARKED = Regex("""<a i=['"]?(\d+)['"]?>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)

    /** The lines of a translated [talk] by their number; only those that came back whole, in one piece, with nothing left outside. */
    internal fun untangled(talk: String, lines: List<String>): Map<Int, String> {
        val marks = MARKED.findAll(talk).toList()
        val out = HashMap<Int, String>()
        val bad = HashSet<Int>()
        var end = 0
        var last = -1
        fun lost(from: Int, to: Int) = unmarked(talk.substring(from, to)).any { it.isLetterOrDigit() }
        for (m in marks) {
            val i = m.groupValues[1].toIntOrNull() ?: continue
            if (lost(end, m.range.first)) { bad += i; bad += last }
            val inside = m.groupValues[2]
            val t = unmarked(inside).replace(Regex("\\s+"), " ").trim()
            // "Söz vermiştim" and "seni koruyacağıma.": two lines grown into one sentence.
            val cut = i in lines.indices && END.containsMatchIn(lines[i]) && !END.containsMatchIn(t)
            if (cut || i !in lines.indices || "<a " in inside || t.none { it.isLetterOrDigit() } || out.put(i, t) != null) bad += i
            end = m.range.last + 1
            last = i
        }
        if (lost(end, talk.length)) bad += last
        return out - bad
    }

    private fun unmarked(html: String): String =
        Regex("&#(\\d+);").replace(html.replace(Regex("</?[a-zA-Z][^>]*>"), "")) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: m.value
        }
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    // ---------- On the screen ----------

    /** Words a new row or line may well begin with. */
    private val JOINTS = setOf("ve", "ama", "çünkü", "ki", "fakat", "ya", "ya da", "veya", "ancak", "eğer", "ne", "sonra", "yoksa")

    /** Where to break [t] so that what comes before is about [aim] letters long, between [least] and [most]: after a comma, before "ve". */
    private fun breakAt(t: String, aim: Int, least: Int, most: Int): Int {
        var best = -1
        var cost = Int.MAX_VALUE
        for (i in t.indices) if (t[i] == ' ' && i in least..most) {
            var c = Math.abs(i - aim)
            if (t[i - 1] in ",;:.!?…–") c -= 14
            if (t.substring(i + 1).substringBefore(' ').lowercase(TR) in JOINTS) c -= 6
            if (c < cost) { cost = c; best = i }
        }
        return best
    }

    /** [t] on one row, or on two as even as can be. */
    internal fun rows(t: String): String {
        if (t.length <= ROW) return t
        val i = breakAt(t, t.length / 2, maxOf(1, t.length - ROW), ROW).takeIf { it > 0 } ?: breakAt(t, t.length / 2, 1, t.length)
        return if (i > 0) t.substring(0, i) + "\n" + t.substring(i + 1) else t
    }

    /** [turkish], in pieces of at most two rows, each where [said] has come as far. */
    internal fun spread(said: Sentence, turkish: String): List<TrailerLine> {
        val words = said.words
        val most = 2 * ROW - 4
        val pieces = ArrayList<String>()
        var left = turkish
        while (left.length > most) {
            val n = (left.length + most - 1) / most
            val i = breakAt(left, left.length / n, maxOf(1, left.length - (n - 1) * most), most).takeIf { it > 0 }
                ?: left.indexOf(' ', most).takeIf { it > 0 } ?: break
            pieces += left.substring(0, i)
            left = left.substring(i + 1)
        }
        if (left.isNotBlank()) pieces += left
        val all = words.sumOf { it.text.length + 1 }
        val whole = pieces.sumOf { it.length + 1 }
        var from = words.first().from
        var said1 = 0
        return pieces.mapIndexed { k, p ->
            said1 += p.length + 1
            if (k == pieces.lastIndex) return@mapIndexed TrailerLine(from, maxOf(words.last().to, from + 1), rows(p))
            // The word reached by then; a pause of the speaker close by is the better place.
            var at = 0
            var w = 0
            while (w < words.lastIndex && at + words[w].text.length + 1 <= all.toLong() * said1 / whole) at += words[w++].text.length + 1
            val cut = (maxOf(1, w - 3)..minOf(words.lastIndex, w + 3)).filter { words[it].from - words[it - 1].to >= 400 }
                .maxByOrNull { words[it].from - words[it - 1].to } ?: maxOf(1, w)
            val line = TrailerLine(from, maxOf(words[minOf(cut, words.size) - 1].to, from + 1), rows(p))
            from = maxOf(words[minOf(cut, words.lastIndex)].from, line.to)
            line
        }
    }

    /** How long [t] takes to read, in ms. */
    private fun need(t: String) = maxOf(1_200L, 60L * t.length)

    /** Each long enough to be read, up to the next one; two quick ones stand together, one under the other. */
    internal fun settle(lines: List<TrailerLine>): List<TrailerLine> {
        val out = ArrayList<TrailerLine>()
        for (l in lines) {
            val last = out.lastOrNull()
            if (last != null && l.from - last.from < need(last.text) && l.from - last.to < 400 &&
                '\n' !in last.text && '\n' !in l.text && last.text.length <= ROW && l.text.length <= ROW)
                out[out.lastIndex] = TrailerLine(last.from, l.to, last.text + "\n" + l.text)
            else out += l
        }
        return out.mapIndexed { i, l ->
            val next = out.getOrNull(i + 1)?.from ?: Long.MAX_VALUE
            var to = maxOf(l.to, l.from + need(l.text))
            // No blink between two that follow each other.
            if (next - to < 700) to = next
            TrailerLine(l.from, minOf(to, next), l.text)
        }.filter { it.to > it.from }
    }

    // ---------- Fetched and kept ----------

    private val SRT_TIME = Regex("(\\d+):(\\d+):(\\d+)[,.](\\d+)\\s*-->\\s*(\\d+):(\\d+):(\\d+)[,.](\\d+)")
    /** What the machine writes where nobody speaks. */
    private val NOTHING_SAID = Regex("izlediğiniz için teşekkür|altyazı m\\.?k|sous-titr|radio-canada|amara\\.org|abone ol|thanks? (?:you )?for watching|subtitles by", RegexOption.IGNORE_CASE)

    /** A subtitle file in YouTube's shape, without the lines nobody said. */
    internal fun fromSrt(srt: String): String {
        val events = JSONArray()
        for (block in srt.replace("\r", "").split(Regex("\n\\s*\n"))) {
            val m = SRT_TIME.find(block) ?: continue
            val (h1, m1, s1, f1) = m.destructured
            val t = m.groupValues.drop(5)
            fun ms(h: String, min: String, s: String, f: String) = ((h.toLong() * 60 + min.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()
            val from = ms(h1, m1, s1, f1)
            val to = ms(t[0], t[1], t[2], t[3])
            val said = block.substring(m.range.last + 1).trim()
            if (to <= from || said.none { it.isLetterOrDigit() } || NOTHING_SAID.containsMatchIn(said)) continue
            events.put(JSONObject().put("tStartMs", from).put("dDurationMs", to - from).put("segs", JSONArray().put(JSONObject().put("utf8", said))))
        }
        return JSONObject().put("events", events).toString()
    }

    private fun json3(address: String): String {
        val clean = address.replace(Regex("[&?](?:fmt|tlang)=[^&]*"), "")
        return clean + (if ('?' in clean) "&" else "?") + "fmt=json3"
    }

    /** The text at [address]; asked once more when the line broke off. */
    private fun fetch(address: String, agent: String): String? {
        val ask = Request.Builder().url(address).header("User-Agent", agent).build()
        repeat(2) { k ->
            try {
                return send(ask)?.ifBlank { "{}" }
            } catch (_: Exception) {
                if (k == 0) try { Thread.sleep(300) } catch (_: InterruptedException) { return null }
            }
        }
        return null
    }

    private fun send(request: Request): String? = http.newCall(request).execute().use { r ->
        if (!r.isSuccessful) null else r.body?.byteStream()?.let { Net.readCapped(it, 1_000_000).toString(Charsets.UTF_8) }
    }

    private fun dir(): File? {
        if (!foldered) {
            foldered = true
            folder = Net.diskCache?.resolveSibling("yazi2")
            // The lines translated one by one, until 26 Aralık.
            Net.diskCache?.resolveSibling("yazi")?.deleteRecursively()
        }
        return folder
    }

    private fun remembered(id: String): TrailerLines? {
        synchronized(kept) { kept[id] }?.let { return it }
        return try {
            val rows = dir()?.let { File(it, id) }?.takeIf { it.exists() }?.readLines() ?: return null
            val lines = rows.drop(1).map { row ->
                val p = row.split('\t', limit = 3)
                TrailerLine(p[0].toLong(), p[1].toLong(), p[2].replace('\u2028', '\n'))
            }
            TrailerLines(lines, 's' in rows[0], 'h' in rows[0]).also { synchronized(kept) { kept[id] = it } }
        } catch (_: Exception) {
            null
        }
    }

    /** One row says how they are shown, then a row for each line. */
    private fun remember(id: String, lines: TrailerLines) {
        synchronized(kept) { kept[id] = lines }
        try {
            val dir = dir() ?: return
            dir.mkdirs()
            File(dir, id).writeText((listOf((if (lines.spoken) "s" else "") + (if (lines.high) "h" else "")) +
                lines.lines.map { "${it.from}\t${it.to}\t${it.text.replace('\n', '\u2028')}" }).joinToString("\n"))
            val all = dir.listFiles() ?: return
            if (all.size > KEEP) all.sortedBy { it.lastModified() }.take(all.size - KEEP + 40).forEach { it.delete() }
        } catch (_: Exception) {
        }
    }
}
