package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What Gemini (free key) adds to TMDB: a Turkish summary and slogan where TMDB has none, the name a
 * title is known by in Turkey, its real genres, mood, topics and a short family note.
 *
 * Most of it comes ready from the daily job (ai.json, next to pick.json): the TV asks Gemini itself
 * only for a title it opens that is not in that file, and for a season whose episodes TMDB has no
 * Turkish names for; each once, kept on the device, at most [DAILY] questions a day. Without a way in
 * ([transport]; the key is never put in the APK), without internet or past the limit everything
 * stays as TMDB and the daily file gave it.
 */
object Smart {
    class Info(
        /** The name it is known by in Turkey, when TMDB has another one; empty otherwise. */
        val title: String,
        val overview: String,
        val tagline: String,
        val genres: List<String>,
        val moods: List<String>,
        val topics: List<String>,
        /** "uygun", "dikkat", "uygun değil" or empty. */
        val family: String,
        /** "Korkutucu sahneler var": why it may not suit a family evening; empty otherwise. */
        val note: String
    )

    private const val DAILY = 25
    private val MODELS = listOf("gemini-3.1-flash-lite", "gemini-flash-lite-latest")
    /** A title or season whose question failed is not asked again for this long. */
    private const val RETRY_MS = 3 * 24 * 60 * 60 * 1000L

    /**
     * Sends one question to Gemini for [model]: (HTTP code, body). The key is never in the APK
     * (anyone could take it out of the file): the TV asks LeXia's own door on the files site,
     * which keeps the key ([site]). Tests put their own here.
     */
    fun interface Transport {
        fun post(model: String, body: ByteArray): Pair<Int, String>
    }

    @Volatile var transport: Transport? = null

    /** LeXia's own door on the files site (functions/ai.js): the key stays there. */
    private fun site(base: String) = Transport { model, body ->
        val c = java.net.URL("$base/ai?model=$model").openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 25000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            // The door answers only LeXia (functions/ai.js).
            c.setRequestProperty("X-LeXia", "lexia-tv")
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            code to if (code == 200) Net.readCapped(c.inputStream, 512 * 1024).toString(Charsets.UTF_8) else ""
        } finally {
            c.disconnect()
        }
    }

    @Volatile private var dir: File? = null
    @Volatile private var feed: Map<String, Info> = emptyMap()
    @Volatile private var own: JSONObject = JSONObject()
    @Volatile private var ownInfo: Map<String, Info> = emptyMap()
    private val lock = Any()

    val enabled: Boolean get() = transport != null

    /** At start, off the main thread: the daily file and what this TV asked before. */
    fun init(ctx: android.content.Context, then: (() -> Unit)? = null) {
        dir = ctx.filesDir
        if (transport == null && Net.SITE.startsWith("https://") && !Net.SITE.endsWith(".invalid")) transport = site(Net.SITE)
        Thread { reload(); then?.invoke() }.start()
    }

    /** Tests: a folder of their own, read now. */
    internal fun useDir(d: File) {
        dir = d
        reload()
    }

    /** After a new ai.json came with the film list. */
    fun reload() {
        val d = dir ?: return
        feed = try { parse(JSONObject(File(d, "ai.json").readText()).optJSONObject("m")) } catch (_: Exception) { feed }
        synchronized(lock) {
            own = try { JSONObject(File(d, "ai_local.json").readText()) } catch (_: Exception) { JSONObject() }
            ownInfo = parse(own.optJSONObject("m"))
        }
    }

    fun get(kind: String, id: Int): Info? {
        if (id <= 0) return null
        val k = (if (kind == "tv") "tv" else "movie") + ":" + id
        return feed[k] ?: ownInfo[k]
    }

    fun get(p: Pick): Info? = get(p.kind, p.id)

    private fun parse(m: JSONObject?): Map<String, Info> {
        if (m == null) return emptyMap()
        val out = HashMap<String, Info>(m.length() * 2)
        for (k in m.keys()) out[k] = info(m.optJSONObject(k) ?: continue)
        return out
    }

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotBlank() }

    private fun info(o: JSONObject) = Info(
        o.optString("t").take(80), o.optString("o").take(900), o.optString("s").take(120),
        strings(o.optJSONArray("g")).take(3), strings(o.optJSONArray("m")).take(3), strings(o.optJSONArray("k")).take(3),
        o.optString("f").take(12), o.optString("n").take(40)
    )

    // ---------- Asking on the TV ----------

    private fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        .apply { timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul") }.format(java.util.Date())

    /** One more question today, if the day's allowance is not used up. */
    private fun takeTurn(): Boolean = synchronized(lock) {
        if (!enabled || dir == null) return false
        val day = today()
        if (own.optString("day") != day) own.put("day", day).put("calls", 0).remove("stop")
        if (own.optBoolean("stop") || own.optInt("calls") >= DAILY) return false
        own.put("calls", own.optInt("calls") + 1)
        true
    }

    private fun save() {
        synchronized(lock) {
            val d = dir ?: return
            try {
                val tmp = File(d, "ai_local.json.tmp")
                tmp.writeText(own.toString())
                tmp.renameTo(File(d, "ai_local.json"))
            } catch (_: Exception) {
            }
        }
    }

    /** Why a question got no answer: [QUOTA] ends the day, [FAILED] only this title or season. */
    private val QUOTA = Any()
    private val FAILED = Any()

    /** Gemini's JSON answer, [QUOTA], [FAILED], or null when nothing was asked (no way in, the day's allowance used). */
    private fun ask(system: String, user: String, schema: JSONObject): Any? {
        val t = transport ?: return null
        if (!takeTurn()) return null
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", user)))))
            .put("generationConfig", JSONObject().put("temperature", 0.2)
                .put("responseMimeType", "application/json").put("responseSchema", schema)
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal")))
            .toString().toByteArray(Charsets.UTF_8)
        for (model in MODELS) {
            val (code, text) = try { t.post(model, body) } catch (_: Exception) { return FAILED }
            when (code) {
                200 -> {}
                // That model is gone: the next one.
                404 -> continue
                // Out of quota, or the way in refuses: no more questions until tomorrow.
                401, 403, 429 -> {
                    synchronized(lock) { own.put("stop", true) }
                    save()
                    return QUOTA
                }
                // 400 (this question), 5xx (a busy server): only this one waits.
                else -> return FAILED
            }
            return try {
                val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val out = (0 until (parts?.length() ?: 0)).joinToString("") { parts!!.optJSONObject(it)?.optString("text").orEmpty() }
                if (out.isBlank()) FAILED else org.json.JSONTokener(out).nextValue()
            } catch (_: Exception) {
                FAILED
            }
        }
        return FAILED
    }

    /** A question about [key] that failed lately is not asked again yet; [now] for tests. */
    private fun failedLately(key: String, now: Long): Boolean = synchronized(lock) {
        val at = own.optJSONObject("fail")?.optLong(key) ?: 0L
        at > 0 && now - at in 0 until RETRY_MS
    }

    private fun failed(key: String, now: Long) {
        synchronized(lock) {
            val f = own.optJSONObject("fail") ?: JSONObject().also { own.put("fail", it) }
            f.put(key, now)
            while (f.length() > 200) f.remove(f.keys().next())
        }
        save()
    }

    // One question per title or season at a time: a second screen asking the same waits for the first.
    private val busy = HashMap<String, java.util.concurrent.CountDownLatch>()

    private fun <T> once(key: String, block: () -> T, after: () -> T): T {
        var other: java.util.concurrent.CountDownLatch? = null
        val mine = java.util.concurrent.CountDownLatch(1)
        synchronized(busy) {
            other = busy[key]
            if (other == null) busy[key] = mine
        }
        other?.let {
            it.await(30, java.util.concurrent.TimeUnit.SECONDS)
            return after()
        }
        try {
            return block()
        } finally {
            synchronized(busy) { busy.remove(key) }
            mine.countDown()
        }
    }

    private fun str() = JSONObject().put("type", "STRING")
    private fun strs() = JSONObject().put("type", "ARRAY").put("items", str())

    private val TITLE_SCHEMA by lazy {
        val props = JSONObject()
        listOf("tr_title", "overview", "tagline", "family", "family_note").forEach { props.put(it, str()) }
        listOf("genres", "moods", "topics").forEach { props.put(it, strs()) }
        JSONObject().put("type", "OBJECT").put("properties", props)
            .put("required", JSONArray(listOf("tr_title", "overview", "tagline", "genres", "moods", "topics", "family", "family_note")))
    }

    // The same words as scripts/enrich.py, so a title asked here reads like one from the daily file.
    private val GENRES = listOf("Aksiyon", "Macera", "Animasyon", "Anime", "Komedi", "Suç", "Belgesel", "Dram", "Aile",
        "Fantastik", "Tarih", "Korku", "Müzik", "Gizem", "Romantik", "Bilim Kurgu", "Gerilim", "Savaş", "Western",
        "Biyografi", "Spor", "Yarışma", "Gerçeklik")
    private val MOODS = listOf("karanlık", "hafif", "gerilimli", "duygusal", "eğlenceli", "düşündürücü", "romantik",
        "yavaş tempolu", "hızlı tempolu", "umut verici", "ürkütücü", "aileyle izlenir")
    private val TOPICS = listOf("soygun", "zaman yolculuğu", "gerçek hikâye", "uzay", "hayatta kalma", "mahkeme", "intikam",
        "aile", "savaş", "dedektif", "distopya", "yapay zekâ", "süper kahraman", "büyüme hikâyesi", "seri katil",
        "casusluk", "spor", "müzik", "yol hikâyesi", "okul", "hapishane", "doğaüstü", "zombi", "felaket", "siyaset",
        "mafya", "dönem", "aşk", "dostluk", "macera", "mizah", "doğa")
    private val FAMILY = listOf("uygun", "dikkat", "uygun değil")

    private val TITLE_PROMPT = """Sen bir Türk film ve dizi editörüsün. Sana bir yapım JSON olarak veriliyor. Döndür:
- "tr_title": Türkiye'de başka bir Türkçe adla biliniyorsa o ad; emin değilsen ya da verilen ad doğruysa boş.
- "overview": "overview_en" varsa akıcı, doğal Türkçe çevirisi (en çok 3 cümle, sürprizi bozma); yoksa boş.
- "tagline": "tagline_en" varsa kısa, etkileyici Türkçe karşılığı; yoksa boş.
- "genres": En fazla 3, yalnızca: ${GENRES.joinToString(", ")}. "Anime" yalnızca Japon çizgi yapımları için.
- "moods": En fazla 3, yalnızca: ${MOODS.joinToString(", ")}.
- "topics": En fazla 3, yalnızca: ${TOPICS.joinToString(", ")}.
- "family": "uygun", "dikkat" ya da "uygun değil".
- "family_note": uygun değilse kısa neden (en çok 4 kelime, ör. "Korkutucu sahneler var"); uygunsa boş.
Bilmediğin yapımda uydurma."""

    /**
     * Asks Gemini about one title this TV opened that the daily file does not have; blocking, call it
     * off the main thread. The English summary and slogan are TMDB's, given when the Turkish ones are missing.
     */
    fun learn(p: Pick, overviewEn: String, taglineEn: String): Info? {
        get(p)?.let { return it }
        if (!enabled || p.id <= 0) return null
        val key = (if (p.isSeries) "tv" else "movie") + ":" + p.id
        return once(key, { learnNow(p, key, overviewEn, taglineEn) }, { get(p) })
    }

    private fun learnNow(p: Pick, key: String, overviewEn: String, taglineEn: String): Info? {
        get(p)?.let { return it }
        val now = System.currentTimeMillis()
        if (failedLately(key, now)) return null
        val input = JSONObject().put("kind", if (p.isSeries) "dizi" else "film").put("title", p.title)
            .put("original_title", p.originalTitle).put("year", p.year).put("overview_tr", p.overview.take(500))
        if (p.overview.isBlank() && overviewEn.isNotBlank()) input.put("overview_en", overviewEn.take(700))
        if (p.tagline.isBlank() && taglineEn.isNotBlank()) input.put("tagline_en", taglineEn)
        val answer = ask(TITLE_PROMPT, input.toString(), TITLE_SCHEMA)
        val a = answer as? JSONObject ?: run {
            // A broken or missing answer waits a few days; a used-up day or no way in costs nothing.
            if (answer === FAILED || (answer != null && answer !== QUOTA)) failed(key, now)
            return null
        }
        fun pick(list: String, allowed: List<String>) =
            JSONArray(strings(a.optJSONArray(list)).filter { it in allowed }.distinct().take(3))
        val family = a.optString("family").takeIf { it in FAMILY }.orEmpty()
        fun short(s: String, n: Int) = s.trim().replace(Regex("\\s+"), " ").takeIf { it.length <= n }.orEmpty()
        val o = JSONObject()
            .put("t", short(a.optString("tr_title"), 80).takeIf { !it.equals(p.title, true) }.orEmpty())
            .put("o", if (input.has("overview_en")) short(a.optString("overview"), 900) else "")
            .put("s", if (input.has("tagline_en")) short(a.optString("tagline"), 120) else "")
            .put("g", pick("genres", GENRES)).put("m", pick("moods", MOODS)).put("k", pick("topics", TOPICS))
            .put("f", family)
            .put("n", if (family == "dikkat" || family == "uygun değil") short(a.optString("family_note"), 40) else "")
        synchronized(lock) {
            val m = own.optJSONObject("m") ?: JSONObject().also { own.put("m", it) }
            m.put(key, o)
            // Kept small: the oldest go first past 400 titles.
            while (m.length() > 400) m.remove(m.keys().next())
            ownInfo = parse(m)
        }
        save()
        return ownInfo[key]
    }

    /** What was put into Turkish before for a season; asks nothing. */
    fun known(showId: Int, season: Int): Map<Int, Pair<String, String>> = keptEpisodes("$showId:$season")

    private fun keptEpisodes(base: String): Map<Int, Pair<String, String>> = synchronized(lock) {
        val e = own.optJSONObject("ep")?.optJSONObject(base) ?: return emptyMap()
        e.keys().asSequence().mapNotNull { k ->
            val a = e.optJSONArray(k) ?: return@mapNotNull null
            k.toIntOrNull()?.let { it to (a.optString(0) to a.optString(1)) }
        }.toMap()
    }

    private val EPISODE_SCHEMA by lazy {
        val item = JSONObject().put("type", "OBJECT").put("properties", JSONObject()
            .put("episode", JSONObject().put("type", "INTEGER")).put("title", str()).put("overview", str()))
            .put("required", JSONArray(listOf("episode", "title", "overview")))
        JSONObject().put("type", "ARRAY").put("items", item)
    }

    /**
     * Turkish names and summaries for one season's episodes that TMDB has only in English:
     * [episodes] is (number, English name, English summary). Kept per episode; each word is asked once, and
     * an episode a weekly series got since is asked too (26 Aralık: the whole season counted as asked, so a
     * new one stayed English). Summaries are long: [STORIES] a question, from episode [from] on.
     * Blocking, off the main thread. Returns number → (name, summary), either may be empty.
     */
    fun episodes(showId: Int, season: Int, episodes: List<Triple<Int, String, String>>, from: Int = 1): Map<Int, Pair<String, String>> {
        if (showId <= 0 || episodes.isEmpty()) return emptyMap()
        val base = "$showId:$season"
        if (!enabled || unasked(base, episodes, from).isEmpty()) return keptEpisodes(base)
        return once("ep:$base", { episodesNow(base, episodes, from) }, { keptEpisodes(base) })
    }

    private const val STORIES = 10

    /** The words still to be asked, nearest to [from] first; a word asked before is empty in them. */
    private fun unasked(base: String, episodes: List<Triple<Int, String, String>>, from: Int): List<Triple<Int, String, String>> {
        val have = keptEpisodes(base)
        // 1 = its name was asked, 2 = its summary (before 26 Aralık: one mark for the whole season).
        val asked = synchronized(lock) {
            val a = own.optJSONObject("asked")?.optJSONObject(base)
            episodes.associate { it.first to (a?.optInt(it.first.toString()) ?: 0) }
        }
        var stories = 0
        return episodes.sortedBy { if (it.first >= from) it.first - from else 1000 + from - it.first }.mapNotNull { (n, name, story) ->
            val bits = asked[n] ?: 0
            val askName = name.takeIf { it.isNotBlank() && bits and 1 == 0 && have[n]?.first.isNullOrBlank() }.orEmpty()
            val askStory = story.takeIf { it.isNotBlank() && bits and 2 == 0 && have[n]?.second.isNullOrBlank() && stories < STORIES }.orEmpty()
            if (askStory.isNotEmpty()) stories++
            if (askName.isEmpty() && askStory.isEmpty()) null else Triple(n, askName, askStory)
        }.take(40)
    }

    private fun episodesNow(
        base: String,
        episodes: List<Triple<Int, String, String>>,
        from: Int
    ): Map<Int, Pair<String, String>> {
        val have = keptEpisodes(base)
        // Another screen may have asked them while this one waited for its turn.
        val missing = unasked(base, episodes, from)
        if (missing.isEmpty()) return have
        val now = System.currentTimeMillis()
        if (failedLately("ep:$base", now)) return have
        val input = JSONArray(missing.map {
            JSONObject().put("episode", it.first).put("title_en", it.second.take(120)).put("overview_en", it.third.take(500))
        })
        val prompt = "Bir dizinin bölümleri veriliyor. Her bölüm için \"title_en\" adının doğal Türkçe karşılığını " +
            "(özel adlar olduğu gibi kalır, zaten Türkçeyse değiştirme) ve \"overview_en\" özetinin akıcı Türkçe çevirisini döndür; boş olanı boş bırak. " +
            "Aynı \"episode\" numarasıyla."
        val answer = ask(prompt, input.toString(), EPISODE_SCHEMA)
        val a = answer as? JSONArray ?: run {
            if (answer === FAILED || (answer != null && answer !== QUOTA)) failed("ep:$base", now)
            return have
        }
        synchronized(lock) {
            val all = own.optJSONObject("ep") ?: JSONObject().also { own.put("ep", it) }
            val e = all.optJSONObject(base) ?: JSONObject().also { all.put(base, it) }
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val n = o.optInt("episode")
                val q = missing.firstOrNull { it.first == n } ?: continue
                // Only what was asked: a name kept before stays when its summary comes.
                val before = have[n]
                e.put(n.toString(), JSONArray()
                    .put(if (q.second.isEmpty()) before?.first.orEmpty() else o.optString("title").trim().take(120))
                    .put(if (q.third.isEmpty()) before?.second.orEmpty() else o.optString("overview").trim().take(900)))
            }
            val asked = own.optJSONObject("asked") ?: JSONObject().also { own.put("asked", it) }
            val marks = asked.optJSONObject(base) ?: JSONObject().also { asked.put(base, it) }
            for ((n, name, story) in missing) marks.put(n.toString(),
                marks.optInt(n.toString()) or (if (name.isEmpty()) 0 else 1) or (if (story.isEmpty()) 0 else 2))
            // Kept small: the oldest seasons go first past 60, and may be asked again.
            while (all.length() > 60) all.keys().next().let { all.remove(it); asked.remove(it) }
            while (asked.length() > 200) asked.remove(asked.keys().next())
        }
        save()
        return keptEpisodes(base)
    }
}
