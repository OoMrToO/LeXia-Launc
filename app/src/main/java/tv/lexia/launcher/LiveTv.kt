package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import com.nuvio.tv.LeXiaLive
import com.nuvio.tv.LeXiaLiveSources
import com.nuvio.tv.LeXiaPlayerActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Canlı TV: the owner's subscription (a MAG portal, [Stalker]) and every live channel of the
 * switched-on add-ons, as one list. The same channel from several places is one card with all
 * its sources behind it: the subscription first, then the add-ons; the player moves on to the
 * next when one does not play ([LeXiaLive]). What is on now comes from the portal's guide, and
 * its picture from TMDB when the programme is a film or a series. Network work off the main thread.
 */
internal object LiveTv {

    class Source(val portal: Boolean, val ref: String, val channelId: String, val addonBase: String, val type: String, val label: String) {
        fun toJson(): JSONObject = JSONObject().put("p", portal).put("r", ref).put("c", channelId).put("b", addonBase).put("t", type).put("l", label)
        companion object {
            fun from(o: JSONObject) = Source(o.optBoolean("p"), o.optString("r"), o.optString("c"), o.optString("b"), o.optString("t"), o.optString("l"))
        }
    }

    /**
     * [name], [number], [logo] and [group] are as the owner sees them (their own name, number and
     * category when they gave one); [real], [realNumber], [realLogo], [realGroup] as the list gives
     * them (the guide is found by [real]).
     */
    class Channel(
        val key: String, val name: String, val number: Int, val logo: String, val group: String, val sources: List<Source>,
        val real: String = name, val realNumber: Int = number, val realLogo: String = logo, val realGroup: String = group
    ) {
        val portalId: String get() = sources.firstOrNull { it.portal }?.channelId.orEmpty()
        fun toJson(): JSONObject = JSONObject().put("k", key).put("n", real).put("u", realNumber).put("o", realLogo).put("g", realGroup)
            .put("s", JSONArray().apply { sources.forEach { put(it.toJson()) } })
        companion object {
            fun from(o: JSONObject): Channel? {
                val arr = o.optJSONArray("s") ?: return null
                val sources = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Source::from) }
                if (sources.isEmpty()) return null
                val name = shownName(o.optString("n"))
                return Channel(o.optString("k"), name, o.optInt("u"), o.optString("o").ifBlank { LiveLogos.of(name) }, o.optString("g"), sources)
            }
        }
    }

    /** What is on a channel: now, and the one after. [art] is a TMDB backdrop path, or empty. */
    class Now(val title: String, val start: Long, val end: Long, val about: String, val next: String, val nextAt: Long, val art: String, val pick: Pick? = null) {
        /** What it is when known: "Dizi · 2019 · Dram". */
        val meta: String get() = pick?.let { p -> listOf(if (p.isSeries) "Dizi" else "Film", p.year, p.genres.firstOrNull().orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") }.orEmpty()
        val progress: Float get() = if (end > start) ((System.currentTimeMillis() - start).toFloat() / (end - start)).coerceIn(0f, 1f) else -1f
        val current: Boolean get() = System.currentTimeMillis() in start until end
    }

    @Volatile var channels: List<Channel> = emptyList()
        private set
    /** The channel groups, in the order the subscription gives them. */
    @Volatile var groups: List<String> = emptyList()

    /**
     * A channel the subscription and an add-on both have is the subscription's card, in its
     * category; in Eklentiler it is in the add-on's category instead (card key → that category).
     */
    @Volatile var addonGroups: Map<String, String> = emptyMap()
        private set
    @Volatile private var loadedAt = 0L
    /** Why the last load found nothing ("Portala ulaşılamadı"), shown on the page. */
    @Volatile var problem: String = ""
        private set

    private val now = ConcurrentHashMap<String, Now>()
    private val nowAskedAt = ConcurrentHashMap<String, Long>()
    private val art = ConcurrentHashMap<String, String>()
    private val links = ConcurrentHashMap<String, Pair<String, Long>>()
    /** A subscription link being asked for right now: a second ask for it waits for that one instead. */
    private val asking = ConcurrentHashMap<String, java.util.concurrent.FutureTask<String?>>()
    private val addonStreams = ConcurrentHashMap<String, Pair<List<MediaStream>, Long>>()

    @Volatile private var stalker: Stalker? = null
    @Volatile private var stalkerOf = ""

    fun configured(ctx: Context): Boolean {
        val p = Prefs(ctx)
        return p.livePortal.isNotBlank() && Stalker.validMac(p.liveMac)
    }

    fun stalker(ctx: Context): Stalker? {
        val p = Prefs(ctx)
        if (!configured(ctx)) return null
        val of = p.livePortal + "|" + p.liveMac
        if (of != stalkerOf || stalker == null) {
            stalker = Stalker(p.livePortal, p.liveMac)
            stalkerOf = of
        }
        return stalker
    }

    fun fresh(): Boolean = channels.isNotEmpty() && System.currentTimeMillis() - loadedAt < 30 * 60_000L

    /** The list is read again the next time Canlı TV opens (a setting changed what it holds). */
    fun forgetLoaded() {
        loadedAt = 0L
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "live_tv.json")

    /**
     * Reads the kept list into memory off the main thread, once, so a page that opens next has
     * it at once ([then] on the main thread when it is in). Nothing when it is already in.
     */
    fun warm(ctx: Context, then: (() -> Unit)? = null) {
        if (channels.isNotEmpty() || !file(ctx).exists()) return
        val app = ctx.applicationContext
        Thread {
            try { cached(app) } catch (_: Throwable) {}
            then?.let { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }
        }.apply { isDaemon = true; start() }
    }

    /** The list as it was last time, for an instant page; empty when there is none. */
    fun cached(ctx: Context): List<Channel> {
        if (!memoryRead) {
            memoryRead = true
            readMemory(ctx)
            LiveLogos.load(ctx)
        }
        if (channels.isNotEmpty()) return channels
        return try {
            val o = JSONObject(file(ctx).readText())
            val arr = o.optJSONArray("c") ?: return emptyList()
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Channel::from) }
            val g = o.optJSONArray("g")
            groups = (0 until (g?.length() ?: 0)).map { g!!.optString(it) }
            addonGroups = readAddonGroups(o.optJSONObject("ag"))
            channels = own(ctx, list)
            channels
        } catch (e: Throwable) {
            // Not only a broken file: a list too big for memory must not close LeXia either.
            emptyList()
        }
    }

    /** What the subscription gave: its categories and its channels. */
    class PortalAnswer(val genres: List<Stalker.Genre>, val channels: List<Stalker.Channel>)

    /** Where the channels are read from (tests put their own here). */
    internal class Sources(
        val portal: (() -> PortalAnswer)?,
        val addons: () -> List<MediaAddonRepository.LiveChannel>,
        val providers: () -> List<LeXiaLiveSources.Channel>,
        val radios: () -> List<LiveRadio.Station> = { emptyList() },
        val free: () -> List<LiveFree.Stream> = { emptyList() }
    )

    @Volatile internal var sourcesForTest: ((Context) -> Sources)? = null
    /** How long the list waits for the subscription; a later answer is added when it comes. */
    @Volatile internal var portalWaitMs = 60_000L
    /** Told when the list changed by itself (a late answer from the subscription). Any thread. */
    @Volatile var onChanged: (() -> Unit)? = null

    private val loadGate = Any()
    private var running: Pair<String, java.util.concurrent.FutureTask<List<Channel>>>? = null
    private val commitLock = Any()
    /** When the read behind the list kept now started (only a whole read counts). */
    @Volatile private var committedFrom = 0L

    /** Which subscription the list belongs to ("" when none is set up). */
    private fun identity(ctx: Context): String {
        val p = Prefs(ctx)
        return if (configured(ctx)) p.livePortal + "|" + p.liveMac else ""
    }

    private fun sources(app: Context): Sources {
        sourcesForTest?.let { return it(app) }
        val portal = stalker(app)
        return Sources(
            portal?.let { s -> { PortalAnswer(s.genres(), s.channels()) } },
            { try { MediaAddonRepository(app).liveChannels() } catch (e: Exception) { emptyList() } },
            { providerChannels(app) },
            { try { LiveRadio.stations(app) } catch (e: Exception) { emptyList() } },
            { LiveFree.streams(app) }
        )
    }

    /**
     * Reads every channel again (the portal and the add-ons, side by side) and keeps the list. Two
     * reads at once for the same subscription are one read. A subscription that answers late does
     * not empty the list: its last answer stands in (not saved to disk), and the late answer is
     * added when it comes ([onChanged]).
     */
    fun load(ctx: Context): List<Channel> {
        val app = ctx.applicationContext
        val id = identity(app)
        var mine = false
        val task = synchronized(loadGate) {
            running?.takeIf { it.first == id }?.second
                ?: java.util.concurrent.FutureTask { loadNow(app, id) }.also { running = id to it; mine = true }
        }
        if (mine) {
            try { task.run() } finally { synchronized(loadGate) { if (running?.second === task) running = null } }
        }
        return try { task.get() } catch (e: Exception) { channels }
    }

    private fun loadNow(app: Context, id: String): List<Channel> {
        if (!memoryRead) {
            memoryRead = true
            readMemory(app)
        }
        LiveLogos.load(app)
        // The TV guide comes in beside the channels.
        if (sourcesForTest == null) Thread { runCatching { LiveGuide.ensure(app) } }.start()
        val started = System.currentTimeMillis()
        val src = sources(app)
        val answer = java.util.concurrent.atomic.AtomicReference<PortalAnswer?>(null)
        val why = java.util.concurrent.atomic.AtomicReference("")
        val others = java.util.concurrent.atomic.AtomicReference<Pair<List<MediaAddonRepository.LiveChannel>, List<LeXiaLiveSources.Channel>>?>(null)
        val radioList = java.util.concurrent.atomic.AtomicReference<List<LiveRadio.Station>>(emptyList())
        val freeList = java.util.concurrent.atomic.AtomicReference<List<LiveFree.Stream>>(emptyList())
        // 0: waited for; 1: answered in time; 2: no longer waited for (a late answer adds itself).
        val state = java.util.concurrent.atomic.AtomicInteger(0)
        val asking = src.portal?.let { ask ->
            Thread {
                val got = try {
                    ask().takeIf { it.channels.isNotEmpty() } ?: run { why.set("Abonelikte kanal görünmüyor"); null }
                } catch (e: Throwable) {
                    // Throwable: a list too big for memory must not close LeXia.
                    why.set(e.message?.takeIf { m -> m.isNotBlank() } ?: "Aboneliğe bağlanılamadı")
                    null
                }
                answer.set(got)
                if (!state.compareAndSet(0, 1) && got != null) try {
                    val (addons, providers) = others.get() ?: return@Thread
                    savePortal(app, id, got)
                    if (commit(app, id, build(got, addons, providers, radioList.get(), freeList.get()), whole = true, started = started, stands = true)) {
                        problem = ""
                        onChanged?.invoke()
                    }
                } catch (_: Throwable) {
                }
            }.apply { isDaemon = true; start() }
        }
        // Each place in a box of its own, side by side: one that breaks or hangs gives nothing,
        // the others and LeXia go on. One time limit for them all.
        val addonBox = boxed(src.addons)
        val providerBox = boxed(src.providers)
        val radioBox = boxed(src.radios)
        val freeBox = boxed(src.free)
        val until = System.currentTimeMillis() + sourceWaitMs
        listOf(addonBox.second, providerBox.second, radioBox.second, freeBox.second)
            .forEach { it.join((until - System.currentTimeMillis()).coerceAtLeast(1L)) }
        val addonList: List<MediaAddonRepository.LiveChannel> = addonBox.first.get().orEmpty()
        val providerList: List<LeXiaLiveSources.Channel> = providerBox.first.get().orEmpty()
        radioList.set(radioBox.first.get().orEmpty())
        freeList.set(freeBox.first.get().orEmpty())
        others.set(addonList to providerList)
        asking?.join(portalWaitMs)
        val inTime = asking == null || !state.compareAndSet(0, 2)
        val fresh = if (inTime) answer.get() else null
        if (fresh != null) savePortal(app, id, fresh)
        // The subscription did not answer (late, or an error): its last answer stands in.
        val standIn = if (src.portal != null && fresh == null) savedPortal(app, id) else null
        val whole = src.portal == null || fresh != null
        val built = build(fresh ?: standIn, addonList, providerList, radioList.get(), freeList.get())
        problem = when {
            built.list.isNotEmpty() -> ""
            !inTime -> "Abonelik geç cevap veriyor; kanallar gelince eklenecek"
            else -> why.get().ifEmpty { if (src.portal == null) "" else "Abonelikte kanal görünmüyor" }
        }
        commit(app, id, built, whole = whole, started = started, stands = fresh != null || standIn != null || src.portal == null)
        return channels
    }

    /**
     * Puts a new list in place. [whole]: every place answered (only then it is saved and counts as
     * fresh). [stands]: the subscription's channels are in it (its answer, or its last one). A list
     * without them never replaces one with them; a read for a subscription no longer set up, or one
     * older than the list in place, changes nothing. True when the list changed.
     */
    private fun commit(app: Context, id: String, built: Built, whole: Boolean, started: Long, stands: Boolean): Boolean = synchronized(commitLock) {
        val list = built.list
        val groupList = built.groups
        if (identity(app) != id) return false
        if (started < committedFrom) return false
        if (list.isEmpty() && channels.isNotEmpty()) return false
        if (!stands && channels.any { ch -> ch.sources.any { it.portal } }) return false
        migrateKeys(app, list, built.aliases)
        channels = own(app, list)
        groups = groupList
        addonGroups = built.addonGroups
        if (whole) {
            committedFrom = started
            loadedAt = System.currentTimeMillis()
            try {
                val o = JSONObject().put("c", JSONArray().apply { list.forEach { put(it.toJson()) } }).put("g", JSONArray(groupList)).put("ag", JSONObject(built.addonGroups))
                // Whole or not at all: a half-written list would be read as broken next time.
                val f = file(app)
                val tmp = java.io.File(f.parentFile, f.name + ".tmp")
                tmp.writeText(o.toString())
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } catch (_: Throwable) {
            }
        } else {
            // Read again the next time the page opens.
            loadedAt = 0L
        }
        true
    }

    /**
     * The channels, their categories, and [aliases]: the key each source would have as a card of
     * its own, for the card it is part of (favourites and the owner's names follow a channel that
     * became one with another).
     */
    internal class Built(val list: List<Channel>, val groups: List<String>, val aliases: Map<String, String>, val addonGroups: Map<String, String> = emptyMap())

    private fun readAddonGroups(o: JSONObject?): Map<String, String> =
        o?.keys()?.asSequence()?.associateWith { o.optString(it) }?.filterValues { it.isNotBlank() }.orEmpty()

    /** The channels and their categories, from what each place gave; the same channel is one, with every source. */
    internal fun build(
        portalAnswer: PortalAnswer?, addonList: List<MediaAddonRepository.LiveChannel>, providerList: List<LeXiaLiveSources.Channel>,
        radios: List<LiveRadio.Station> = emptyList(), free: List<LiveFree.Stream> = emptyList()
    ): Built {
        val byName = LinkedHashMap<String, MutableList<Source>>()
        val info = HashMap<String, Channel>()
        val rank = java.util.IdentityHashMap<Source, Int>()
        val ownKeys = HashMap<String, String>()
        fun alias(norm: String, own: String) { ownKeys[own] = norm }
        val groupOrder = ArrayList<String>()
        fun group(g: String) { if (g.isNotBlank() && g !in groupOrder) groupOrder.add(g) }
        // The add-on's own category of a channel the subscription has too (the first add-on's that gives one).
        val addonGroup = HashMap<String, String>()
        fun addonGroupOf(norm: String, g: String) { if (g.isNotBlank() && norm !in addonGroup && byName[norm]?.any { it.portal } == true) { addonGroup[norm] = g; group(g) } }
        portalAnswer?.let { answer ->
            val genreName = answer.genres.associate { it.id to it.title }
            answer.genres.forEach { group(it.title) }
            for (c in answer.channels.sortedBy { if (it.number > 0) it.number else Int.MAX_VALUE }) {
                val norm = norm(c.name)
                val g = genreName[c.genre].orEmpty()
                val src = Source(true, c.cmd, c.id, "", "", "Abonelik")
                rank[src] = pictureRank(c.name)
                alias(norm, "p:${c.id}")
                val known = byName[norm]
                if (known != null) { known.add(src); continue }
                byName[norm] = mutableListOf(src)
                info[norm] = Channel("p:${c.id}", shownName(c.name), c.number, c.logo, g, emptyList())
            }
        }
        for (c in addonList) {
            val norm = norm(c.name)
            val src = Source(false, c.id, "", c.addon.baseUrl, c.type, c.addon.name)
            alias(norm, "a:${c.addon.id}:${c.id}")
            val known = byName[norm]
            if (known != null) {
                known.add(src)
                addonGroupOf(norm, LeXiaLiveSources.turkishCategory(c.group))
                // The first place gave no category, this one does.
                info[norm]?.let { ch -> if (ch.group.isBlank() && known.none { it.portal }) LeXiaLiveSources.turkishCategory(c.group).takeIf { it.isNotBlank() }?.let { g -> group(g); info[norm] = Channel(ch.key, ch.name, ch.number, ch.logo, g, emptyList()) } }
                // A channel the subscription lists without a logo takes the add-on's.
                info[norm]?.let { ch -> if (ch.logo.isBlank() && LeXiaLiveSources.realLogo(c.logo).isNotBlank()) info[norm] = Channel(ch.key, ch.name, ch.number, c.logo, ch.group, emptyList()) }
                continue
            }
            // English categories in Turkish ("Sport" → "Spor"), as the providers' are; none given, from the name.
            val g = LeXiaLiveSources.turkishCategory(c.group).ifBlank { categoryByName(c.name) }
            group(g)
            byName[norm] = mutableListOf(src)
            info[norm] = Channel("a:${c.addon.id}:${c.id}", shownName(c.name), 0, LeXiaLiveSources.realLogo(c.logo), g, emptyList())
        }
        for (c in providerList) {
            val norm = norm(c.name)
            val src = Source(false, c.id, "", PLUGIN + c.provider, "tv", c.providerName.replace(ANTHOLOGY, "").ifBlank { c.providerName })
            alias(norm, "a:${c.provider}:${c.id}")
            val known = byName[norm]
            if (known != null) {
                known.add(src)
                addonGroupOf(norm, LeXiaLiveSources.turkishCategory(c.group))
                // The first place gave no category, this one does.
                info[norm]?.let { ch -> if (ch.group.isBlank() && known.none { it.portal }) LeXiaLiveSources.turkishCategory(c.group).takeIf { it.isNotBlank() }?.let { g -> group(g); info[norm] = Channel(ch.key, ch.name, ch.number, ch.logo, g, emptyList()) } }
                info[norm]?.let { ch -> if (ch.logo.isBlank() && c.logo.isNotBlank()) info[norm] = Channel(ch.key, ch.name, ch.number, c.logo, ch.group, emptyList()) }
                continue
            }
            val g = LeXiaLiveSources.turkishCategory(c.group).ifBlank { categoryByName(c.name) }
            group(g)
            byName[norm] = mutableListOf(src)
            info[norm] = Channel("a:${c.provider}:${c.id}", shownName(c.name), 0, c.logo, g, emptyList())
        }
        // Free-to-air streams: the last way of a channel already here, never a card of their own.
        if (free.isNotEmpty()) {
            val byLoose = HashMap<String, String>()
            byName.keys.forEach { byLoose.putIfAbsent(loose(it), it) }
            for (f in free) {
                val n = norm(f.name)
                val target = (if (n in byName) n else byLoose[loose(n)]) ?: continue
                val list = byName[target] ?: continue
                if (list.none { it.ref == f.url }) list.add(Source(false, f.url, "", LiveFree.BASE, "free", LiveFree.LABEL))
            }
        }
        val list = byName.mapNotNull { (norm, sources) ->
            val ch = info[norm] ?: return@mapNotNull null
            // The subscription's copies best picture first (HD, then no mark, 4K, SD); the add-ons after, as they came; free ones last.
            val ordered = sources.sortedBy { if (it.portal) rank[it] ?: 1 else if (isFree(it)) 20 else 10 }
            Channel(ch.key, ch.name, ch.number, ch.logo.ifBlank { LiveLogos.of(ch.name) }, ch.group, ordered)
        }
        val keyOf = info.mapValues { it.value.key }
        val aliases = ownKeys.mapNotNull { (own, norm) -> keyOf[norm]?.takeIf { it != own }?.let { own to it } }.toMap()
        // Radio stations: a category of their own, never one card with a TV channel of the same name.
        val radio = radios.map { r ->
            Channel(LiveRadio.KEY + r.id, r.name, 0, r.logo, LiveRadio.GROUP, listOf(Source(false, r.url, "", LiveRadio.BASE, "radio", LiveRadio.GROUP)))
        }
        if (radio.isNotEmpty()) group(LiveRadio.GROUP)
        val all = list + radio
        val addonGroups = addonGroup.mapNotNull { (norm, g) -> keyOf[norm]?.let { it to g } }.toMap()
        val usedGroups = all.mapTo(HashSet()) { it.group } + addonGroups.values
        return Built(all, groupOrder.filter { it in usedGroups }, aliases, addonGroups)
    }

    private fun portalFile(ctx: Context) = File(ctx.filesDir, "live_portal.json")

    /** The subscription's last whole answer, kept to stand in when it answers late. */
    private fun savePortal(ctx: Context, id: String, a: PortalAnswer) {
        try {
            val o = JSONObject().put("of", id.hashCode())
                .put("g", JSONArray().apply { a.genres.forEach { put(JSONArray().put(it.id).put(it.title)) } })
                .put("c", JSONArray().apply { a.channels.forEach { put(JSONArray().put(it.id).put(it.name).put(it.number).put(it.cmd).put(it.logo).put(it.genre)) } })
            synchronized(commitLock) { portalFile(ctx).writeText(o.toString()) }
        } catch (_: Throwable) {
        }
    }

    private fun savedPortal(ctx: Context, id: String): PortalAnswer? = try {
        val o = JSONObject(synchronized(commitLock) { portalFile(ctx).readText() })
        if (o.optInt("of") != id.hashCode()) null else {
            val g = o.optJSONArray("g") ?: JSONArray()
            val c = o.optJSONArray("c") ?: JSONArray()
            val genres = (0 until g.length()).mapNotNull { g.optJSONArray(it) }.map { Stalker.Genre(it.optString(0), it.optString(1)) }
            val list = (0 until c.length()).mapNotNull { c.optJSONArray(it) }
                .map { Stalker.Channel(it.optString(0), it.optString(1), it.optInt(2), it.optString(3), it.optString(4), it.optString(5)) }
            if (list.isEmpty()) null else PortalAnswer(genres, list)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * A channel that became part of another card (the same channel found in a second place, or
     * written another way) keeps what the owner gave it: its favourite, recent and hidden marks,
     * its own name and number, its source and count move onto the card it is now part of. Keys
     * still on the list, and keys no source stands behind, are left as they are.
     */
    private fun migrateKeys(app: Context, list: List<Channel>, aliases: Map<String, String>) {
        if (aliases.isEmpty()) return
        val live = list.mapTo(HashSet()) { it.key }
        fun to(k: String): String? = aliases[k]?.takeIf { k !in live && it in live }
        val p = Prefs(app)
        fun moveList(raw: String, set: (String) -> Unit) {
            val old = keys(raw)
            if (old.none { to(it) != null }) return
            set(JSONArray(old.map { to(it) ?: it }.distinct()).toString())
        }
        fun moveMap(raw: String, set: (String) -> Unit) {
            val o = try { JSONObject(raw.ifBlank { "{}" }) } catch (e: Exception) { return }
            val moving = o.keys().asSequence().toList().filter { to(it) != null }
            if (moving.isEmpty()) return
            for (k in moving) {
                val target = to(k) ?: continue
                // The card's own value wins over the one it took in.
                if (!o.has(target)) o.put(target, o.get(k))
                o.remove(k)
            }
            set(o.toString())
        }
        moveList(p.liveFav) { p.liveFav = it }
        moveList(p.liveRecent) { p.liveRecent = it }
        moveList(p.liveHiddenChannels) { p.liveHiddenChannels = it }
        moveList(p.liveFailed) { p.liveFailed = it }
        moveMap(p.liveNames) { p.liveNames = it }
        moveMap(p.liveNumbers) { p.liveNumbers = it }
        moveMap(p.liveGroupOf) { p.liveGroupOf = it }
        val mine = myGroups(app)
        if (mine.any { (_, k) -> k.any { to(it) != null } }) saveGroups(app, mine.map { (n, k) -> n to k.map { to(it) ?: it }.distinct() })
        moveMap(p.liveWorked) { p.liveWorked = it; readMemory(app) }
        moveMap(p.liveCounts) { p.liveCounts = it; readMemory(app) }
    }

    /** How long the list waits for the add-ons, providers, radio and free streams (each in its own box). */
    @Volatile internal var sourceWaitMs = 90_000L

    /** [read] on a thread of its own; a Throwable gives nothing. Its answer stays null until it comes. */
    private fun <T> boxed(read: () -> List<T>): Pair<java.util.concurrent.atomic.AtomicReference<List<T>?>, Thread> {
        val got = java.util.concurrent.atomic.AtomicReference<List<T>?>(null)
        val t = Thread { got.set(try { read() } catch (_: Throwable) { emptyList() }) }.apply { isDaemon = true; start() }
        return got to t
    }

    /** [norm] without a closing "tv" ("nowtv" = "now", "startv" = "star"), to find a free stream's channel. */
    private fun loose(norm: String) = if (norm.length > 4 && norm.endsWith("tv")) norm.dropLast(2) else norm

    /** A free-to-air stream ([LiveFree]): a quiet last way, never a source shown on its own. */
    fun isFree(s: Source) = s.addonBase == LiveFree.BASE

    /** For tests: everything kept in memory forgotten. */
    internal fun forgetForTest() {
        synchronized(commitLock) {
            channels = emptyList()
            groups = emptyList()
            addonGroups = emptyMap()
            loadedAt = 0L
            committedFrom = 0L
            problem = ""
        }
        now.clear(); nowAskedAt.clear(); links.clear(); addonStreams.clear(); portalGuide.clear()
        memoryRead = false
        failing.clear()
        prefer = ""
        health.read("{}")
        healthRead = false
    }

    private const val PLUGIN = "plugin:"

    /** The live channels of the repositories' live providers (Canlı TV, Canlı Spor…), asked side by side. */
    private fun providerChannels(ctx: Context): List<LeXiaLiveSources.Channel> {
        LeXiaLiveSources.keepOutOfSearch(ctx)
        val providers = try { LeXiaLiveSources.providers(ctx) } catch (e: Throwable) { emptyList() }
        if (providers.isEmpty()) return emptyList()
        val found = java.util.Collections.synchronizedMap(LinkedHashMap<String, List<LeXiaLiveSources.Channel>>())
        val threads = providers.map { p ->
            // Anything going wrong in a provider's code stays here (never brings LeXia down).
            Thread { found[p.id] = try { LeXiaLiveSources.channels(ctx, p) } catch (e: Throwable) { emptyList() } }.also { it.start() }
        }
        // One time limit for them all (not one each, one after another).
        val until = System.currentTimeMillis() + 75_000L
        threads.forEach { it.join((until - System.currentTimeMillis()).coerceAtLeast(1L)) }
        return providers.flatMap { found[it.id].orEmpty() }
    }

    /**
     * The name as the screen shows it: the country mark the lists put in front ("TR: NOW TV 4K",
     * "[TR] TRT 1", "TR | Show TV") goes, the rest stays as written (TV, 7 Aralık).
     */
    // Made once: shownName runs for every channel each time the list is read.
    private val SMALL_CAPS = mapOf('ʜ' to 'H', 'ᴅ' to 'D', 'ғ' to 'F', 'ᴜ' to 'U', 'ᴋ' to 'K', 'ɴ' to 'N', 'ʀ' to 'R', 'ᴛ' to 'T', 'ᴠ' to 'V', 'ɪ' to 'I', 'ᴇ' to 'E', 'ᴀ' to 'A', 'ʙ' to 'B', 'ᴍ' to 'M', 'ᴘ' to 'P', 'ᴏ' to 'O', 'ꜱ' to 'S', 'ʟ' to 'L', 'ᴄ' to 'C', 'ɢ' to 'G')
    private val SHOWN_0 = Regex("^\\s*(4k|8k|uhd|fhd|hd|sd)\\s+(?=\\p{L}{2,5}\\s*[:|])", RegexOption.IGNORE_CASE)
    private val SHOWN_1 = Regex("\\(\\s*\\d{1,2}\\s*\\)")
    private val SHOWN_2 = Regex("\\(\\s*\\d{3,4}p?\\s*feed\\s*\\)", RegexOption.IGNORE_CASE)
    private val SHOWN_3 = Regex("\\b(raw|hevc|h26[45]|feed)\\b", RegexOption.IGNORE_CASE)
    private val SHOWN_4 = Regex("\\b(hd|fhd|uhd)\\+\\s*sd\\b", RegexOption.IGNORE_CASE)
    private val SHOWN_5 = Regex("^\\s*(\\[[^]]{1,6}]|\\([^)]{1,6}\\)|\\|?\\s*(TR|TÜRK|TURK|Tr|tr)\\s*[:|\\-])\\s*")
    private val SHOWN_6 = Regex("\\((\\d{3,4}p?|\\d+\\s*fps)\\)", RegexOption.IGNORE_CASE)
    private val SHOWN_7 = Regex("\\b\\d+\\s*fps\\b", RegexOption.IGNORE_CASE)
    private val SHOWN_8 = Regex("\\s(2160|1080|720|576|480)p?(?=\\s|$)", RegexOption.IGNORE_CASE)
    private val SHOWN_9 = Regex("\\b(sd|hd|fhd|uhd|4k|8k)\\b", RegexOption.IGNORE_CASE)
    private val SHOWN_10 = Regex("\\s+")

    fun shownName(raw: String): String {
        // Small capitals some lists use ("ʜᴅ" = "HD").
        var s = raw.map { SMALL_CAPS[it] ?: it }.joinToString("")
        // A picture mark before the country ("4K TR: A HABER"), copy numbers ("(1)"), feed marks ("RAW", "HEVC", "(720PFEED)").
        s = s.replace(SHOWN_0, "")
            .replace(SHOWN_1, " ")
            .replace(SHOWN_2, " ")
            .replace(SHOWN_3, " ")
            .replace(SHOWN_4, "HD")
        // The country mark in front, picture details behind ("(720p)", "1080 50 FPS"), marks such as ⚽️.
        s = s.replace(SHOWN_5, "")
            .replace(SHOWN_6, " ")
            .replace(SHOWN_7, " ")
            .replace(SHOWN_8, " ")
            .filter { it.isLetterOrDigit() || it.isWhitespace() || it in "+&'.-!:/" }
            .replace(SHOWN_9) { it.value.uppercase(Locale.ROOT) }
            .replace(SHOWN_10, " ").trim().trim('|', '-', ':').trim()
        // Another country's channel keeps its mark ("[DE] Kanal D" → "DE: Kanal D"): it is not the Turkish one.
        val c = country(raw).uppercase(Locale.ROOT)
        s = readable(s)
        if (c.isNotEmpty() && s.isNotEmpty() && !s.uppercase(Locale.ROOT).startsWith(c)) s = "$c: $s"
        return s.ifEmpty { raw.trim() }
    }

    /** Names some lists write in capitals: the brand's short marks stay ("TRT", "TV8"), words are written as words. */
    private val KEEP_CAPS = setOf(
        "TRT", "TV", "ATV", "NTV", "CNN", "BBC", "TLC", "HBO", "MTV", "FOX", "NOW", "TGRT", "DMAX", "TBMM", "CNBC", "KRT",
        "TVNET", "AXN", "AMC", "TNT", "CBS", "ABC", "NBC", "ESPN", "UEFA", "NBA", "NFL", "BRT", "TJK", "HD", "SD", "FHD",
        "UHD", "4K", "8K", "TMB", "TV8", "TV2", "TV4", "BJK", "FB", "GS", "TS", "DW", "RT", "TRT1", "UK", "US", "DE", "FR"
    )
    private val TURKISH_WORDS = mapOf(
        "COCUK" to "Çocuk", "YILDIZ" to "Yıldız", "MUZIK" to "Müzik", "DUNYA" to "Dünya", "TURK" to "Türk", "TURKIYE" to "Türkiye",
        "ULKE" to "Ülke", "SOZCU" to "Sözcü", "YASAM" to "Yaşam", "SAGLIK" to "Sağlık", "ISTANBUL" to "İstanbul", "IZMIR" to "İzmir",
        "GENC" to "Genç", "CIFTCI" to "Çiftçi", "TURKCE" to "Türkçe", "ARAPCA" to "Arapça", "OZEL" to "Özel", "GUNES" to "Güneş",
        "GUNEY" to "Güney", "DOGU" to "Doğu", "BOLGE" to "Bölge", "KULTUR" to "Kültür", "BEIN" to "beIN", "TURKMEN" to "Türkmen",
        "SINEMA" to "Sinema", "CIZGI" to "Çizgi", "KUCUK" to "Küçük", "GUZEL" to "Güzel", "OKYANUS" to "Okyanus", "ISLAM" to "İslam",
        "IKI" to "İki", "AKILLI" to "Akıllı", "YOL" to "Yol", "SIFIR" to "Sıfır", "BIR" to "Bir"
    )

    internal fun readable(name: String): String {
        if (name.none { it.isLetter() } || name.any { it.isLowerCase() }) return name
        return name.split(' ').joinToString(" ") { word -> word.split('-').joinToString("-") { readableWord(it) } }
    }

    private fun readableWord(w: String): String {
        if (w.isEmpty() || w.none { it.isLetter() }) return w
        TURKISH_WORDS[w]?.let { return it }
        if (w in KEEP_CAPS) return w
        val letters = w.count { it.isLetter() }
        // "A", "D", "A2", "S"; a mark with numbers ("TV8") stays.
        if (letters <= 2 || (w.any { it.isDigit() } && letters <= 3)) return w
        // A mark with no vowel ("SZC", "HLTV") is read letter by letter.
        if (w.none { it in "AEIOUİÖÜ" }) return w
        // "HABERTURK" → "Habertürk".
        if (w.endsWith("TURK") && w.length > 4) return readableWord(w.dropLast(4)) + "türk"
        val tr = w.any { it in "İŞĞÜÖÇ" }
        val low = if (tr) w.lowercase(Locale("tr", "TR")) else w.lowercase(Locale.ROOT)
        return low.replaceFirstChar { if (tr) it.titlecase(Locale("tr", "TR")) else it.titlecase(Locale.ROOT) }
    }

    /** A category from the name, for a channel its list gave none ("BEIN SPORTS 1" → "Spor"). */
    internal fun categoryByName(name: String): String {
        val n = " " + normWords(name) + " "
        fun has(vararg w: String) = w.any { it in n }
        return when {
            has(" spor", "sport", " bein", "s sport", "tivibu spor", " ssport") -> "Spor"
            has(" haber", " news", "haberturk", " cnn ") -> "Haber"
            has("cocuk", " kids", "cartoon", "minika", "disney", "nick", " baby", "trt cocuk", " cizgi") -> "Çocuk"
            has("belgesel", "documentary", "discovery", " nat geo", "national geographic", " history", " animal", "dmax", " tlc ") -> "Belgesel"
            has(" muzik", " music", " kral", "power turk", "number1", " dream turk", " mtv ") -> "Müzik"
            has(" sinema", " movie", " film", " cine", "yesilcam") -> "Film"
            else -> ""
        }
    }

    private fun normWords(name: String) = name.lowercase(Locale("tr", "TR"))
        .replace("ı", "i").replace("ş", "s").replace("ğ", "g").replace("ü", "u").replace("ö", "o").replace("ç", "c")
        .replace(NOT_WORD, " ").trim()
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

    /**
     * One name for one channel, however each place writes it ("TR: Kanal D HD" = "Kanal D" =
     * "KANAL D ʜᴅ (720p) 50 FPS"). Picture details go; the country stays: "UK: TLC" is not the
     * Turkish TLC ("uk~tlc"), a Turkish mark or none at all is Turkish.
     */
    fun norm(name: String): String = tagged(country(name), normBase(name))

    /** [base] marked with its [country] ("" for Turkish). */
    internal fun tagged(country: String, base: String): String = if (country.isEmpty()) base else "$country~$base"

    private val TURKISH = setOf("tr", "türk", "turk", "türkiye", "turkiye", "turkey")
    private val FOREIGN = setOf(
        "uk", "gb", "us", "usa", "de", "at", "ch", "fr", "nl", "be", "az", "ar", "en", "ru", "it", "es", "gr", "eu", "bg",
        "al", "mk", "ba", "rs", "ro", "pl", "se", "no", "dk", "fi", "pt", "ir", "iq", "sa", "ae", "ca", "au", "in", "pk",
        "kz", "ua", "il", "hu", "cz", "ger", "fra", "ita", "esp", "kurd", "arab"
    )
    private val MARK = Regex("^\\s*(?:\\[([^]]{1,12})]|\\(([^)]{1,12})\\)|\\|?\\s*([\\p{L}]{2,7})\\s*[:|\\-])\\s*")

    /** The country the mark in front gives ("UK: TLC", "[DE] …", "(US) …"): "uk", "de", "us"; "" for Turkish or none. */
    fun country(name: String): String {
        val m = MARK.find(name) ?: return ""
        val v = markWord(m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })
        return if (v in FOREIGN) (if (v == "usa") "us" else if (v == "gb") "uk" else v) else ""
    }

    /** A mark's word as the sets write it, whatever the case ("IT", "ıt" → "it"; "TÜRK" → "türk"). */
    private fun markWord(v: String) = v.trim().lowercase(Locale.ROOT).replace("i\u0307", "i").replace('ı', 'i')

    // Small capitals some lists use ("ʜᴅ" = "HD").
    private val SMALL = mapOf('ʜ' to 'h', 'ᴅ' to 'd', 'ғ' to 'f', 'ᴜ' to 'u', 'ᴋ' to 'k', 'ɴ' to 'n', 'ʀ' to 'r', 'ᴛ' to 't', 'ᴠ' to 'v', 'ɪ' to 'i', 'ᴇ' to 'e', 'ᴀ' to 'a', 'ʙ' to 'b', 'ᴍ' to 'm', 'ᴘ' to 'p', 'ᴏ' to 'o', 'ꜱ' to 's', 'ʟ' to 'l', 'ᴄ' to 'c', 'ɢ' to 'g')
    private val PICTURE_IN_BRACKETS = Regex("\\(\\s*(\\d{3,4}p?|\\d+\\s*fps|fhd|uhd|hd|sd|4k|8k|hevc|h26[45])\\s*\\)")
    private val FPS = Regex("\\b\\d+\\s*fps\\b")
    /** A copy's number some lists put after the name ("A HABER (6)", Kool): not part of the name. */
    private val COPY_NUMBER = Regex("\\(\\s*\\d{1,2}\\s*\\)")
    private val PICTURE = Regex("\\b(fhd|uhd|hd|sd|4k|8k|hevc|h26[45]|raw|(2160|1080|720|576|480)p?|tr|türkiye|turkey)\\b")

    /** [norm] without the country: for logos and search, which want the bare name. */
    fun normBase(name: String): String {
        var s = name.map { SMALL[it] ?: it }.joinToString("").lowercase(Locale("tr", "TR"))
        // A mark in front ("TR:", "[TR]", "(DE)", "UK |") is not part of the name.
        val m = MARK.find(s)
        if (m != null) {
            val v = markWord(m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })
            if (m.groupValues[3].isEmpty() || v in TURKISH || v in FOREIGN) s = s.substring(m.range.last + 1)
        }
        s = s.replace(PICTURE_IN_BRACKETS, " ").replace(COPY_NUMBER, " ").replace(FPS, " ").replace(PICTURE, " ")
        s = s.replace("ı", "i").replace("ş", "s").replace("ğ", "g").replace("ü", "u").replace("ö", "o").replace("ç", "c")
        return s.filter { it.isLetterOrDigit() }.ifEmpty { name.lowercase(Locale.ROOT) }
    }

    /**
     * How good a subscription channel's picture is by its name, for the order its copies are tried
     * in: HD first, then no mark, then 4K, then SD (the card, number and category stay the first one's).
     */
    internal fun pictureRank(raw: String): Int {
        val s = raw.map { SMALL[it] ?: it }.joinToString("").lowercase(Locale.ROOT)
        return when {
            RANK_4K.containsMatchIn(s) -> 2
            RANK_HD.containsMatchIn(s) -> 0
            RANK_SD.containsMatchIn(s) -> 3
            else -> 1
        }
    }
    private val ANTHOLOGY = Regex("(?i)^anthology\\s+")
    private val RANK_4K = Regex("\\b(uhd|4k|8k|2160p?)\\b")
    private val RANK_HD = Regex("\\b(fhd|hd|1080p?|720p?)\\b")
    private val RANK_SD = Regex("\\b(sd|576p?|480p?)\\b")

    fun byKey(key: String): Channel? = channels.firstOrNull { it.key == key }

    // ── Where channels come from ────────────────────────────────────────────────

    const val SUBSCRIPTION = "Abonelik"

    /** Where [ch] can be opened from: "Abonelik", then each add-on's or provider's name. */
    fun sourceNames(ch: Channel): List<String> =
        ch.sources.filter { !isFree(it) }.map { if (it.portal) SUBSCRIPTION else it.label.trim() }.filter { it.isNotBlank() }.distinct()

    /**
     * A category per source ("Abonelik", "BigBullApp"…), shown only when channels come from more
     * than one place; a name the subscription already uses as a category is left out.
     */
    fun sourceGroups(): List<String> {
        val names = channels.filter { !isRadio(it) }.flatMap { sourceNames(it) }.distinct()
        if (names.size < 2) return emptyList()
        return (names.filter { it == SUBSCRIPTION } + names.filter { it != SUBSCRIPTION }).filter { it !in groups }
    }

    fun isRadio(ch: Channel): Boolean = ch.key.startsWith(LiveRadio.KEY)

    /** The TV channels of [list] (Tüm kanallar has no radio stations; they have their own category). */
    fun tvOnly(list: List<Channel>): List<Channel> = list.filter { !isRadio(it) }

    // ── The page's two sections: the subscription, and the add-ons ──────────────

    /** The add-ons' section (the providers and add-ons that give channels). */
    const val ADDONS = "Eklentiler"

    /**
     * The section the channels are watched from ("Abonelik" or "Eklentiler"; empty when the page
     * has no sections): the source of that section is tried first, the others stay behind it as
     * other ways to the same channel.
     */
    @Volatile var prefer: String = ""

    /** "Abonelik" and "Eklentiler", when channels come from both; else none (the page is as before). */
    fun sections(): List<String> {
        val tv = channels.filter { !isRadio(it) }
        return if (tv.any { c -> c.sources.any { it.portal } } && tv.any { c -> c.sources.any { !it.portal && !isFree(it) } }) listOf(SUBSCRIPTION, ADDONS) else emptyList()
    }

    /** [ch] is in [section]: it has a source of that kind (a channel both have is in both). Radio is in both. */
    fun inSection(ch: Channel, section: String): Boolean = when (section) {
        SUBSCRIPTION -> isRadio(ch) || ch.sources.any { it.portal }
        ADDONS -> isRadio(ch) || ch.sources.any { !it.portal && !isFree(it) }
        else -> true
    }

    /**
     * [ch]'s category in [section]: in Eklentiler a channel the subscription has too is in its
     * add-on's category (none when the add-on gives none), never in the subscription's.
     */
    fun groupIn(ch: Channel, section: String): String =
        if (section == ADDONS && !isRadio(ch) && ch.sources.any { it.portal }) addonGroups[ch.key].orEmpty() else ch.group

    /** [ch]'s sources, the section's first ("Kool Türkiye", "Abonelik" in Eklentiler). */
    fun sourceNamesIn(ch: Channel, section: String = prefer): List<String> {
        val names = sourceNames(ch)
        return when (section) {
            ADDONS -> names.filter { it != SUBSCRIPTION } + names.filter { it == SUBSCRIPTION }
            SUBSCRIPTION -> names.filter { it == SUBSCRIPTION } + names.filter { it != SUBSCRIPTION }
            else -> names
        }
    }

    /** The channels of [list] in [section]. */
    fun ofSection(list: List<Channel>, section: String): List<Channel> = if (section.isBlank()) list else list.filter { inSection(it, section) }

    /** The source categories a section shows: none in the subscription's; the add-ons' own when there are several. */
    fun sourceGroupsOf(section: String): List<String> = when (section) {
        SUBSCRIPTION -> emptyList()
        ADDONS -> channels.filter { !isRadio(it) }.flatMap { sourceNames(it) }.distinct().filter { it != SUBSCRIPTION && it !in groups }.takeIf { it.size > 1 }.orEmpty()
        else -> sourceGroups()
    }

    /**
     * Where [ch] comes from, short, for its card: "Abonelik", "Kool Türkiye", "Abonelik +2" (the
     * other ways stay behind it and take over when it stalls).
     */
    fun sourceLabel(ch: Channel, section: String = prefer): String {
        val names = sourceNamesIn(ch, section)
        return when (names.size) {
            0 -> ""
            1 -> names[0]
            else -> "${names[0]} +${names.size - 1}"
        }
    }

    /** The channels of source category [name], among [from]. */
    fun ofSource(name: String, from: List<Channel>): List<Channel> = from.filter { name in sourceNames(it) }

    // ── What is on ──────────────────────────────────────────────────────────────

    fun nowOf(ch: Channel): Now? = now[ch.key]?.takeIf { it.current }

    /** The subscription's short guide per channel, and when it was read (asked at most every 5 min). */
    private val portalGuide = ConcurrentHashMap<String, Pair<List<Stalker.Programme>, Long>>()
    /** Tests put the subscription's guide here. */
    @Volatile internal var guideForTest: ((String) -> List<Stalker.Programme>)? = null

    /**
     * The subscription's programmes for [ch]: read at most every 5 minutes, the last answer kept in
     * between; null when it has none to give (an add-on channel, or no answer yet).
     */
    private fun portalProgrammes(ctx: Context, ch: Channel): List<Stalker.Programme>? {
        val id = ch.portalId
        if (id.isEmpty()) return null
        val t = System.currentTimeMillis()
        val kept = portalGuide[ch.key]
        if (t - (nowAskedAt[ch.key] ?: 0L) < 5 * 60_000L) return kept?.first
        nowAskedAt[ch.key] = t
        val list = try { guideForTest?.invoke(id) ?: stalker(ctx)?.guide(id) } catch (e: Exception) { null }
        if (list == null) return kept?.first
        portalGuide[ch.key] = list to t
        return list
    }

    /**
     * What is on [ch] now: the subscription's guide first; only where it says nothing for now, the
     * public guide (matched by name, so it may be wrong: it never stands over the subscription's).
     */
    fun fetchNow(ctx: Context, ch: Channel): Now? {
        nowOf(ch)?.let { return it }
        val t = System.currentTimeMillis()
        portalProgrammes(ctx, ch)?.let { list ->
            val at = list.indexOfFirst { t in it.start until it.end }
            if (at >= 0) {
                val p = list[at]
                val next = list.getOrNull(at + 1)
                val n = Now(p.title, p.start, p.end, p.about, next?.title.orEmpty(), next?.start ?: 0L, artFor(p.title), pickFor(p.title))
                now[ch.key] = n
                return n
            }
        }
        // Channels the subscription has no guide for now, and every add-on channel: the public guide.
        LiveGuide.ensure(ctx)
        return fromGuide(ch, t)
    }

    /** What is on [ch] now by the public Turkish guide (LiveGuide), if it knows the channel. */
    private fun fromGuide(ch: Channel, t: Long): Now? {
        // A radio station is not the TV channel of the same name ("TRT Haber").
        if (!LiveGuide.ready() || isRadio(ch)) return null
        val list = LiveGuide.of(ch.real)
        val at = list.indexOfFirst { t in it.start until it.end }
        if (at < 0) return null
        val p = list[at]
        val next = list.getOrNull(at + 1)
        val n = Now(p.title, p.start, p.end, p.about, next?.title.orEmpty(), next?.start ?: 0L, artFor(p.title), pickFor(p.title))
        now[ch.key] = n
        return n
    }

    /**
     * The programmes of [ch] between [from] and [to] (the TV guide's rows): the subscription's where
     * it has them; the public guide only before and after them (or for all when the subscription has
     * none). Off the main thread.
     */
    fun programmes(ctx: Context, ch: Channel, from: Long, to: Long): List<LiveGuide.Prog> {
        val guide = (if (isRadio(ch)) emptyList() else LiveGuide.of(ch.real)).filter { it.end > from && it.start < to }
        val portal = portalProgrammes(ctx, ch).orEmpty().filter { it.end > from && it.start < to }
        if (portal.isEmpty()) return guide
        val first = portal.minOf { it.start }
        val last = portal.maxOf { it.end }
        // The public guide's kind (Film, Dizi…) for the same programme at the same hour.
        fun kind(p: Stalker.Programme) = guide.firstOrNull {
            kotlin.math.abs(it.start - p.start) <= 10 * 60_000L && same(it.title, p.title)
        }?.kind.orEmpty()
        return (guide.filter { it.end <= first } +
            portal.map { LiveGuide.Prog(it.title, it.start, it.end, it.about, kind(it)) } +
            guide.filter { it.start >= last }).sortedBy { it.start }
    }

    /** Two programme names for the same programme ("Kızılcık Şerbeti 85. Bölüm" = "Kızılcık Şerbeti"). */
    private fun same(a: String, b: String) =
        cleanTitle(a).lowercase(Locale("tr", "TR")).trim() == cleanTitle(b).lowercase(Locale("tr", "TR")).trim()

    /** A film's or series' backdrop on TMDB for a programme's name; empty for news, matches and the like. */
    fun cleanTitle(title: String) = title.replace(TITLE_BRACKETS, " ").replace(TITLE_EPISODE, "").replace(TITLE_EPISODE2, "").trim()
    private val TITLE_BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val TITLE_EPISODE = Regex("(?i)\\s+[-–:|]\\s*(\\d+\\.?\\s*)?(bölüm|sezon|ep\\.?|episode|s\\d+).*$")
    private val TITLE_EPISODE2 = Regex("(?i)\\s+(s\\d+\\s*e\\d+|\\d+\\.?\\s*bölüm).*$")

    /** The film or series a programme is (its LeXia page), once [artFor] found it. */
    fun pickFor(title: String): Pick? = picks[cleanTitle(title)]

    /** Finds the film or series a programme is (off the main thread); null for news and the like. */
    fun lookUp(title: String): Pick? {
        artFor(title)
        return pickFor(title)
    }

    private val picks = ConcurrentHashMap<String, Pick>()

    private fun artFor(title: String): String {
        if (guideForTest != null) return ""
        val clean = cleanTitle(title)
        if (clean.length < 2) return ""
        art[clean]?.let { return it }
        val found = try {
            val answer = TmdbDiscover.json("search/multi", mapOf("query" to clean, "include_adult" to "false"))
            val results = answer?.optJSONArray("results")
            (0 until (results?.length() ?: 0)).mapNotNull { results!!.optJSONObject(it) }
                .filter { it.optString("media_type") in setOf("movie", "tv") && it.optString("backdrop_path").startsWith("/") }
                // Only a whole-title match: a news bulletin must not show some film's picture.
                .filter { TmdbDiscover.searchRank(clean, it) >= 30.0 }
                .maxByOrNull { TmdbDiscover.searchRank(clean, it) }
                ?.also { o -> TmdbDiscover.pickOf(o, o.optString("media_type"))?.let { picks[clean] = it } }
                ?.optString("backdrop_path").orEmpty()
        } catch (e: Exception) {
            return ""
        }
        art[clean] = found
        return found
    }

    // ── Playing ─────────────────────────────────────────────────────────────────

    /**
     * The [attempt]th way to open [key]: the subscription's fresh link first, then each address
     * the add-ons give. A way that cannot be had is passed over; null past the last one.
     */
    fun candidate(ctx: Context, key: String, attempt: Int): LeXiaLive.Candidate? {
        val ch = byKey(key) ?: return null
        var i = 0
        // One address given by two add-ons is one way, tried once.
        val seen = HashSet<String>()
        // Ways of a streaming network that just failed for this channel come last: its other
        // addresses (another provider of the same network) would fail alike.
        val bad = failingOf(key)
        for (late in listOf(false, true)) {
            if (late && bad.isEmpty()) break
            for (s in ordered(ch)) {
                if (s.portal) {
                    if ((PORTAL_ORIGIN in bad) != late) continue
                    if (i >= attempt) {
                        val url = portalLink(ctx, s)
                        // [i] says which way this is: the next attempt starts after it, not after [attempt].
                        if (url != null) return LeXiaLive.Candidate(url, playHeaders(ctx), SUBSCRIPTION, i, PORTAL_ORIGIN)
                    }
                    i++
                } else {
                    for (st in streamsOf(ctx, s)) {
                        val origin = com.nuvio.tv.LeXiaFailover.origin(st.url)
                        if ((origin in bad) != late) continue
                        if (!seen.add(st.url)) continue
                        if (i >= attempt) return LeXiaLive.Candidate(st.url, st.headers, s.label, i, origin)
                        i++
                    }
                }
            }
        }
        return null
    }

    /** [ch]'s sources in the order they are tried: the one it last opened from first. */
    internal fun ordered(ch: Channel): List<Source> {
        val worked = worked[ch.key]
        val pref = prefer
        return ch.sources.withIndex().sortedWith(
            compareBy<IndexedValue<Source>>(
                // A source that failed again and again rests behind the others for a while.
                { if (health.resting(ch.key, labelOf(it.value))) 1 else 0 },
                // A free-to-air stream is the last way, unless it is what opened last time.
                { if (isFree(it.value) && worked != LiveFree.LABEL) 1 else 0 },
                // The section the channel was opened from: its source first.
                {
                    when (pref) {
                        SUBSCRIPTION -> if (it.value.portal) 0 else 1
                        ADDONS -> if (it.value.portal) 1 else 0
                        else -> 0
                    }
                },
                { if (worked != null && labelOf(it.value) == worked) 0 else 1 },
                // Then the most reliable (in steps, so a small difference does not reorder).
                { -(health.score(ch.key, labelOf(it.value)) / 10.0).toInt() },
                { it.index }
            )
        ).map { it.value }
    }

    // ── Each source's record; switching to another way when one stalls ────────

    internal val health = LiveHealth()
    @Volatile private var healthRead = false
    private val healthSaver = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun readHealth(ctx: Context) {
        if (healthRead) return
        synchronized(health) {
            if (healthRead) return
            health.read(Prefs(ctx).liveHealth)
            healthRead = true
        }
    }

    private fun saveHealth(ctx: Context) {
        if (!health.changed) return
        val app = ctx.applicationContext
        healthSaver.execute { runCatching { Prefs(app).liveHealth = health.toJson() } }
    }

    /** The streaming network a way belongs to ([LeXiaFailover.origin]); the subscription is one. */
    private const val PORTAL_ORIGIN = "abonelik"

    /** Origins of [key]'s ways that failed lately: tried after the others ([candidate]). */
    private val failing = ConcurrentHashMap<String, Map<String, Long>>()
    private const val FAILING_MS = 60_000L

    private fun failingOf(key: String): Set<String> {
        val t = System.currentTimeMillis()
        return failing[key]?.filterValues { t - it < FAILING_MS }?.keys.orEmpty()
    }

    /** The TV has a network (no network: no source is blamed). */
    fun netUp(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val n = cm.activeNetwork
        n != null && cm.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        true
    }

    /** What the player saw of a way of [key]: noted in the source's record. */
    internal fun report(ctx: Context, key: String, way: LeXiaLive.Candidate?, event: String, ms: Long, netUp: Boolean = netUp(ctx)) {
        val label = way?.label.orEmpty()
        val e = when (event) {
            "opened" -> LiveHealth.Event.OPENED
            "failed" -> LiveHealth.Event.FAILED
            "stopped" -> LiveHealth.Event.STOPPED
            "rebuffer" -> LiveHealth.Event.REBUFFER
            "swap_ok" -> LiveHealth.Event.SWAP_OK
            "swap_fail" -> LiveHealth.Event.SWAP_FAIL
            else -> return
        }
        readHealth(ctx)
        health.note(key, label, e, ms, netUp)
        if (way != null && netUp && (e == LiveHealth.Event.FAILED || e == LiveHealth.Event.STOPPED || e == LiveHealth.Event.SWAP_FAIL)) {
            failing[key] = failing[key].orEmpty() + (way.origin to System.currentTimeMillis())
        }
        if (e == LiveHealth.Event.OPENED || e == LiveHealth.Event.SWAP_OK) failing.remove(key)
        saveHealth(ctx)
    }

    // Tests put their own check of a way here.
    @Volatile internal var probeForTest: ((String) -> LiveProbe.Verdict)? = null

    private fun probe(url: String, headers: Map<String, String>): LiveProbe.Verdict =
        probeForTest?.invoke(url) ?: LiveProbe.check(url, headers, LiveProbe::httpFetch, LiveProbe::tvDecodes)

    private class Way(val source: Source, val url: String, val headers: Map<String, String>, val origin: String)

    /**
     * Another way to [key] than [playing], made ready before it is needed: first those of another
     * streaming network (and not [avoided]: just failed or just left), then the rest. An add-on's
     * way is checked ([LiveProbe]: playlist, picture kind, a piece of it); at most three are
     * checked. The subscription's way is not asked for while the subscription plays (one stream at
     * a time) and its link is not opened beforehand (a link may be good for one opening only).
     * Null when there is none. Off the main thread.
     */
    fun standby(ctx: Context, key: String, playing: LeXiaLive.Candidate?, avoided: Set<String>): LeXiaLive.Candidate? {
        val ch = byKey(key) ?: return null
        val playingPortal = playing?.origin == PORTAL_ORIGIN
        val ways = ArrayList<Way>()
        val seen = HashSet<String>()
        playing?.url?.let { seen.add(it) }
        for (s in ordered(ch)) {
            if (s.portal) {
                if (!playingPortal && ways.none { it.source.portal }) ways.add(Way(s, "", emptyMap(), PORTAL_ORIGIN))
                continue
            }
            for (st in streamsOf(ctx, s)) if (seen.add(st.url)) ways.add(Way(s, st.url, st.headers, com.nuvio.tv.LeXiaFailover.origin(st.url)))
        }
        val order = com.nuvio.tv.LeXiaFailover.standbyOrder(ways, { it.origin }, playing?.origin.orEmpty(), avoided)
        var checked = 0
        val until = System.currentTimeMillis() + STANDBY_LIMIT_MS
        for (w in order) {
            if (System.currentTimeMillis() > until) break
            if (w.source.portal) {
                val url = portalLink(ctx, w.source) ?: continue
                return LeXiaLive.Candidate(url, playHeaders(ctx), SUBSCRIPTION, -1, PORTAL_ORIGIN)
            }
            if (checked >= 3) break
            checked++
            if (probe(w.url, w.headers).ok) return LeXiaLive.Candidate(w.url, w.headers, w.source.label, -1, w.origin)
        }
        return null
    }

    private const val STANDBY_LIMIT_MS = 12_000L

    // Tests put their own subscription links and add-on addresses here.
    @Volatile internal var linkForTest: ((String) -> String?)? = null
    @Volatile internal var streamsForTest: ((Source) -> List<MediaStream>)? = null

    private fun playHeaders(ctx: Context): Map<String, String> = if (linkForTest != null) emptyMap() else stalker(ctx)?.playHeaders.orEmpty()

    private fun portalLink(ctx: Context, s: Source): String? {
        linkForTest?.let { return it(s.ref) }
        links.remove(s.ref)?.let { (url, at) -> if (System.currentTimeMillis() - at < 20_000L) return url }
        // ▲ ▼ already asked for it (the remote rested before the answer): that answer, not a second ask.
        return askLink(ctx, s.ref).also { links.remove(s.ref) }?.takeIf { it.startsWith("http") }
    }

    private fun askLink(ctx: Context, ref: String): String? {
        val mine = java.util.concurrent.FutureTask<String?> {
            try {
                // Kept for whoever opens it next (the opening that waits for it takes it out).
                stalker(ctx)?.link(ref)?.also { links[ref] = it to System.currentTimeMillis() }
            } catch (e: Exception) { null } finally { asking.remove(ref) }
        }
        val task = asking.putIfAbsent(ref, mine) ?: mine.also { it.run() }
        return try { task.get(30, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null }
    }

    private fun streamsOf(ctx: Context, s: Source): List<MediaStream> {
        // A radio station: its stream is the address itself.
        if (s.addonBase == LiveRadio.BASE || isFree(s)) return listOf(MediaStream(s.label, s.label, "", s.ref, emptyMap(), emptyList()))
        streamsForTest?.let { return it(s) }
        val k = s.addonBase + "|" + s.ref
        addonStreams[k]?.let { (list, at) -> if (System.currentTimeMillis() - at < 3 * 60_000L) return list }
        val plugin = s.addonBase.startsWith(PLUGIN)
        val list = try {
            if (plugin) {
                LeXiaLiveSources.streams(ctx, s.addonBase.removePrefix(PLUGIN), s.ref)
                    .map { MediaStream(s.label, s.label, "", it.url, it.headers, emptyList()) }
            } else MediaAddonRepository(ctx).liveStreams(s.addonBase, s.type.ifBlank { "tv" }, s.ref)
        } catch (e: Exception) {
            emptyList()
        }
        // A provider's links are short-lived: kept one minute, an add-on's three. Nothing found
        // (often a passing network error) is asked again after half a minute.
        val age = when {
            list.isEmpty() -> 3 * 60_000L - 30_000L
            plugin -> 2 * 60_000L
            else -> 0L
        }
        addonStreams[k] = list to System.currentTimeMillis() - age
        return list
    }

    /** Gets [key]'s first way ready while it is only chosen, so OK opens it at once. */
    fun prefetch(ctx: Context, key: String) {
        val ch = byKey(key) ?: return
        // The way OK will try first (the source it last opened from, when there is one).
        val s = ordered(ch).firstOrNull() ?: return
        if (s.portal) {
            if (linkForTest != null) return
            if (links[s.ref]?.let { System.currentTimeMillis() - it.second < 20_000L } == true) return
            if (asking.containsKey(s.ref)) return
            askLink(ctx, s.ref)
        } else {
            streamsOf(ctx, s)
        }
    }

    /** [ch] as the player's channel list shows it. */
    fun item(ch: Channel): LeXiaLive.Item {
        val n = nowOf(ch)
        return LeXiaLive.Item(
            key = ch.key,
            name = ch.name,
            number = ch.number,
            logo = ch.logo,
            title = n?.title.orEmpty(),
            until = if (n != null && n.end > 0) untilText(n.end) else "",
            next = n?.next.orEmpty(),
            art = if (n != null && n.art.isNotBlank()) "https://image.tmdb.org/t/p/w300${n.art}" else "",
            progress = n?.progress ?: -1f,
            meta = n?.meta.orEmpty(),
            page = n?.pick != null,
            bigArt = if (n != null && n.art.isNotBlank()) "https://image.tmdb.org/t/p/w780${n.art}" else ""
        )
    }

    /**
     * The player list's categories, as the Canlı TV page has them: Son izlenenler, Favoriler,
     * Tüm kanallar, one per source (Abonelik, each add-on), then the categories the owner keeps.
     */
    private fun playerGroups(ctx: Context): Pair<List<Channel>, List<LeXiaLive.Group>> {
        // The section the page shows (Abonelik or Eklentiler): the player's list is that section's.
        val section = prefer
        val all = ofSection(shownChannels(ctx), section)
        val shut = shutGroups(ctx)
        // A shut category's channels stay out of every list of the player too.
        val known = ofSection(channels.filter { it.group !in shut }, section).associateBy { it.key }
        val groups = ArrayList<LeXiaLive.Group>()
        val recent = recent(ctx).filter { it in known }
        if (recent.isNotEmpty()) groups.add(LeXiaLive.Group("Son izlenenler", recent))
        val favs = favourites(ctx).filter { it in known }
        if (favs.isNotEmpty()) groups.add(LeXiaLive.Group("Favoriler", favs))
        // The owner's own groups, after the favourites.
        val mine = myGroups(ctx).map { (n, k) -> n to k.filter { it in known } }.filter { it.second.isNotEmpty() }
        mine.forEach { (n, k) -> groups.add(LeXiaLive.Group(n, k)) }
        groups.add(LeXiaLive.Group("Tüm kanallar", tvOnly(all).map { it.key }))
        sourceGroupsOf(section).forEach { g -> ofSource(g, all).takeIf { it.isNotEmpty() }?.let { list -> groups.add(LeXiaLive.Group(g, list.map { it.key })) } }
        val byGroup = all.groupBy { groupIn(it, section) }
        shownGroups(ctx).forEach { g -> byGroup[g]?.takeIf { it.isNotEmpty() }?.let { list -> groups.add(LeXiaLive.Group(g, list.map { it.key })) } }
        val used = (recent + favs + mine.flatMap { it.second }).mapNotNull { known[it] }
        return (all + used).distinctBy { it.key } to groups
    }

    fun clock(ms: Long): String = java.text.SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(java.util.Date(ms))

    /** "22:45'e kadar": the ending follows the last number said aloud ("kırk beş" → 'e, "yirmi iki" → 'ye). */
    fun untilText(ms: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        val h = c.get(java.util.Calendar.HOUR_OF_DAY)
        val m = c.get(java.util.Calendar.MINUTE)
        return "${clock(ms)}'${dative(if (m == 0) h else m)} kadar"
    }

    private fun dative(n: Int): String = when (n % 10) {
        1, 3, 4, 5, 8 -> "e"
        2, 7 -> "ye"
        6 -> "ya"
        9 -> "a"
        else -> when (n) { 20, 50 -> "ye"; else -> "a" } // on, otuz, kırk, sıfır → 'a; yirmi, elli → 'ye
    }

    /**
     * Plays [ch] in LeXia's player, with [list] (the tab it was chosen in) as the channels the
     * player moves between. [opening] says it is on its way; [failed] that no source opened.
     */
    fun watch(a: Activity, ch: Channel, list: List<Channel>, group: String, request: Int, opening: () -> Unit, failed: () -> Unit) {
        val app = a.applicationContext
        LeXiaLive.refresh = { key -> byKey(key)?.let { c -> fetchNow(app, c); item(c) } }
        LeXiaLive.resolver = { key, attempt -> candidate(app, key, attempt) }
        readHealth(app)
        LeXiaLive.standby = { key, playing, avoided -> standby(app, key, playing, avoided) }
        LeXiaLive.report = { key, way, event, ms -> report(app, key, way, event, ms) }
        LeXiaLive.netUp = { netUp(app) }
        LeXiaLive.onPlaying = { key -> addRecent(app, key); played(app, key, LeXiaLive.playingFrom) }
        // Only a failure that is not a passing one (late answers, no link at all) is remembered.
        LeXiaLive.onFailed = { key, lasting -> if (lasting) setFailed(app, key, true) }
        // ▶ on the card of a film or series on now: its LeXia page, over the player.
        LeXiaLive.openPage = { host, key -> byKey(key)?.let { nowOf(it)?.pick }?.let { DetailActivity.open(host, it, full = true) } }
        LeXiaLive.evenSound = Prefs(app).liveEvenSound
        LeXiaLive.failed.clear()
        failedKeys(app).forEach { LeXiaLive.failed[it] = true }
        LeXiaLive.keepAlive = { stalker(app)?.keepAlive() }
        LeXiaLive.prefetch = { key -> prefetch(app, key) }
        // The channels either side: only add-on links (asking the subscription for another channel's
        // link can end the one playing on a one-screen subscription).
        LeXiaLive.prefetchNear = { key -> byKey(key)?.sources?.firstOrNull { !it.portal }?.let { streamsOf(app, it) } }
        // GUIDE / ▶ in the list: the TV guide over the player; OK on a programme on now changes channel.
        LeXiaLive.openGuide = {
            app.startActivity(
                Intent(app, LiveGuideActivity::class.java)
                    .putExtra(LiveGuideActivity.EXTRA_FROM_PLAYER, true)
                    .putExtra(LiveGuideActivity.EXTRA_GROUP, group)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        // OK again while a channel is on its way: no second player.
        if (!OpenGate.tryStart()) {
            Glass.toast(a, "Kanal açılıyor…")
            return
        }
        opening()
        Thread {
            // The player's channel list is made here, not on the main thread (thousands of channels).
            val made = try {
                val (every, groups) = playerGroups(app)
                val withChosen = if (every.any { it.key == ch.key }) every else every + ch
                // A category the player does not know (opened from elsewhere): the page's own list.
                val named = if (groups.any { it.name == group }) groups else groups + LeXiaLive.Group(group, list.map { it.key })
                (withChosen + list).distinctBy { it.key }.map(::item) to named
            } catch (_: Throwable) {
                listOf(item(ch)) to listOf(LeXiaLive.Group(group, listOf(ch.key)))
            }
            val first = try { candidate(app, ch.key, 0) } catch (e: Throwable) { null }
            a.runOnUiThread {
                OpenGate.done()
                if (a.isFinishing) return@runOnUiThread
                LeXiaLive.set(made.first, made.second, ch.key, group)
                val c = first
                if (c == null) {
                    failed()
                    return@runOnUiThread
                }
                LeXiaPlayerActivity.progress = null
                LeXiaLive.playingFrom = c.label
                LeXiaLive.playingWay = c
                // The player goes on from the way that opened, not from the first.
                LeXiaLive.firstAttempt = c.at.coerceAtLeast(0)
                val intent = LeXiaPlayerActivity.intent(
                    a,
                    streamUrl = c.url,
                    title = ch.name,
                    contentId = "lexia-live",
                    contentType = "tv",
                    videoId = "lexia-live",
                    headers = c.headers,
                    streamName = c.label,
                    addonName = c.label
                ).putExtra(LeXiaPlayerActivity.EXTRA_LIVE, "1")
                a.startActivityForResult(intent, request)
                a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            }
        }.start()
    }

    /**
     * One channel on its way at a time: a second OK before the first one's player came is let go.
     * A way that never answered frees the gate after [LIMIT_MS].
     */
    internal object OpenGate {
        private const val LIMIT_MS = 45_000L
        private var since = 0L

        @Synchronized fun tryStart(now: Long = System.currentTimeMillis()): Boolean {
            if (since != 0L && now - since < LIMIT_MS) return false
            since = now
            return true
        }

        @Synchronized fun done() {
            since = 0L
        }
    }

    // ── Favourites and recent ───────────────────────────────────────────────────

    private fun keys(raw: String): List<String> = try {
        JSONArray(raw).let { arr -> (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() } }
    } catch (e: Exception) {
        emptyList()
    }

    fun favourites(ctx: Context): List<String> = keys(Prefs(ctx).liveFav)
    fun recent(ctx: Context): List<String> = keys(Prefs(ctx).liveRecent)

    fun isFavourite(ctx: Context, key: String) = key in favourites(ctx)

    fun toggleFavourite(ctx: Context, key: String): Boolean {
        val list = favourites(ctx).toMutableList()
        val on = if (key in list) { list.remove(key); false } else { list.add(key); true }
        Prefs(ctx).liveFav = JSONArray(list).toString()
        return on
    }

    /** Moves a favourite one place up (-1) or down (+1); false at the edge. */
    fun moveFavourite(ctx: Context, key: String, by: Int): Boolean {
        val list = favourites(ctx).toMutableList()
        val at = list.indexOf(key)
        val to = at + by
        if (at < 0 || to !in list.indices) return false
        list.removeAt(at)
        list.add(to, key)
        Prefs(ctx).liveFav = JSONArray(list).toString()
        return true
    }

    // ── What worked, what did not, what is watched most ─────────────────────────

    private fun labelOf(s: Source) = if (s.portal) SUBSCRIPTION else s.label.trim()

    @Volatile private var memoryRead = false
    @Volatile private var worked: Map<String, String> = emptyMap()
    @Volatile private var counts: Map<String, Int> = emptyMap()

    // ── The owner's own names and numbers ──────────────────────────────────────

    private fun ownMap(json: String): Map<String, String> = try {
        val o = JSONObject(json.ifBlank { "{}" })
        o.keys().asSequence().associateWith { o.optString(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    /**
     * The list with the owner's names and numbers: a renamed channel takes the logo of its new name
     * when there is one; a channel whose number the owner gave to another loses it (theirs wins).
     */
    fun own(ctx: Context, list: List<Channel>): List<Channel> {
        val p = Prefs(ctx)
        val names = ownMap(p.liveNames)
        val numbers = ownMap(p.liveNumbers).mapNotNull { (k, v) -> v.toIntOrNull()?.let { k to it } }.toMap()
        val moved = ownMap(p.liveGroupOf)
        if (names.isEmpty() && numbers.isEmpty() && moved.isEmpty()) return list.map {
            if (it.name == it.real && it.number == it.realNumber && it.logo == it.realLogo && it.group == it.realGroup) it else base(it)
        }
        val taken = numbers.values.toSet()
        return list.map { ch ->
            val name = names[ch.key]?.takeIf { it.isNotBlank() } ?: ch.real
            val number = numbers[ch.key] ?: ch.realNumber.takeIf { it !in taken } ?: 0
            val logo = if (name != ch.real) LiveLogos.of(name).ifBlank { ch.realLogo } else ch.realLogo
            val group = moved[ch.key]?.takeIf { it.isNotBlank() } ?: ch.realGroup
            Channel(ch.key, name, number, logo, group, ch.sources, ch.real, ch.realNumber, ch.realLogo, ch.realGroup)
        }
    }

    private fun base(ch: Channel) = Channel(ch.key, ch.real, ch.realNumber, ch.realLogo, ch.realGroup, ch.sources)

    /** The owner's name for a channel; blank gives back the list's own. */
    fun rename(ctx: Context, key: String, name: String) {
        val p = Prefs(ctx)
        val o = try { JSONObject(p.liveNames.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        if (name.isBlank()) o.remove(key) else o.put(key, name.trim())
        p.liveNames = o.toString()
        channels = own(ctx, channels)
    }

    /** The owner's number for a channel; 0 gives back the list's own. */
    fun renumber(ctx: Context, key: String, number: Int) {
        val p = Prefs(ctx)
        val o = try { JSONObject(p.liveNumbers.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        // One number, one channel.
        o.keys().asSequence().toList().filter { it != key && o.optString(it) == number.toString() }.forEach { o.remove(it) }
        if (number <= 0) o.remove(key) else o.put(key, number.toString())
        p.liveNumbers = o.toString()
        channels = own(ctx, channels)
    }

    fun hasOwnName(ctx: Context, key: String): Boolean = ownMap(Prefs(ctx).liveNames).containsKey(key)
    fun hasOwnNumber(ctx: Context, key: String): Boolean = ownMap(Prefs(ctx).liveNumbers).containsKey(key)

    private fun readMemory(ctx: Context) {
        val p = Prefs(ctx)
        worked = try { JSONObject(p.liveWorked).let { o -> o.keys().asSequence().associateWith { o.optString(it) } } } catch (e: Exception) { emptyMap() }
        counts = try { JSONObject(p.liveCounts).let { o -> o.keys().asSequence().associateWith { o.optInt(it) } } } catch (e: Exception) { emptyMap() }
    }

    /** [key] played, from [from]: it is no longer "açılmadı", its source is tried first next time, it counts once more. */
    private fun played(ctx: Context, key: String, from: String) {
        setFailed(ctx, key, false)
        val p = Prefs(ctx)
        if (from.isNotBlank()) {
            worked = worked + (key to from)
            p.liveWorked = JSONObject(worked).toString()
        }
        counts = counts + (key to (counts[key] ?: 0) + 1)
        // Only the most watched are kept, so the list stays small.
        val top = counts.entries.sortedByDescending { it.value }.take(300).associate { it.key to it.value }
        counts = top
        p.liveCounts = JSONObject(top).toString()
    }

    fun failedKeys(ctx: Context): Set<String> = keys(Prefs(ctx).liveFailed).toSet()

    fun isFailed(ctx: Context, key: String) = key in failedKeys(ctx)

    private fun setFailed(ctx: Context, key: String, failed: Boolean) {
        val list = keys(Prefs(ctx).liveFailed).toMutableList()
        if (failed == (key in list)) return
        if (failed) list.add(key) else list.remove(key)
        Prefs(ctx).liveFailed = JSONArray(list.takeLast(500)).toString()
    }

    /** Every channel that would not open put out of sight; how many. */
    fun hideFailed(ctx: Context): Int {
        val gone = failedKeys(ctx)
        if (gone.isEmpty()) return 0
        val list = keys(Prefs(ctx).liveHiddenChannels).toMutableList()
        val add = gone.filter { it !in list }
        list.addAll(add)
        Prefs(ctx).liveHiddenChannels = JSONArray(list).toString()
        return add.size
    }

    const val SORT_NUMBER = 0
    const val SORT_NAME = 1
    const val SORT_WATCHED = 2
    val SORT_NAMES = listOf("Numaraya göre", "Ada göre", "En çok izlenen önce")

    /** The channels in the order the owner chose (number, name, most watched). */
    fun sorted(ctx: Context, list: List<Channel>): List<Channel> = when (Prefs(ctx).liveSort) {
        SORT_NAME -> list.sortedWith(compareBy(java.text.Collator.getInstance(Locale("tr", "TR"))) { it.name })
        SORT_WATCHED -> list.sortedByDescending { counts[it.key] ?: 0 }
        else -> list.sortedBy { if (it.number > 0) it.number else Int.MAX_VALUE }
    }

    // ── What is on now, by kind ─────────────────────────────────────────────────

    val KINDS = listOf("Film", "Dizi", "Spor", "Haber", "Çocuk", "Belgesel")
    const val NOW_PREFIX = "Şimdi · "

    /** What [ch] shows now: Film, Dizi… from the guide; a sports or news channel by its category's name. */
    fun kindNow(ch: Channel): String {
        // The public guide's kind, unless the subscription says something else is on.
        val shown = nowOf(ch)
        LiveGuide.of(ch.real).firstOrNull { it.current }?.takeIf { shown == null || same(shown.title, it.title) }
            ?.kind?.takeIf { it.isNotEmpty() }?.let { return it }
        val g = ch.group.lowercase(Locale("tr", "TR"))
        return when {
            "spor" in g || "sport" in g -> "Spor"
            "haber" in g || "news" in g -> "Haber"
            "çocuk" in g || "cocuk" in g || "kids" in g -> "Çocuk"
            "belgesel" in g || "documentary" in g -> "Belgesel"
            else -> ""
        }
    }

    /** The "Şimdi · Film"… tabs that have channels now, each with its channels. */
    fun nowTabs(ctx: Context): List<Pair<String, List<Channel>>> {
        val all = tvOnly(shownChannels(ctx))
        val by = all.groupBy { kindNow(it) }
        return KINDS.mapNotNull { k -> by[k]?.takeIf { it.isNotEmpty() }?.let { NOW_PREFIX + k to it } }
    }

    fun addRecent(ctx: Context, key: String) {
        val list = (listOf(key) + recent(ctx).filter { it != key }).take(12)
        Prefs(ctx).liveRecent = JSONArray(list).toString()
    }

    // ── Categories ──────────────────────────────────────────────────────────────

    fun hiddenGroups(ctx: Context): Set<String> = keys(Prefs(ctx).liveHidden).toSet()

    /** The groups the owner keeps, in order. */
    fun shownGroups(ctx: Context): List<String> {
        val hidden = hiddenGroups(ctx)
        return groups.filter { it !in hidden }
    }

    /**
     * Every channel except those in switched-off categories (a channel with no category always
     * shows) and those put out of sight one by one.
     */
    fun shownChannels(ctx: Context): List<Channel> {
        val hidden = hiddenGroups(ctx)
        val gone = hiddenChannels(ctx)
        val shut = shutGroups(ctx)
        return sorted(ctx, channels.filter {
            (hidden.isEmpty() || it.group.isBlank() || it.group !in hidden) && it.key !in gone && (shut.isEmpty() || it.group !in shut)
        })
    }

    // ── Locked categories ───────────────────────────────────────────────────────

    /** The categories that open only with the PIN (Ayarlar › Güvenlik's). */
    fun lockedGroups(ctx: Context): Set<String> = keys(Prefs(ctx).liveLocked).toSet()

    /** Opened with the PIN: the locked categories show until Canlı TV is left. */
    @Volatile var unlocked = false

    /** The locked categories still shut now (none once [unlocked]). */
    fun shutGroups(ctx: Context): Set<String> = if (unlocked) emptySet() else lockedGroups(ctx)

    /** [list] without the channels of shut categories (favourites, recent, own groups keep them out too). */
    fun withoutShut(ctx: Context, list: List<Channel>): List<Channel> {
        val shut = shutGroups(ctx)
        return if (shut.isEmpty()) list else list.filter { it.group !in shut }
    }

    fun setLocked(ctx: Context, group: String, on: Boolean) {
        val list = keys(Prefs(ctx).liveLocked).toMutableList()
        list.remove(group)
        if (on) list.add(group)
        Prefs(ctx).liveLocked = JSONArray(list).toString()
    }

    fun hiddenChannels(ctx: Context): Set<String> = keys(Prefs(ctx).liveHiddenChannels).toSet()

    /** Puts a channel out of sight, or back; true when it is now hidden. */
    fun toggleHidden(ctx: Context, key: String): Boolean {
        val list = keys(Prefs(ctx).liveHiddenChannels).toMutableList()
        val hide = key !in list
        if (hide) list.add(key) else list.remove(key)
        Prefs(ctx).liveHiddenChannels = JSONArray(list).toString()
        return hide
    }

    /** Every hidden channel back in sight. */
    fun showAllChannels(ctx: Context) {
        Prefs(ctx).liveHiddenChannels = "[]"
    }

    /** The channels of a tab by its name: recent, favourites, every channel, a source or a category. */
    fun channelsOf(ctx: Context, name: String): List<Channel> {
        // The section the page shows (Abonelik or Eklentiler): the guide is that section's too.
        val section = prefer
        val all = ofSection(shownChannels(ctx), section)
        val byKey = channels.associateBy { it.key }
        val list = when (name) {
            "Son izlenenler" -> withoutShut(ctx, recent(ctx).mapNotNull { byKey[it] })
            "Favoriler" -> withoutShut(ctx, favourites(ctx).mapNotNull { byKey[it] })
            "Tüm kanallar", "" -> tvOnly(all)
            in myGroupNames(ctx) -> withoutShut(ctx, myGroup(ctx, name))
            in sourceGroupsOf(section) -> ofSource(name, all)
            else -> if (name.startsWith(NOW_PREFIX)) all.filter { NOW_PREFIX + kindNow(it) == name }.ifEmpty { all }
                else all.filter { groupIn(it, section) == name }.ifEmpty { all }
        }
        return ofSection(list, section)
    }

    /**
     * Which categories show: every one with a tick, OK on a line switches it. "Hepsini seç" and
     * "Hepsini kaldır" on top. Opens after connecting and from Ayarlar › Canlı TV kategorileri.
     */
    fun chooseGroups(a: Activity, done: () -> Unit) {
        if (channels.isEmpty() && cached(a).isEmpty()) {
            Glass.toast(a, "Kanallar okunuyor…")
            Thread {
                try { load(a.applicationContext) } catch (_: Exception) {}
                a.runOnUiThread {
                    if (a.isFinishing) return@runOnUiThread
                    if (groups.isEmpty()) Glass.toast(a, "Kategori bulunamadı") else chooseGroups(a, done)
                }
            }.start()
            return
        }
        val all = groups
        if (all.isEmpty()) {
            Glass.toast(a, "Kategori bulunamadı")
            return
        }
        val counts = channels.groupingBy { it.group }.eachCount()
        val off = hiddenGroups(a).toMutableSet()
        val marks = ArrayList<android.widget.ImageView>()
        fun paint() = marks.forEachIndexed { i, m -> m.alpha = if (all[i] in off) 0f else 1f }
        Dialogs.form(
            a, "Canlı TV kategorileri",
            "İşaretli olanlar Canlı TV'de görünür. OK ile aç ya da kapat.",
            "Kaydet", wide = true,
            build = { ui, box ->
                fun line(label: String, value: String, mark: Boolean, click: () -> Unit): View {
                    val row = ui.hbox()
                    row.gravity = android.view.Gravity.CENTER_VERTICAL
                    row.isFocusable = true
                    row.isClickable = true
                    row.setPadding(ui.u(24), 0, ui.u(24), 0)
                    val check = android.widget.ImageView(a)
                    check.setImageResource(R.drawable.ic_check)
                    check.setColorFilter(C.TEXT, android.graphics.PorterDuff.Mode.SRC_IN)
                    val ring = android.widget.FrameLayout(a)
                    ring.background = ui.round(android.graphics.Color.TRANSPARENT, 8, 2, C.STROKE)
                    ring.addView(check, ui.fl(ui.match, ui.match).apply { setMargins(ui.u(4), ui.u(4), ui.u(4), ui.u(4)) })
                    if (mark) {
                        row.addView(ring, ui.ll(ui.u(34), ui.u(34), right = 20))
                        marks.add(check)
                    }
                    val t = ui.text(label, 25, C.TEXT, 500)
                    t.maxLines = 1
                    t.ellipsize = android.text.TextUtils.TruncateAt.END
                    row.addView(t, ui.ll(0, ui.wrap, weight = 1f))
                    val v = ui.text(value, 21, C.TEXT3, 500)
                    row.addView(v, ui.ll(ui.wrap, ui.wrap, left = 16))
                    row.setOnFocusChangeListener { _, f ->
                        row.background = if (f) ui.round(android.graphics.Color.WHITE, D.PLATE) else null
                        t.setTextColor(if (f) C.INK else C.TEXT)
                        v.setTextColor(if (f) android.graphics.Color.argb(153, 11, 11, 13) else C.TEXT3)
                        check.setColorFilter(if (f) C.INK else C.TEXT, android.graphics.PorterDuff.Mode.SRC_IN)
                        ring.background = ui.round(android.graphics.Color.TRANSPARENT, 8, 2, if (f) C.INK else C.STROKE)
                    }
                    row.setOnClickListener { click() }
                    return row
                }
                val list = ui.vbox()
                list.setPadding(0, ui.u(4), 0, ui.u(4))
                val first = line("Hepsini seç", "", false) { off.clear(); paint() }
                list.addView(first, ui.ll(ui.match, ui.u(68), bottom = 4))
                list.addView(line("Hepsini kaldır", "", false) { off.addAll(all); paint() }, ui.ll(ui.match, ui.u(68), bottom = 10))
                for (g in all) {
                    list.addView(line(g, "${counts[g] ?: 0} kanal", true) {
                        if (!off.remove(g)) off.add(g)
                        paint()
                    }, ui.ll(ui.match, ui.u(68), bottom = 4))
                }
                paint()
                val scroll = android.widget.ScrollView(a)
                scroll.isVerticalScrollBarEnabled = false
                scroll.addView(list)
                box.addView(ui.clipBox(scroll), ui.ll(ui.match, ui.u(minOf((all.size + 2) * 72 + 20, 560))))
                first
            },
            ok = {
                if (off.containsAll(all)) {
                    Glass.toast(a, "En az bir kategori seç")
                    false
                } else {
                    Prefs(a).liveHidden = JSONArray(all.filter { it in off }).toString()
                    done()
                    true
                }
            }
        )
    }

    // ── Many channels at once ───────────────────────────────────────────────────

    /** Puts every one of [keys] among the favourites ([on]) or takes them out; how many changed. */
    fun favouriteAll(ctx: Context, keys: Collection<String>, on: Boolean): Int {
        val list = favourites(ctx).toMutableList()
        val before = list.size
        // Sets, not lists: "all 5,000 channels" must not take seconds.
        if (on) { val have = list.toHashSet(); keys.forEach { if (have.add(it)) list.add(it) } } else list.removeAll(keys.toSet())
        Prefs(ctx).liveFav = JSONArray(list).toString()
        return kotlin.math.abs(list.size - before)
    }

    /** Puts every one of [keys] out of sight; how many were not already. */
    fun hideAll(ctx: Context, keys: Collection<String>): Int {
        val list = keys(Prefs(ctx).liveHiddenChannels).toMutableList()
        val have = list.toHashSet()
        val add = keys.filter { it !in have }.distinct()
        list.addAll(add)
        Prefs(ctx).liveHiddenChannels = JSONArray(list).toString()
        return add.size
    }

    /** Moves [keys] into category [group] (only in LeXia); "" gives each back the list's own. */
    fun moveToCategory(ctx: Context, keys: Collection<String>, group: String) {
        val p = Prefs(ctx)
        val o = try { JSONObject(p.liveGroupOf.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        val real = channels.associate { it.key to it.realGroup }
        for (k in keys) if (group.isBlank() || group == real[k]) o.remove(k) else o.put(k, group)
        p.liveGroupOf = o.toString()
        channels = own(ctx, channels)
    }

    /**
     * Gives [keys] the numbers [start], [start]+1… in their order; a channel that had one of these
     * numbers of the owner's loses it (one number, one channel). The last number given, or 0.
     */
    fun numberFrom(ctx: Context, keys: List<String>, start: Int): Int {
        if (keys.isEmpty() || start !in 1..9999) return 0
        val p = Prefs(ctx)
        val o = try { JSONObject(p.liveNumbers.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        val given = keys.distinct().take(10_000 - start).mapIndexed { i, k -> k to (start + i) }
        val numbers = given.map { it.second.toString() }.toSet()
        val givenKeys = given.mapTo(HashSet()) { it.first }
        o.keys().asSequence().toList().filter { k -> k !in givenKeys && o.optString(k) in numbers }.forEach { o.remove(it) }
        given.forEach { (k, n) -> o.put(k, n.toString()) }
        p.liveNumbers = o.toString()
        channels = own(ctx, channels)
        return given.lastOrNull()?.second ?: 0
    }

    /** The owner's groups, in order, each with its channel keys in order. */
    fun myGroups(ctx: Context): List<Pair<String, List<String>>> = try {
        val arr = JSONArray(Prefs(ctx).liveMyGroups.ifBlank { "[]" })
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { g ->
            val name = g.optString("n").trim()
            val k = g.optJSONArray("k") ?: JSONArray()
            if (name.isEmpty()) null else name to (0 until k.length()).map { k.optString(it) }.filter { it.isNotBlank() }
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun myGroupNames(ctx: Context): List<String> = myGroups(ctx).map { it.first }

    /** The channels of the owner's group [name], in the order they were added. */
    fun myGroup(ctx: Context, name: String): List<Channel> {
        val byKey = channels.associateBy { it.key }
        return myGroups(ctx).firstOrNull { it.first == name }?.second.orEmpty().mapNotNull { byKey[it] }
    }

    private fun saveGroups(ctx: Context, groups: List<Pair<String, List<String>>>) {
        Prefs(ctx).liveMyGroups = JSONArray().apply {
            groups.forEach { (n, k) -> put(JSONObject().put("n", n).put("k", JSONArray(k.distinct()))) }
        }.toString()
    }

    /** Names a new group cannot take: the page's own tabs and the categories. */
    fun groupNameTaken(ctx: Context, name: String): Boolean {
        val n = name.trim()
        val fixed = listOf("Son izlenenler", "Favoriler", "Tüm kanallar", "Arama", SUBSCRIPTION)
        return n.isEmpty() || n.startsWith(NOW_PREFIX.trim()) || fixed.any { it.equals(n, ignoreCase = true) } ||
            groups.any { it.equals(n, ignoreCase = true) } || sourceGroups().any { it.equals(n, ignoreCase = true) }
    }

    /** Adds [keys] to the owner's group [name] (made when new); how many were not in it. */
    fun addToGroup(ctx: Context, name: String, keys: Collection<String>): Int {
        val n = name.trim()
        val all = myGroups(ctx).toMutableList()
        val at = all.indexOfFirst { it.first == n }
        val had = if (at >= 0) all[at].second else emptyList()
        val hadSet = had.toHashSet()
        val add = keys.filter { it !in hadSet }.distinct()
        if (at >= 0) all[at] = n to had + add else all.add(n to add)
        saveGroups(ctx, all)
        return add.size
    }

    /** Takes [keys] out of the owner's group [name]; a group left empty goes. */
    fun removeFromGroup(ctx: Context, name: String, keys: Collection<String>) {
        val drop = keys.toSet()
        saveGroups(ctx, myGroups(ctx).map { (n, k) -> if (n == name) n to k.filter { it !in drop } else n to k }.filter { it.second.isNotEmpty() })
    }

    fun deleteGroup(ctx: Context, name: String) {
        saveGroups(ctx, myGroups(ctx).filter { it.first != name })
    }

    // ── Setting up ──────────────────────────────────────────────────────────────

    /** Ayarlar › Canlı TV: the portal's address and the MAC address, then a test. */
    fun setup(a: Activity, done: () -> Unit) {
        val p = Prefs(a)
        var portalField: android.widget.EditText? = null
        var macField: android.widget.EditText? = null
        Dialogs.form(
            a, "Canlı TV aboneliği",
            "Sağlayıcının verdiği portal adresi ve MAC adresi. Yalnızca bu TV'de saklanır.",
            "Bağlan", wide = true,
            build = { ui, box ->
                box.addView(ui.label("PORTAL ADRESİ"), ui.ll(ui.wrap, ui.wrap))
                val portal = Dialogs.field(a, ui, p.livePortal, "http://ornek.com:8080/c/")
                box.addView(portal, ui.ll(ui.match, ui.wrap, top = 10))
                box.addView(ui.label("MAC ADRESİ"), ui.ll(ui.wrap, ui.wrap, top = 26))
                val mac = Dialogs.field(a, ui, p.liveMac, "00:1A:79:00:00:00")
                box.addView(mac, ui.ll(ui.match, ui.wrap, top = 10))
                portalField = portal
                macField = mac
                portal
            },
            ok = {
                val portal = portalField?.text?.toString()?.trim().orEmpty()
                val mac = Stalker.normalMac(macField?.text?.toString().orEmpty())
                when {
                    portal.isEmpty() && mac.isEmpty() -> {
                        p.livePortal = ""
                        p.liveMac = ""
                        channels = emptyList()
                        Glass.toast(a, "Canlı TV aboneliği kaldırıldı")
                        done()
                        true
                    }
                    portal.isEmpty() -> { Glass.toast(a, "Portal adresini yaz"); false }
                    !Stalker.validMac(mac) -> { Glass.toast(a, "MAC adresi 00:1A:79:12:34:56 gibi olmalı"); false }
                    else -> {
                        p.livePortal = Stalker.canonical(portal)
                        p.liveMac = mac
                        Glass.toast(a, "Aboneliğe bağlanılıyor…")
                        Thread {
                            val list = try { load(a.applicationContext) } catch (e: Exception) { emptyList() }
                            val fromPortal = list.count { ch -> ch.sources.any { it.portal } }
                            a.runOnUiThread {
                                if (fromPortal > 0) {
                                    Glass.toast(a, "Abonelik bağlandı: $fromPortal kanal")
                                    // Then which of its categories to keep.
                                    if (groups.size > 1) chooseGroups(a, done) else done()
                                } else {
                                    Glass.toast(a, "Bağlanamadı: ${problem.ifEmpty { "adresi ve MAC'i denetle" }}", long = true)
                                    done()
                                }
                            }
                        }.start()
                        true
                    }
                }
            }
        )
    }
}
