package tv.lexia.launcher

import java.text.Normalizer
import java.util.Locale

/**
 * What a typed sentence asks for, understood on the TV with plain words (no AI): "kısa bir şey",
 * "güldürsün", "heyecanlı ama karanlık olmasın", "dün izlediğim gibi", "görmediğim bir şey",
 * "ne izlesem bilmiyorum". Null when the words are just a title or a name.
 *
 * The same moods are what Sinema Gecesi offers as "Ruh hali" ([MOODS]), so search and the one pick
 * speak one language.
 */
internal class Wish(
    /** What was understood, in plain words, for the line above the results ("kısa · komik"). */
    val said: List<String>,
    val want: Set<String> = emptySet(),
    val avoid: Set<String> = emptySet(),
    val maxMin: Int = 0,
    val minMin: Int = 0,
    /** Like the title played last. */
    val likeLast: Boolean = false,
    /** Hold me: good scores and tense genres. */
    val gripping: Boolean = false,
    /** "Bilmiyorum": LeXia decides. */
    val decide: Boolean = false,
    /** "film" or "dizi" asked for: "movie", "tv"; "" either. */
    val kind: String = "",
    /** "Sonu şaşırtıcı": well-liked mysteries and thrillers first. */
    val twist: Boolean = false,
    /** "Ağır ilerlemeyen", "aksiyonu bol": no slow drama. */
    val brisk: Boolean = false,
    /** "Interstellar tarzında": the title (normalized) the results should be like; found by the caller. */
    val likeTitle: String = ""
) {
    val label: String get() = said.joinToString(" · ")

    companion object {
        private val tr = Locale("tr", "TR")

        /** Sinema Gecesi's moods: name, the sentence the search understands for it. */
        val MOODS = listOf(
            "Rahatlat" to "rahatlatıcı",
            "Heyecan" to "heyecanlı",
            "Duygulandır" to "duygusal",
            "Kafa yaksın" to "kafa yakan",
            "Güldür" to "komik",
            "Sürükleyici" to "sürükleyici"
        )

        private val MARKS = Regex("\\p{Mn}+")
        private val OTHERS = Regex("[^a-z0-9 ]")
        private val SPACES = Regex("\\s+")

        fun norm(s: String): String = Normalizer.normalize(s.lowercase(tr), Normalizer.Form.NFD)
            .replace(MARKS, "").replace('ı', 'i').replace(OTHERS, " ").replace(SPACES, " ").trim()

        private class Rule(val words: List<String>, val said: String, val want: Set<String> = emptySet(), val avoid: Set<String> = emptySet())

        private val RULES = listOf(
            Rule(listOf("komik", "guldur", "komedi", "eglenceli", "gulmek", "kahkaha"), "komik", setOf("Komedi")),
            Rule(listOf("rahatlat", "rahatla", "sakin", "dinlendir", "kafa dinle", "huzur", "keyifli"), "rahatlatıcı",
                setOf("Komedi", "Animasyon", "Aile", "Romantik", "Müzik"), setOf("Korku", "Gerilim", "Savaş", "Suç")),
            Rule(listOf("heyecan", "aksiyon", "macera", "adrenalin", "hareketli"), "heyecanlı", setOf("Aksiyon", "Macera", "Gerilim")),
            Rule(listOf("duygusal", "aglat", "dokunakli", "duygulan", "icimi isit"), "duygusal", setOf("Dram", "Romantik")),
            Rule(listOf("kafa yak", "beyin yak", "zihin", "ters kose", "dusundur", "karmasik"), "kafa yakan", setOf("Bilim-Kurgu", "Gizem", "Gerilim")),
            Rule(listOf("ask ", "romantik", "romantizm"), "romantik", setOf("Romantik")),
            Rule(listOf("korku", "korkut", "urpert"), "korkutucu", setOf("Korku")),
            Rule(listOf("cocuk", "aile", "ailece"), "ailece", setOf("Aile", "Animasyon"), setOf("Korku")),
            Rule(listOf("gizem", "polisiye", "dedektif"), "gizemli", setOf("Gizem", "Suç")),
            Rule(listOf("bilim kurgu", "uzay"), "bilim kurgu", setOf("Bilim-Kurgu")),
            Rule(listOf("savas"), "savaş", setOf("Savaş")),
            Rule(listOf("belgesel"), "belgesel", setOf("Belgesel")),
            Rule(listOf("animasyon", "cizgi"), "animasyon", setOf("Animasyon"))
        )

        /** [q] as a wish, or null when no word of it says a mood, a length or a wish. */
        fun parse(q: String): Wish? {
            val n = " " + norm(q) + " "
            if (n.isBlank()) return null
            val said = ArrayList<String>()
            val want = LinkedHashSet<String>()
            val avoid = HashSet<String>()
            // "karanlık olmasın / değil / olmayan", "ağır olmasın", "korku olmasın": avoided, not wanted.
            val notDark = Regex("(karanlik|agir|kasvetli)\\s+(olmasin|degil|olmayan|olmayacak)").containsMatchIn(n) ||
                n.contains(" hafif ")
            val noHorror = Regex("korku\\w*\\s+(olmasin|degil|olmayan)").containsMatchIn(n)
            for (r in RULES) {
                if (r.said == "korkutucu" && noHorror) continue
                if (r.words.any { w -> n.contains(if (w.endsWith(" ")) " $w" else w) }) {
                    said.add(r.said); want.addAll(r.want); avoid.addAll(r.avoid)
                }
            }
            if (notDark) { said.add("karanlık değil"); avoid.addAll(listOf("Korku", "Savaş", "Suç")) }
            if (noHorror) { avoid.add("Korku"); if (!notDark) said.add("korkusuz") }
            if (!notDark && Regex(" (karanlik|kasvetli) ").containsMatchIn(n)) { said.add("karanlık"); want.addAll(listOf("Gerilim", "Suç", "Gizem")) }
            var maxMin = 0
            var minMin = 0
            if (Regex(" (kisa|az suren|cabuk biten|bir saatlik|kisacik)").containsMatchIn(n)) { said.add("kısa"); maxMin = 100 }
            else if (Regex(" (uzun|epik|destansi)").containsMatchIn(n)) { said.add("uzun"); minMin = 135 }
            val gripping = Regex("(surukleyici|merakli|ekrana bagla|birakamay|kopamay|nefes kes|bagimlilik)").containsMatchIn(n)
            if (gripping) { said.add("sürükleyici"); want.addAll(listOf("Gerilim", "Gizem", "Aksiyon")) }
            val likeLast = Regex("(dun|son|gecen|en son) (izledigim|izledigimiz|baktigim)|(buna|ona) benzer|benzeri").containsMatchIn(n)
            if (likeLast) said.add(0, "son izlediğine benzer")
            val unseen = Regex("(gormedigim|izlemedigim|yeni bir sey|bilmedigim)").containsMatchIn(n)
            if (unseen) said.add("izlemediğin")
            val decide = Regex("(ne izlesem|ne izleyelim|bilmiyorum|kararsiz|sen sec|bir sey oner|bir sey sec|surpriz)").containsMatchIn(n) &&
                !Regex("surpriz son").containsMatchIn(n)
            if (decide && said.isEmpty()) said.add("LeXia seçsin")
            // "Sonu şaşırtıcı", "ters köşe", "sürpriz sonlu": a turn at the end.
            val twist = Regex("(sonu sasirt|sasirtici son|ters kose|surpriz son|sonu tahmin edilemez|sonunu tahmin)").containsMatchIn(n)
            if (twist) { said.add("sonu şaşırtıcı"); want.addAll(listOf("Gizem", "Gerilim")) }
            // "Ağır ilerlemeyen", "temposu yüksek", "aksiyonu bol": moving, not a slow drama.
            val brisk = Regex("(agir ilerlemeyen|agir akmayan|yavas olmayan|yavas ilerlemeyen|sikmayan|temposu yuksek|tempolu|aksiyonu bol|bol aksiyon|hizli giden)").containsMatchIn(n)
            if (brisk) { said.add("tempolu"); want.addAll(listOf("Aksiyon", "Gerilim", "Macera")) }
            // Film or series asked for by name ("bir film", "diziler").
            val series = Regex(" (dizi|diziler|dizisi) ").containsMatchIn(n)
            val film = Regex(" (film|filmler|filmi) ").containsMatchIn(n)
            val kind = if (series && !film) "tv" else if (film && !series) "movie" else ""
            // "Interstellar tarzında", "Breaking Bad gibi", "Matrix'e benzer": like that title.
            val likeTitle = Regex("^\\s*(.+?)\\s+(tarzinda|tarzi|tadinda|ayarinda|gibi|benzeri|e benzer|a benzer|ye benzer|ya benzer|benzer)\\b")
                .find(n)?.groupValues?.get(1)?.trim()
                ?.removePrefix("bana ")?.removePrefix("bir ")?.trim()
                ?.takeIf { t -> t.length >= 2 && !likeLast && !Regex("(izledigim|baktigim|buna|ona|bir sey|seyler|sey)$").containsMatchIn(t) && RULES.none { r -> r.words.any { it.trim() == t } } }
                .orEmpty()
            if (likeTitle.isNotEmpty()) said.add(0, "$likeTitle tarzında")
            if (said.isEmpty() && kind.isNotEmpty() && Regex(" (bu aksam|bu gece|simdi) ").containsMatchIn(n)) said.add(if (kind == "tv") "bu akşam bir dizi" else "bu akşam bir film")
            // "Bu akşam / bu gece" alone is no wish; with nothing else it is a title search.
            if (said.isEmpty()) return null
            want.removeAll(avoid)
            if (kind == "tv") said.add("dizi") else if (kind == "movie" && said.none { "film" in it }) said.add("film")
            return Wish(said.distinct(), want, avoid, maxMin, minMin, likeLast, gripping, decide, kind, twist, brisk, likeTitle)
        }

        /**
         * Titles for [w] out of [pool] (and, for "benzer", [last]'s own similar list): not watched,
         * not turned down, in the asked length; ranked by how well the genres answer, the score, and
         * what LeXia learned ([fit], less when offered lately and not played).
         */
        fun rank(w: Wish, pool: List<Pick>, last: Pick?, skip: Set<String>, like: Pick? = null, fit: (Pick) -> Double): List<Pick> {
            // "X tarzında": X stands where "the last one" would.
            if (like != null) return rank(Wish(w.said, w.want, w.avoid, w.maxMin, w.minMin, true, w.gripping, w.decide, w.kind, w.twist, w.brisk), pool, like, skip, fit = fit)
            val base = (if (w.likeLast && last != null) last.similar + pool else pool)
                .filter { it.poster.isNotBlank() && it.key !in skip && (last == null || it.key != last.key) }
                .distinctBy { it.key }
            val similar = if (w.likeLast && last != null) last.similar.map { it.key }.toSet() else emptySet()
            val lastGenres = if (w.likeLast) last?.genres.orEmpty().toSet() else emptySet()
            fun lengthOk(p: Pick) = (w.maxMin == 0 || (if (p.isSeries) p.runtime in 1..45 else p.runtime in 1..w.maxMin)) &&
                (w.minMin == 0 || (!p.isSeries && p.runtime >= w.minMin))
            val out = base.filter { p ->
                lengthOk(p) && p.genres.none { it in w.avoid } &&
                    (w.kind.isEmpty() || p.kind == w.kind) &&
                    !(w.brisk && p.genres.firstOrNull() == "Dram") &&
                    (w.want.isEmpty() || p.genres.any { it in w.want }) &&
                    (lastGenres.isEmpty() || p.key in similar || p.genres.any { it in lastGenres })
            }
            return out.sortedByDescending { p ->
                val score = (if (p.imdb > 0) p.imdb else 6.5) - 5.0
                val match = if (w.want.isEmpty()) 1.0 else 1.0 + 0.35 * p.genres.count { it in w.want }.coerceAtMost(2)
                val near = if (p.key in similar) 1.6 else 1.0
                val grip = if ((w.gripping || w.twist) && p.imdb >= 7.5) 1.3 else 1.0
                score.coerceAtLeast(0.5) * match * near * grip * fit(p)
            }
        }
    }
}
