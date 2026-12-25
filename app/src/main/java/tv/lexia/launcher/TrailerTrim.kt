package tv.lexia.launcher

/**
 * What a page puts around the trailers it carries, left out when they play. Box Office Türkiye opens
 * with its logo and closes with a coloured screen (kullanıcı, 23 Aralık: in a video of 2:41 the film
 * starts at the 2nd second and the coloured screen at 2:20). Measured against the distributors' own
 * videos of the same trailers, it adds the same 22.4 seconds to every one since 2019, 20 to 20.4 of
 * them at the end; its older videos, named another way ("Ayla - Fragman"), differ and play whole.
 *
 * The others (kullanıcı, 24 Aralık: "bazı fragmanlar erken kapanıyor, sonunu göremiyorum"): the last
 * seconds of 1251 trailers were looked at. Some pages put a card of their own there ("SUBSCRIBE",
 * "Abone Ol"), just where YouTube's end screen starts; on most the film itself runs on under the end
 * screen, its name and date with it. So a trailer is cut only on a page known for its card ([CARDS]),
 * and only where YouTube says it starts; every other one plays to its last frame.
 */
internal object TrailerTrim {
    /** In ms: Box Office Türkiye's logo, its coloured screen, the shortest video it is taken off. */
    const val HEAD = 2_000
    const val TAIL = 20_400
    const val SHORTEST = 33_000

    /**
     * Pages whose own card comes up where the end screen starts, by their [plain] names; `*`: every page
     * whose name starts so. `>15`: only when 15 seconds or more are left there (a short one stands over the
     * show's own title).
     */
    const val CARDS = "netflix* africaonnetflix appletv* primevideo* amazonprimevideo* hbomax* hbo focusfeatures* crunchyroll* " +
        "vvsfilms* lionsgatemovies shudder amc tabiiresmi besiktaskulturmerkezi* ozenfilm magnoliapictures* hallmark* " +
        "thewalkingdead hulu* viusingapore dubbeduk rottentomatoes* imax peccadillopictures miramax nationalgeographic " +
        "altitudefilms bleeckerstreet independentfilmcompany universaldocumentaries mubi* bbc peacock atv>15 showtv>15 cbs>8"

    /** Pages whose card comes before the end screen, always as long (ms). */
    const val TAILS = "now:15000 kanal7:9800"

    private val cards = CARDS.split(' ').map { it.substringBefore('>') to (it.substringAfter('>', "0").toLong() * 1000) }
    private val tails = TAILS.split(' ').associate { it.substringBefore(':') to it.substringAfter(':').toLong() }

    /** [channel] as in the lists above: only its letters and digits, small, without Turkish marks. */
    private fun plain(channel: String): String = channel.lowercase(java.util.Locale.ROOT)
        .replace('ü', 'u').replace('ö', 'o').replace('ş', 's').replace('ı', 'i').replace('ç', 'c').replace('ğ', 'g')
        .filter { it in 'a'..'z' || it in '0'..'9' }

    /** [title] on [channel] stands between Box Office Türkiye's logo and its coloured screen. */
    fun framed(channel: String, title: String): Boolean =
        plain(channel) == "boxofficeturkiye" && '|' in title && KIND.containsMatchIn(title)

    /** Where the film's own trailer starts, in ms (0: at once). */
    fun start(channel: String, title: String): Long = if (framed(channel, title)) HEAD.toLong() else 0L

    /** Where it ends, in ms; 0: with the video. [endScreen]: where YouTube's own end screen starts (0: none, or not known). */
    fun end(channel: String, title: String, lengthMs: Long, endScreen: Long): Long {
        val screen = if (endScreen in 1 until lengthMs) endScreen else 0L
        val page = plain(channel)
        val tail = if (framed(channel, title)) TAIL.toLong() else tails[page]
        if (tail != null) {
            if (lengthMs <= SHORTEST) return 0L
            return (lengthMs - tail).let { if (screen > 0) minOf(it, screen) else it }
        }
        if (screen == 0L) return 0L
        val card = cards.any { (name, least) ->
            (if (name.endsWith('*')) page.startsWith(name.dropLast(1)) else page == name) && lengthMs - screen >= least
        }
        return if (card) screen else 0L
    }

    private val KIND = Regex("fragman|teaser|trailer|tan[ıi]t[ıi]m", RegexOption.IGNORE_CASE)

    /**
     * The same for YouTube's embedded player, in its page: [a] the channel, [t] the title, [len] the
     * length and [es] the end screen's start in seconds; `from` where the film starts, `to` where it
     * ends (0: with the video).
     */
    const val JS = """function lexiaTrim(a,t,len,es){
              var c=String(a||'').toLowerCase().replace(/ü/g,'u').replace(/ö/g,'o').replace(/ş/g,'s').replace(/ı/g,'i').replace(/ç/g,'c').replace(/ğ/g,'g').replace(/[^a-z0-9]/g,'');t=String(t||'');
              es=es>0&&es<len?es:0;
              var framed=c==='boxofficeturkiye'&&t.indexOf('|')>=0&&/fragman|teaser|trailer|tan[ıi]t[ıi]m/i.test(t);
              var tail=framed?$TAIL:0,l='$TAILS'.split(' '),i,p;for(i=0;i<l.length;i++){p=l[i].split(':');if(p[0]===c)tail=+p[1];}
              if(tail){var to=len>$SHORTEST/1000?len-tail/1000:0;return {from:framed?$HEAD/1000:0,to:to&&es?Math.min(to,es):to};}
              if(es)for(l='$CARDS'.split(' '),i=0;i<l.length;i++){p=l[i].split('>');var n=p[0],all=n.slice(-1)==='*';
                if((all?c.indexOf(n.slice(0,-1))===0:c===n)&&len-es>=(+p[1]||0))return {from:0,to:es};}
              return {from:0,to:0};}"""
}
