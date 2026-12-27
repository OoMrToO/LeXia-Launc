package tv.lexia.launcher

import java.util.Locale

/**
 * "Senin için": titles chosen from what the owner finished and liked, not from what is popular.
 * Each comes with its reason in plain words, only as sure as LeXia is: a director or actor
 * behind two titles the owner enjoyed, a title like one they liked, a genre they keep choosing.
 * A title with no such reason is not offered here. No paid service: all of it is counted here.
 */
internal object ForYou {
    private val tr = Locale("tr", "TR")

    /** Someone behind two or more titles the owner enjoyed. [directing]: behind the camera (a series' creator too). */
    class Person(val name: String, val directing: Boolean, val titles: Int)

    /** A title offered, with its reason: [short] under the poster, [long] on the screen above. */
    class Offer(val pick: Pick, val short: String, val long: String, val kind: String = "")

    /** The first of [favorites] who made [p] or plays in it; null when none did. */
    fun behind(p: Pick, favorites: List<Person>): Person? = favorites.firstOrNull { f ->
        if (f.directing) directors(p).any { it.equals(f.name, true) } else p.cast.take(6).any { it.name.equals(f.name, true) }
    }

    /** "Anthony Russo, Joe Russo" are two people. */
    private fun directors(p: Pick) = p.director.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * People behind two or more titles in [enjoyed] (finished or liked); a title in [disliked]
     * counts against them. A director weighs twice an actor; only the first four actors count.
     */
    fun favorites(enjoyed: List<Pick>, disliked: List<Pick>, max: Int = 6): List<Person> {
        val score = HashMap<Pair<String, Boolean>, Double>()
        val count = HashMap<Pair<String, Boolean>, Int>()
        fun add(p: Pick, sign: Double) {
            val names = LinkedHashMap<Pair<String, Boolean>, Double>()
            directors(p).forEach { names[it to true] = 2.0 }
            p.cast.take(4).forEach { c -> c.name.trim().takeIf { it.isNotEmpty() }?.let { names.putIfAbsent(it to false, 1.0) } }
            for ((k, w) in names) {
                score[k] = (score[k] ?: 0.0) + sign * w
                if (sign > 0) count[k] = (count[k] ?: 0) + 1
            }
        }
        enjoyed.distinctBy { it.key }.forEach { add(it, 1.0) }
        disliked.distinctBy { it.key }.forEach { add(it, -1.0) }
        return score.entries
            .filter { (k, v) -> (count[k] ?: 0) >= 2 && v >= 2.0 }
            .sortedWith(compareByDescending<Map.Entry<Pair<String, Boolean>, Double>> { it.value }.thenBy { it.key.first })
            .take(max)
            .map { Person(it.key.first, it.key.second, count[it.key] ?: 0) }
    }

    /**
     * The row: titles from [pool], from the "similar" lists of [loved] (liked) and [finished]
     * titles, and from [works] (what the favourite people made), not in [skip], each with a reason.
     * Ordered by how well they fit ([fit]), the people and titles behind them, their score
     * ([rating], 0 unknown) and how often they were offered already ([fatigue]); at most three of
     * one genre, three from one person and three like one title, so the row is not one thing [max] times.
     */
    fun rank(
        pool: List<Pick>,
        profile: Taste.Profile,
        favorites: List<Person>,
        loved: List<Pick>,
        finished: List<Pick>,
        works: Map<String, List<Pick>>,
        skip: Set<String>,
        fit: (Pick) -> Double = { profile.fit(it) },
        rating: (Pick) -> Double = { it.imdb },
        fatigue: (String) -> Double = { 1.0 },
        rising: List<String> = emptyList(),
        /** How well each kind of reason did ([ReasonCard]). */
        reasonWeight: (String) -> Double = { 1.0 },
        max: Int = 16
    ): List<Offer> {
        val likeOf = HashMap<String, Pair<Pick, Boolean>>()
        for (p in loved) for (s in p.similar) likeOf.putIfAbsent(s.key, p to true)
        for (p in finished) for (s in p.similar) likeOf.putIfAbsent(s.key, p to false)
        val byPerson = HashMap<String, Person>()
        for (f in favorites) for (p in works[f.name].orEmpty()) byPerson.putIfAbsent(p.key, f)
        val all = (pool + loved.flatMap { it.similar } + finished.flatMap { it.similar } + favorites.flatMap { works[it.name].orEmpty() })
            .filter { it.poster.isNotEmpty() && it.key !in skip }
            .distinctBy { it.key }
        val scored = all.mapNotNull { p ->
            val person = byPerson[p.key] ?: behind(p, favorites)
            val like = likeOf[p.key]
            val genre = p.genres.firstOrNull { profile.level(it) == Taste.Level.STRONG || profile.level(it) == Taste.Level.WEAK }
            val lately = p.genres.firstOrNull { it in rising || profile.level(it) == Taste.Level.TEMPORARY }
            val tag = profile.likedTag(p)
            if (p.genres.any { it in profile.disliked } && person == null && like == null) return@mapNotNull null
            val (short, long) = reason(p, person, like, genre, lately, tag) ?: return@mapNotNull null
            var s = fit(p)
            if (person != null) s *= if (person.directing) 1.5 else 1.3
            if (like != null) s *= if (like.second) 1.45 else 1.25
            val r = rating(p)
            s *= if (r <= 0) 0.9 else (0.7 + 0.08 * (r - 5)).coerceIn(0.6, 1.25)
            s *= fatigue(p.key)
            val kind = kindOf(person, like, tag, genre)
            s *= reasonWeight(kind)
            Scored(Offer(p, short, long, kind), s, person?.name, like?.first?.key)
        }.sortedByDescending { it.score }
        val out = ArrayList<Offer>()
        val perGenre = HashMap<String, Int>()
        val perPerson = HashMap<String, Int>()
        val perLike = HashMap<String, Int>()
        for ((offer, _, person, likeKey) in scored) {
            if (out.size >= max) break
            val g = offer.pick.genres.firstOrNull().orEmpty()
            if (g.isNotEmpty() && (perGenre[g] ?: 0) >= 3) continue
            if (person != null && (perPerson[person] ?: 0) >= 3) continue
            // Not ten titles "like Interstellar": at most three from one liked title.
            if (likeKey != null && person == null && (perLike[likeKey] ?: 0) >= 3) continue
            if (g.isNotEmpty()) perGenre[g] = (perGenre[g] ?: 0) + 1
            if (person != null) perPerson[person] = (perPerson[person] ?: 0) + 1
            if (likeKey != null && person == null) perLike[likeKey] = (perLike[likeKey] ?: 0) + 1
            out.add(offer)
        }
        return out
    }

    private data class Scored(val offer: Offer, val score: Double, val person: String?, val likeKey: String?)

    /** "bilim kurgu", "aksiyon ve macera": a genre as it reads in a sentence. */
    internal fun said(genre: String): String = genre.replace(" & ", " ve ").replace('-', ' ').lowercase(tr)

    /** Which reason [reason] gives, in one word (its order is [reason]'s). */
    private fun kindOf(person: Person?, like: Pair<Pick, Boolean>?, tag: String?, genre: String?): String = when {
        person != null -> if (person.directing) "director" else "actor"
        like != null -> if (like.second) "liked" else "like"
        tag != null -> tag.take(1)
        genre != null -> "genre"
        else -> "lately"
    }

    /** The reason, short and long; null when there is none worth saying. */
    internal fun reason(
        p: Pick, person: Person?, like: Pair<Pick, Boolean>?, genre: String?, lately: String?, tag: String? = null
    ): Pair<String, String>? {
        val kinds = if (p.isSeries) "dizilerine" else "filmlerine"
        return when {
            person != null && person.directing -> "${person.name} imzalı" to
                "${person.name} imzalı. Onun ${person.titles} yapımını sonuna kadar izledin ya da beğendin."
            person != null -> "${person.name} oynuyor" to
                "Sevdiğin oyunculardan ${person.name} oynuyor; onun ${person.titles} yapımını beğendin."
            like != null && like.second -> "Beğendiğin ${like.first.title} gibi" to
                "Beğendiğin bir ${if (like.first.isSeries) "diziye" else "filme"} benziyor: ${like.first.title}."
            like != null -> "${like.first.title} gibi" to
                "${if (like.first.isSeries) "Severek izlediğin bir diziye" else "Sonuna kadar izlediğin bir filme"} benziyor: ${like.first.title}."
            tag != null && tag.startsWith("k:") -> "Sevdiğin konu: ${tag.substring(2)}" to
                "Sonuna kadar izlediklerinde sık geçen bir konu: ${tag.substring(2)}."
            tag != null && tag.startsWith("u:") -> Lands.name(tag).let {
                "Sevdiğin: $it yapımı" to "${it.replaceFirstChar { c -> c.titlecase(tr) }} yapımlarını seviyorsun; bu da onlardan."
            }
            tag != null -> "Sevdiğin hava: ${tag.substring(2)}" to
                "Sonuna kadar izlediklerin çoğunlukla böyle: ${tag.substring(2)}."
            genre != null -> "Sevdiğin tür: ${said(genre)}" to "Sevdiğin ${said(genre)} $kinds benziyor."
            lately != null -> "Son ilgin: ${said(lately)}" to "Son günlerde ${said(lately)} türüne ilgin var."
            else -> null
        }
    }
}
