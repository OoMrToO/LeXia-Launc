package tv.lexia.launcher

/**
 * "Beğenmedim, bırak" (kullanıcı, 27 Aralık: "izlerken sıkıldım, sevmedim, yarım bırakıp atmak istiyorum"): out of "Yarım
 * kalanlar", never suggested again and its like less ([Prefs.disliked]). Where it was left stays; watched again, it is back.
 */
internal object Leave {
    const val LABEL = "Beğenmedim, bırak"

    /** A page that shows what was let go of: draws it as it is now. */
    interface Page { fun leftChanged(p: Pick) }

    fun line(p: Pick) = "“${p.title}” bırakıldı, benzerlerini daha az öneririm"

    /** Never suggested again; its name is kept for Ayarlar's list ([Prefs.dislikedNames]). */
    fun not(prefs: Prefs, p: Pick) {
        prefs.dislikedNames = prefs.dislikedNames + (p.key to p.title)
        prefs.disliked = prefs.disliked + (p.key to p.genres)
    }

    /**
     * Ayarlar › "Beğenmediklerin": every title not liked, the last one first, its key and its name. One from before names were
     * kept is looked for among what is known here, then asked of the film catalogue. Off the main thread.
     */
    fun all(ctx: android.content.Context, ask: (kind: String, id: Int) -> String? = TmdbDiscover::name): List<Pair<String, String>> {
        val prefs = Prefs(ctx)
        val not = prefs.disliked
        val names = HashMap(prefs.dislikedNames.filterKeys { it in not })
        val before = names.size
        if (not.keys.any { it !in names })
            for (p in WatchHistory(ctx).entries().map { it.pick } + prefs.watchlist + prefs.recent + SearchActivity.pool)
                if (p.key in not && p.title.isNotBlank()) names.putIfAbsent(p.key, p.title)
        for (k in not.keys) if (k !in names) {
            // A title without a picture is kept under its own name.
            if (!k.startsWith("/")) names[k] = k
            else TitleIds.numberOf(k)?.let { (kind, id) -> try { ask(kind, id) } catch (_: Exception) { null } }?.let { names[k] = it }
        }
        if (names.size != before) prefs.dislikedNames = names
        return not.entries.reversed().map { (k, g) ->
            k to (names[k] ?: ("Adı bulunamadı" + if (g.isEmpty()) "" else "  ·  " + g.take(2).joinToString(", ")))
        }
    }

    /** One of [all] may be suggested again; a film let go of waits half way again (a series has its own button for that). */
    fun again(prefs: Prefs, store: MediaPlaybackStore, key: String) {
        prefs.disliked = prefs.disliked - key
        prefs.dislikedNames = prefs.dislikedNames - key
        if (TitleIds.numberOf(key)?.first != "tv") store.takeUp(key)
    }

    /** Lets go of [p]; the answer takes all of it back. */
    fun go(prefs: Prefs, store: MediaPlaybackStore, p: Pick): () -> Unit {
        val like = prefs.liked[p.key]
        val was = prefs.disliked[p.key]
        val left = store.isLeft(p.key)
        not(prefs, p)
        if (like != null) prefs.liked = prefs.liked - p.key
        store.letGo(p.key)
        return {
            if (was == null) prefs.disliked = prefs.disliked - p.key
            if (like != null) prefs.liked = prefs.liked + (p.key to like)
            if (!left) store.takeUp(p.key)
        }
    }

    /** The film's page, "Bıraktın" pressed: followed and suggested as before. */
    fun back(prefs: Prefs, store: MediaPlaybackStore, p: Pick) {
        prefs.disliked = prefs.disliked - p.key
        store.takeUp(p.key)
    }
}
