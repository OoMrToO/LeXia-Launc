package tv.lexia.launcher

/**
 * What a page puts around the trailers it carries, left out when they play. Box Office Türkiye opens
 * with its logo and closes with a coloured screen (kullanıcı, 23 Aralık: in a video of 2:41 the film
 * starts at the 2nd second and the coloured screen at 2:20). Measured against the distributors' own
 * videos of the same trailers, it adds the same 22 seconds to every one since 2019; its older videos,
 * named another way ("Ayla - Fragman"), differ and play whole. Netflix closes with a "SUBSCRIBE" card.
 */
internal object TrailerTrim {
    /** Seconds: Box Office Türkiye's logo, its coloured screen, the shortest video it is taken off; Netflix's card. */
    const val HEAD = 2
    const val TAIL = 21
    const val SHORTEST = 33
    const val NETFLIX = 13

    /** [title] on [channel] stands between Box Office Türkiye's logo and its coloured screen. */
    fun framed(channel: String, title: String): Boolean =
        channel.lowercase(java.util.Locale.ROOT).replace('ü', 'u').filter { it in 'a'..'z' || it in '0'..'9' } == "boxofficeturkiye" &&
            '|' in title && KIND.containsMatchIn(title)

    /** Where the film's own trailer starts, in ms (0: at once). */
    fun start(channel: String, title: String): Long = if (framed(channel, title)) HEAD * 1000L else 0L

    /** Where it ends, in ms; 0: with the video. [endScreen]: where YouTube's own end screen starts (0: none). */
    fun end(channel: String, title: String, lengthMs: Long, endScreen: Long): Long = when {
        framed(channel, title) && lengthMs > SHORTEST * 1000L -> (lengthMs - TAIL * 1000L).let { if (endScreen > 0) minOf(it, endScreen) else it }
        endScreen > 0 -> endScreen
        "netflix" in channel.lowercase(java.util.Locale.ROOT) && lengthMs > 60_000L -> lengthMs - NETFLIX * 1000L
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
              if(c==='boxofficeturkiye'&&t.indexOf('|')>=0&&/fragman|teaser|trailer|tan[ıi]t[ıi]m/i.test(t))return {from:$HEAD,to:len>$SHORTEST?len-$TAIL:0,framed:true};
              if(c.indexOf('netflix')>=0&&len>60)return {from:0,to:len-$NETFLIX,framed:false};
              return {from:0,to:0,framed:false};}"""
}
