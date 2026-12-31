package tv.lexia.launcher

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Listem's backup, with no account: a code like "LX-7K4P-92QM-3F5T" is made on the TV. The lists are
 * locked (AES-GCM) with a key from that code and kept on the site under a hash of that key, so neither the
 * site nor its owner can read them. Codes made until 29 Aralık have eight letters and go on as they are. The code itself is also kept in a small preferences file that
 * Android's own backup (the TV's Google account) may carry over to a new install.
 * A backup not refreshed for 90 days is removed by the site; using the TV refreshes it weekly.
 */
object Backup {
    private const val FILE = "lexia_backup"
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    /** Replaced in tests. */
    @Volatile internal var endpoint = Net.OLD_SITE + "/api/backup"

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The code, "LX-XXXX-XXXX-XXXX" (older: "LX-XXXX-XXXX"), or null when backups are off. */
    fun code(ctx: Context): String? = store(ctx).getString("code", null)?.takeIf { valid(it) }

    fun lastAt(ctx: Context): Long = store(ctx).getLong("at", 0L)

    fun valid(code: String) = Regex("^LX(-[$ALPHABET]{4}){2,3}$").matches(code)

    /** "lx 7k4p 92qm", "LX7K4P92QM" → "LX-7K4P-92QM"; null if it is not a code. */
    fun normalize(raw: String): String? {
        val s = raw.uppercase().filter { it.isLetterOrDigit() }.removePrefix("LX")
        if (s.length != LETTERS && s.length != OLD_LETTERS) return null
        val c = written(s)
        return if (valid(c)) c else null
    }

    private fun newCode(): String {
        val r = SecureRandom()
        return written((1..LETTERS).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString(""))
    }

    /** Eight letters could be tried one by one by who holds a locked copy; twelve cannot (29 Aralık). */
    private const val LETTERS = 12
    private const val OLD_LETTERS = 8

    private fun written(letters: String) = "LX-" + letters.chunked(4).joinToString("-")

    /**
     * Where the backup lives on the site: a hash of the slow [key], so the site never sees the code. Until 29 Aralık
     * it was one of the code itself: who saw the address could try every code against it in minutes, past the lock.
     */
    private fun id(code: String): String = hex(MessageDigest.getInstance("SHA-256").digest("lexia-place:".toByteArray() + key(code).encoded))

    /** Where a code of the older kind was kept until then: still read from, never written to; the site clears it itself. */
    private fun oldId(code: String): String? =
        if (code.count { it.isLetterOrDigit() } != OLD_LETTERS + 2) null
        else hex(MessageDigest.getInstance("SHA-256").digest(("lexia-id:" + code).toByteArray()))

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** The last code's key: slow to make, and asked for by its address and its lock. */
    @Volatile private var made: Pair<String, SecretKeySpec>? = null

    private fun key(code: String): SecretKeySpec {
        made?.let { (c, k) -> if (c == code) return k }
        val salt = "lexia-backup-v1".toByteArray()
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        val k = f.generateSecret(PBEKeySpec(code.toCharArray(), salt, 20000, 256)).encoded
        return SecretKeySpec(k, "AES").also { made = code to it }
    }

    /** Packed (gzip) before locking: the watch history makes the text large. */
    private fun lock(code: String, text: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(code), GCMParameterSpec(128, iv))
        val packed = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray(Charsets.UTF_8)) } }.toByteArray()
        return Base64.encodeToString(iv + c.doFinal(packed), Base64.NO_WRAP)
    }

    /** A whole backup unpacked is a few megabytes; another person's code may hold anything (29 Aralık). */
    private const val MAX_BYTES = 32 * 1024 * 1024

    /** Older backups were not packed; both are read. */
    private fun unlock(code: String, blob: String): String? = try {
        val all = Base64.decode(blob.trim(), Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(code), GCMParameterSpec(128, all.copyOfRange(0, 12)))
        val plain = c.doFinal(all.copyOfRange(12, all.size))
        val gzip = plain.size > 2 && plain[0] == 0x1f.toByte() && plain[1] == 0x8b.toByte()
        val bytes = if (gzip) GZIPInputStream(ByteArrayInputStream(plain)).use { Net.readCapped(it, MAX_BYTES) } else plain
        String(bytes, Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    /** A whole preferences file as JSON, each value with its type. */
    private fun dump(ctx: Context, file: String): JSONObject {
        val o = JSONObject()
        for ((k, v) in ctx.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE).all) {
            val t = when (v) {
                is Long -> "l"
                is Int -> "i"
                is Boolean -> "b"
                is Float -> "f"
                is String -> "s"
                is Set<*> -> "S"
                else -> continue
            }
            o.put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) JSONArray(v.toList()) else v))
        }
        return o
    }

    /**
     * Puts back what [dump] wrote, record by record, never one side over the other wholesale: a
     * record missing here comes from the backup; one on both sides stays as it is here, except a
     * place in a film ([placeWins]), where the later one wins.
     */
    private fun merge(ctx: Context, file: String, o: JSONObject?) {
        if (o == null) return
        val sp = ctx.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
        val here = sp.all
        fun backupLong(k: String) = o.optJSONObject(k)?.optLong("v") ?: 0L
        val e = sp.edit()
        for (k in o.keys()) {
            val item = o.optJSONObject(k) ?: continue
            val place = PLACE.find(k)
            val take = if (k.endsWith("_left") && "${k.removeSuffix("_left")}_last" in here) false // "Diziyi bıraktım": played here, this TV knows better.
            else if (place == null) k !in here else {
                val id = place.groupValues[1]
                placeWins((here["${id}_updated"] as? Long) ?: 0L, backupLong("${id}_updated"), here["${id}_done"] == true)
            }
            if (!take) continue
            when (item.optString("t")) {
                "l" -> e.putLong(k, item.optLong("v"))
                "i" -> e.putInt(k, item.optInt("v"))
                "b" -> e.putBoolean(k, item.optBoolean("v"))
                "f" -> e.putFloat(k, item.optDouble("v").toFloat())
                "s" -> e.putString(k, item.optString("v"))
                "S" -> item.optJSONArray("v")?.let { a -> e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet()) }
            }
        }
        e.commit()
    }

    /** A place in a film (position, length, when) is one record: its three keys. */
    private val PLACE = Regex("^(.+)_(position|duration|updated|credits)$")

    /**
     * The backup's place in a film is taken when it was left later than the one here; never over a
     * film finished here since (its place was cleared on purpose).
     */
    internal fun placeWins(hereAt: Long, backupAt: Long, finishedHere: Boolean): Boolean =
        backupAt > hereAt && !(finishedHere && hereAt == 0L)

    /** Two lists of titles as one: this TV's first, in its order, then the backup's others. */
    internal fun union(here: List<Pick>, backup: List<Pick>): List<Pick> {
        val keys = here.map { it.key }.toHashSet()
        return here + backup.filter { keys.add(it.key) }
    }

    /** Named lists as one: a list on both sides has the titles of both, one only in the backup comes after. */
    internal fun unionLists(
        here: List<Pair<String, List<Pick>>>, backup: List<Pair<String, List<Pick>>>
    ): List<Pair<String, List<Pick>>> {
        val out = LinkedHashMap<String, List<Pick>>()
        for ((name, items) in here + backup) out[name] = out[name]?.let { union(it, items) } ?: items
        return out.toList()
    }

    /**
     * What is kept: Listem, reminders, watched, liked, turned down, lately opened, when each Listem
     * film came in; and (v2) where each film was left, İzlediklerim, the favourite source, the
     * Stremio add-ons and the Nuvio repositories; "Kendi listelerin" and the people followed; the series let to pile up
     * ("Biriktir") and what was taken out of "Yarım kalanlar" (23 Aralık); what was
     * learned of the owner's taste and of the sites, and the sites left out (22 Aralık); what was chosen in the player
     * for each title (sound, subtitle, speed), the intros and credits learned, "Sıradaki", the weekend's plan and
     * the last searches (27 Aralık).
     */
    internal fun payload(ctx: Context, p: Prefs, full: Boolean = true): String = JSONObject()
        .put("v", 2)
        .put("play", dump(ctx, MediaPlaybackStore.FILE_NAME))
        .put("hist", if (full) dump(ctx, WatchHistory.FILE) else null)
        .put("fav", JSONObject().put("id", p.favSource).put("name", p.favSourceName))
        .put("addons", ctx.applicationContext.getSharedPreferences(MediaAddonRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(MediaAddonRepository.KEY_INSTALLED, null).orEmpty())
        .put("repos", JSONArray(repos(ctx)))
        .put("watch", JSONArray(p.watchlist.map { it.toJson() }))
        .put("remind", JSONArray(p.reminders.map { it.toJson() }))
        .put("platRemind", JSONArray(p.platReminders.map { it.toJson() }))
        .put("watched", JSONArray(p.watched.toList()))
        .put("liked", JSONObject(p.liked.mapValues { JSONArray(it.value) }))
        .put("disliked", JSONObject(p.disliked.mapValues { JSONArray(it.value) }))
        .put("dislikedNames", JSONObject(p.dislikedNames))
        .put("recent", JSONArray(p.recent.map { it.toJson() }))
        .put("added", JSONObject(p.listAdded))
        .put("lists", JSONArray(p.myLists.map { (name, items) ->
            JSONObject().put("name", name).put("items", JSONArray(items.map { it.toJson() }))
        }))
        .put("follow", Follow.toJson(Follow.people(ctx)))
        .put("batch", JSONArray(p.batchSeries.sorted()))
        .put("contOff", JSONObject(p.contOff))
        .put("ownLooks", JSONObject(p.ownLooks))
        .put("ownRows", JSONObject().also { o -> p.ownRows.forEach { (s, r) -> o.put(s, r.toJson()) } })
        .put("taste", Taste.backup(ctx))
        .put("sites", SourceMemory(ctx).backup())
        .put("sitesOff", JSONArray(p.sitesOff.sorted()))
        .put("chosen", chosen(ctx))
        .put("listNext", p.listNext)
        .put("weekend", p.weekendPlan)
        .put("searches", p.searches)
        .put("searchOpens", p.searchOpens)
        .put("searchPeople", p.searchPeople)
        .toString()

    /** Keys in order: the same choices are always the same text ([sync] compares it). */
    private fun chosen(ctx: Context): JSONObject = try {
        JSONObject().also { o ->
            for ((file, all) in com.nuvio.tv.LeXiaNuvio.chosen(ctx)) o.put(file, JSONObject().also { f -> all.toSortedMap().forEach { (k, v) -> f.put(k, v) } })
        }
    } catch (e: Exception) {
        JSONObject()
    }

    private fun repos(ctx: Context): List<String> = try {
        NuvioJsRepository(ctx).installedRepositories().map { it.manifestUrl }.filter { it.isNotBlank() }
    } catch (e: Exception) {
        emptyList()
    }

    internal fun apply(ctx: Context, p: Prefs, text: String): Boolean = try {
        val o = JSONObject(text)
        // One record that cannot be read is left out; it kept the whole backup from coming back (28 Aralık).
        fun picks(n: String) = Pick.all(o.optJSONArray(n))
        fun genres(n: String): Map<String, List<String>> = o.optJSONObject(n)?.let { m ->
            m.keys().asSequence().mapNotNull { k -> m.optJSONArray(k)?.let { a -> k to (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } }.toMap()
        } ?: emptyMap()
        val added = o.optJSONObject("added")?.let { m -> m.keys().asSequence().associateWith { m.optLong(it) }.filterValues { it > 0L } } ?: emptyMap()
        // Record by record: what is on this TV stays, what only the backup has is added.
        p.watchlist = union(p.watchlist, picks("watch"))
        val addedHere = p.listAdded
        p.listAdded = addedHere + added.filter { (k, at) -> addedHere[k]?.let { at < it } ?: true }
        p.reminders = union(p.reminders, picks("remind"))
        p.platReminders = union(p.platReminders, picks("platRemind"))
        p.watched = p.watched + (o.optJSONArray("watched")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toSet() } ?: emptySet())
        // A title liked here and turned down in the backup (or the other way) keeps this TV's word.
        val likedHere = p.liked
        val dislikedHere = p.disliked
        p.liked = likedHere + genres("liked").filterKeys { it !in likedHere && it !in dislikedHere }
        p.disliked = dislikedHere + genres("disliked").filterKeys { it !in likedHere && it !in dislikedHere }
        o.optJSONObject("dislikedNames")?.let { n -> p.dislikedNames = n.keys().asSequence().associateWith { n.optString(it) } + p.dislikedNames }
        p.recent = union(p.recent, picks("recent"))
        // Older backups have none of these.
        o.optJSONArray("lists")?.let { a ->
            p.myLists = unionLists(p.myLists, (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .map { it.optString("name") to Pick.all(it.optJSONArray("items")) }.filter { it.first.isNotBlank() })
        }
        Follow.add(ctx, Follow.fromJson(o.optJSONArray("follow")))
        o.optJSONArray("batch")?.let { a -> p.batchSeries = p.batchSeries + (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
        o.optJSONObject("contOff")?.let { m ->
            val here = p.contOff
            p.contOff = here + m.keys().asSequence().associateWith { k -> maxOf(m.optLong(k), here[k] ?: 0L) }
        }
        o.optJSONObject("ownRows")?.let { m ->
            p.ownRows = OwnRows.SLOTS.mapNotNull { s -> OwnRows.read(m.optJSONObject(s))?.let { s to it } }.toMap() + p.ownRows
        }
        o.optJSONObject("ownLooks")?.let { m ->
            p.ownLooks = m.keys().asSequence().associateWith { m.optString(it) } + p.ownLooks
            Looks.init(p)
        }
        o.optJSONArray("sitesOff")?.let { a -> p.sitesOff = p.sitesOff + (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
        o.optJSONObject("sites")?.let { SourceMemory(ctx).restore(it) }
        o.optJSONObject("taste")?.let { Taste.restore(ctx, it) }
        applyMedia(ctx, p, o)
        o.optString("listNext").let { n -> if (n.isNotEmpty() && p.listNext.isEmpty() && p.watchlist.any { it.key == n }) { p.listNext = n; p.watchlist = p.watchlist } }
        o.optString("weekend").let { if (it.isNotEmpty() && p.weekendPlan.isEmpty()) p.weekendPlan = it }
        o.optString("searches").let { if (it.isNotEmpty() && p.searches.isEmpty()) p.searches = it }
        o.optString("searchOpens").let { if (it.isNotEmpty() && p.searchOpens.isEmpty()) p.searchOpens = it }
        o.optString("searchPeople").let { if (it.isNotEmpty() && p.searchPeople.isEmpty()) p.searchPeople = it }
        o.optJSONObject("chosen")?.let { c ->
            com.nuvio.tv.LeXiaNuvio.putChosen(ctx, c.keys().asSequence().associateWith { f ->
                c.optJSONObject(f)?.let { all -> all.keys().asSequence().associateWith { all.get(it) } }.orEmpty()
            })
        }
        true
    } catch (e: Exception) {
        false
    }

    /** The v2 part: nothing here is lost when one piece fails (a repository that no longer answers). */
    private fun applyMedia(ctx: Context, p: Prefs, o: JSONObject) {
        merge(ctx, MediaPlaybackStore.FILE_NAME, o.optJSONObject("play"))
        o.optJSONObject("hist")?.let { h ->
            fun text(k: String) = h.optJSONObject(k)?.optString("v")
            WatchHistory(ctx).merge(text(WatchHistory.KEY_TITLES), text(WatchHistory.KEY_FINISHES))
        }
        applySources(ctx, p, o)
    }

    /** Only the sources: the favourite source, the Stremio add-ons and the Nuvio repositories. */
    private fun applySources(ctx: Context, p: Prefs, o: JSONObject) {
        o.optJSONObject("fav")?.let { f ->
            if (p.favSource.isBlank() && f.optString("id").isNotBlank()) {
                p.favSource = f.optString("id")
                p.favSourceName = f.optString("name")
            }
        }
        val store = ctx.applicationContext.getSharedPreferences(MediaAddonRepository.PREFS_NAME, Context.MODE_PRIVATE)
        val here = store.getString(MediaAddonRepository.KEY_INSTALLED, null)
        val both = unionAddons(here, o.optString("addons"))
        if (both != null) store.edit().putString(MediaAddonRepository.KEY_INSTALLED, both).apply()
        val urls = o.optJSONArray("repos") ?: return
        val have = repos(ctx).toSet()
        val nuvio = NuvioJsRepository(ctx)
        for (i in 0 until urls.length()) {
            val url = urls.optString(i)
            if (url.isBlank() || url in have) continue
            try {
                nuvio.addRepository(url)
            } catch (e: Exception) {
            }
        }
    }

    /**
     * The add-ons kept here, then the backup's that are not (one is the same at the same address, or by its name with
     * other settings: [MediaAddonRepository.addAddon]). Null when the backup brings none. With a single add-on here,
     * or an emptied list, none of them came.
     */
    internal fun unionAddons(here: String?, backup: String): String? {
        fun list(text: String?) = try { JSONArray(text.orEmpty().ifBlank { "[]" }) } catch (e: Exception) { JSONArray() }
        fun names(a: JSONObject): List<String> {
            val url = a.optString("url").trim().lowercase()
            return if (url.isEmpty()) emptyList() else listOf(url.trimEnd('/'), a.optString("id") + " " + url.substringBefore('?').trimEnd('/'))
        }
        val out = list(here)
        val have = (0 until out.length()).flatMapTo(HashSet()) { out.optJSONObject(it)?.let(::names).orEmpty() }
        val theirs = list(backup)
        var came = false
        for (i in 0 until theirs.length()) {
            val a = theirs.optJSONObject(i) ?: continue
            val names = names(a)
            if (names.isEmpty() || names.any { it in have }) continue
            have.addAll(names)
            out.put(a)
            came = true
        }
        return if (came) out.toString() else null
    }

    private fun sig(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray())).take(16)

    /** Turns backups on with a new code and sends the first copy (off the main thread). */
    fun start(ctx: Context, done: (Boolean) -> Unit) {
        val code = newCode()
        store(ctx).edit().putString("code", code).remove("sig").remove("at").remove("tries").apply()
        // A new code: there is nothing of it to bring back first.
        Prefs(ctx).backupChecked = true
        Thread { done(upload(ctx)) }.start()
    }

    /** What Ayarlar says of the backup: that it goes on, or plainly that it does not. */
    fun state(ctx: Context, now: Long = System.currentTimeMillis()): String {
        if (code(ctx) == null) return "Yedek yok"
        val at = lastAt(ctx)
        val days = (now - at) / 86400_000L
        return when {
            at == 0L -> "Henüz yedeklenmedi"
            days >= LATE_DAYS -> "$days gündür yedeklenmedi"
            !whole(ctx) -> "İzlediklerin yedeklenemedi"
            else -> "Yedekleniyor"
        }
    }

    /** An unchanged list is sent once a week ([sync]): some days more than that is late. */
    private const val LATE_DAYS = 10L

    /** The last copy sent had everything in it; false when only the one without İzlediklerim was taken. */
    fun whole(ctx: Context): Boolean = store(ctx).getBoolean("whole", true)

    /** Sends the lists now; true when the site kept them. Never before the ones there were brought back ([bringBack]). */
    fun upload(ctx: Context): Boolean = upload(ctx) { restore(ctx, it) }

    internal fun upload(ctx: Context, bring: (String) -> Came): Boolean {
        val code = code(ctx) ?: return false
        if (!Prefs(ctx).backupChecked && !bringBack(ctx, code) { bring(code) }) return false
        return send(ctx) { Net.postText("$endpoint?id=${id(code)}", it) }
    }

    /** [upload], with [post] taking the locked copy to its place. */
    internal fun send(ctx: Context, post: (String) -> Boolean): Boolean {
        val code = code(ctx) ?: return false
        val prefs = Prefs(ctx)
        val text = payload(ctx, prefs)
        // The backup place may refuse a large copy: then everything but İzlediklerim goes.
        val all = post(lock(code, text))
        val ok = all || post(lock(code, payload(ctx, prefs, full = false)))
        if (ok) store(ctx).edit().putString("sig", sig(text)).putLong("at", System.currentTimeMillis()).putBoolean("whole", all).apply()
        return ok
    }

    /**
     * On the home screen: a changed list is sent at most once an hour, an unchanged one once a week,
     * which keeps it from being removed after three months. Also, on a fresh install where Android
     * brought the code back, the lists come back by themselves ([bringBack]) before anything is sent.
     */
    fun sync(ctx: Context, restored: () -> Unit = {}) {
        val code = code(ctx) ?: return
        val prefs = Prefs(ctx)
        // The whole copy was made again at every return home, only to learn that nothing is to be sent yet.
        val now = android.os.SystemClock.elapsedRealtime()
        if (prefs.backupChecked && rests(System.currentTimeMillis() - lastAt(ctx), if (lookedAt < 0) Long.MAX_VALUE else now - lookedAt)) return
        Perf.fetch("backup") {
            lookedAt = now
            if (!prefs.backupChecked) {
                // Not brought back yet: asked again at the next return home, and nothing is sent over it.
                if (!bringBack(ctx, code)) return@fetch
                if (store(ctx).getBoolean("back", false)) {
                    store(ctx).edit().remove("back").apply()
                    restored()
                    return@fetch
                }
            }
            val text = payload(ctx, prefs)
            val st = store(ctx)
            val age = System.currentTimeMillis() - st.getLong("at", 0L)
            val changed = st.getString("sig", "") != sig(text)
            if ((changed && age !in 0..SENT_MS) || age > 7 * 86400_000L) upload(ctx)
        }
    }

    /** When [sync] last made the copy to compare it, on the TV's own clock; -1 not in this run. */
    @Volatile private var lookedAt = -1L

    /** Sent within the hour ([sentAgo]), or looked at a little while ago ([lookedAgo]): not looked at now. */
    internal fun rests(sentAgo: Long, lookedAgo: Long): Boolean = sentAgo in 0..SENT_MS || lookedAgo < LOOK_MS

    private const val SENT_MS = 3600_000L
    private const val LOOK_MS = 10 * 60_000L

    /** How bringing a backup back went. */
    enum class Came {
        /** The lists are here. */
        YES,
        /** The place answered: there is no backup under this code. */
        NONE,
        /** Nobody answered (no internet yet, a busy server). */
        OFFLINE,
        /** Something came, but it could not be read. */
        BROKEN
    }

    /**
     * On a fresh install whose code Android brought back: the lists come from the backup, added to what is here. True
     * when that is settled (they came, or there is none), so this TV's own may be sent. It was tried once, whatever
     * came of it: with the Wi-Fi not up yet the empty lists were then sent over the good backup (28 Aralık).
     */
    internal fun bringBack(ctx: Context, code: String, bring: () -> Came = { restore(ctx, code) }): Boolean = synchronized(this) {
        val prefs = Prefs(ctx)
        if (prefs.backupChecked) return true
        val st = store(ctx)
        val came = bring()
        val settled = when (came) {
            Came.YES, Came.NONE -> true
            Came.OFFLINE -> false
            // Cut short on the way perhaps; one that never can be read is no backup to keep.
            Came.BROKEN -> (st.getInt("tries", 0) + 1).also { st.edit().putInt("tries", it).apply() } >= BROKEN_TRIES
        }
        if (settled) {
            st.edit().remove("tries").putBoolean("back", came == Came.YES).apply()
            prefs.backupChecked = true
        }
        settled
    }

    private const val BROKEN_TRIES = 10

    /** What is kept under [code], unlocked; without it, why. */
    private fun fetch(code: String): Pair<Came, String?> {
        val now = fetch(code, id(code))
        val before = oldId(code)
        return if (now.first == Came.NONE && before != null) fetch(code, before) else now
    }

    private fun fetch(code: String, id: String): Pair<Came, String?> {
        val a = Net.answer("$endpoint?id=$id")
        if (a.code == 404) return Came.NONE to null
        val blob = a.text ?: return Came.OFFLINE to null
        return unlock(code, blob)?.let { Came.YES to it } ?: (Came.BROKEN to null)
    }

    /** Brings the lists of [code] to this TV, added to what is here record by record. Off the main thread. */
    fun restore(ctx: Context, code: String): Came {
        val (came, text) = fetch(code)
        if (text == null) return came
        if (!apply(ctx, Prefs(ctx), text)) return Came.BROKEN
        store(ctx).edit().putString("code", code).putString("sig", sig(text)).putLong("at", System.currentTimeMillis()).apply()
        return Came.YES
    }

    /** [restore] by hand (Ayarlar): this TV goes on with that backup. */
    fun restoreNow(ctx: Context, code: String): Came = restore(ctx, code).also { if (it == Came.YES) Prefs(ctx).backupChecked = true }

    /**
     * Another person's TV: only the sources of [code] come (add-ons, repositories, the favourite
     * source); no list, nothing watched, and the code is not kept here, so this TV never writes
     * its own lists over that backup. Off the main thread.
     */
    fun restoreSources(ctx: Context, code: String): Came {
        val (came, text) = fetch(code)
        if (text == null) return came
        return try {
            applySources(ctx, Prefs(ctx), JSONObject(text))
            Came.YES
        } catch (e: Exception) {
            Came.BROKEN
        }
    }

    /** Removes the copy on the site and turns backups off on this TV. Off the main thread. */
    fun delete(ctx: Context): Boolean {
        val code = code(ctx) ?: return true
        // Both places are tried; one with nothing in it is as good as removed.
        val ok = listOfNotNull(id(code), oldId(code)).map { id ->
            Net.postText("$endpoint?id=$id&del=1", "") || Net.answer("$endpoint?id=$id").code == 404
        }.all { it }
        if (ok) store(ctx).edit().clear().apply()
        return ok
    }
}
