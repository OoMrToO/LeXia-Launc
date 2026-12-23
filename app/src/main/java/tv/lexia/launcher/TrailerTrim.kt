package tv.lexia.launcher

/**
 * What a page puts around the trailers it carries, left out when they play. Box Office Türkiye opens
 * with its logo and closes with a coloured screen (kullanıcı, 23 Aralık: in a video of 2:41 the film
 * starts at the 2nd second and the coloured screen at 2:20). Measured against the distributors' own
 * videos of the same trailers, it adds the same 22.4 seconds to every one since 2019, 20 to 20.4 of
 * them at the end; its older videos, named another way ("Ayla - Fragman"), differ and play whole.
 * Netflix closes with a "SUBSCRIBE" card, 12.4 seconds before the end in most videos.
 */
internal object TrailerTrim {
    /** In ms: Box Office Türkiye's logo, its coloured screen, the shortest video it is taken off; Netflix's card. */
    const val HEAD = 2_000
    const val TAIL = 20_400
    const val SHORTEST = 33_000
    const val NETFLIX = 12_400

    /** [title] on [channel] stands between Box Office Türkiye's logo and its coloured screen. */
    fun framed(channel: String, title: String): Boolean =
        channel.lowercase(java.util.Locale.ROOT).replace('ü', 'u').filter { it in 'a'..'z' || it in '0'..'9' } == "boxofficeturkiye" &&
            '|' in title && KIND.containsMatchIn(title)

    /** Where the film's own trailer starts, in ms (0: at once). */
    fun start(channel: String, title: String): Long = if (framed(channel, title)) HEAD.toLong() else 0L

    /** Where it ends, in ms; 0: with the video. [endScreen]: where YouTube's own end screen starts (0: none). */
    fun end(channel: String, title: String, lengthMs: Long, endScreen: Long): Long = when {
        framed(channel, title) && lengthMs > SHORTEST -> (lengthMs - TAIL).let { if (endScreen > 0) minOf(it, endScreen) else it }
        endScreen > 0 -> endScreen
        "netflix" in channel.lowercase(java.util.Locale.ROOT) && lengthMs > 60_000L -> lengthMs - NETFLIX
        else -> 0L
    }

    private val KIND = Regex("fragman|teaser|trailer|tan[ıi]t[ıi]m", RegexOption.IGNORE_CASE)

    /**
     * The same for YouTube's embedded player, in its page: [a] the channel, [t] the title, [len] the
     * length in seconds; `from` where the film starts, `to` where it ends (0: with the video),
     * `framed` whether both belong to the page's own frame.
     */
    const val JS = """function lexiaTrim(a,t,len){
              var c=String(a||'').toLowerCase().replace(/ü/g,'u').replace(/[^a-z0-9]/g,'');t=String(t||'');
              if(c==='boxofficeturkiye'&&t.indexOf('|')>=0&&/fragman|teaser|trailer|tan[ıi]t[ıi]m/i.test(t))return {from:$HEAD/1000,to:len>$SHORTEST/1000?len-$TAIL/1000:0,framed:true};
              if(c.indexOf('netflix')>=0&&len>60)return {from:0,to:len-$NETFLIX/1000,framed:false};
              return {from:0,to:0,framed:false};}"""
}
