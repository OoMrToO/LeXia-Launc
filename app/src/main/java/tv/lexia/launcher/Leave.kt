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

    /** Lets go of [p]; the answer takes all of it back. */
    fun go(prefs: Prefs, store: MediaPlaybackStore, p: Pick): () -> Unit {
        val like = prefs.liked[p.key]
        val was = prefs.disliked[p.key]
        val left = store.isLeft(p.key)
        prefs.disliked = prefs.disliked + (p.key to p.genres)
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
