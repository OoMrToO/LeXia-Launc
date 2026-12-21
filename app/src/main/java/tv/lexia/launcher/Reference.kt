package tv.lexia.launcher

/**
 * "LeXia Referans": the source that plays at its very best on this TV, in this home. Every part is
 * already known (the TV's screen and sound, [TvAbility]; the site's record here, [SourceMemory]),
 * nothing is fetched or measured for it. A source earns it only when nothing is left to wish for:
 * as sharp as the screen (no 4K squeezed into a Full HD one), the HDR the screen shows when it shows
 * HDR, surround sound the TV plays or passes on, and a site that has opened fast and steadily here.
 */
internal object Reference {
    fun earns(t: StreamTags, tv: TvAbility.Ability?, proven: Boolean, fast: Boolean, shaky: Boolean): Boolean {
        if (tv == null || !proven || !fast || shaky || t.cinemaCopy || t.threeD) return false
        if (t.troubleOn(tv).isNotEmpty()) return false
        val screen = if (tv.height >= 2000) 2160 else 1080
        if (t.resolution < screen || (screen == 1080 && t.resolution >= 2160)) return false
        if (tv.anyHdr && !showsHdr(t, tv)) return false
        if (!tv.anyHdr && t.hdr.isNotEmpty()) return false
        return surround(t)
    }

    /**
     * The found source that earns it, the sharpest first; null when none does. For pages that only
     * hold found sources (Sinema Gecesi, the trailer's end card); reads [memory] only.
     */
    fun bestOf(found: List<MediaStream>, filmTitle: String, tv: TvAbility.Ability?, memory: SourceMemory): MediaStream? =
        found.asSequence().filter { s ->
            val site = MediaSourcePickerActivity.siteName(s, filmTitle)
            earns(s.tags, tv, memory.proven(site), memory.fast(site), memory.unreliable(site))
        }.maxByOrNull { it.tags.resolution }

    /** "4K · DOLBY VISION · ATMOS", what the seal stands on, for one line. */
    fun line(t: StreamTags): String = listOfNotNull(
        t.resolutionName.takeIf { t.resolution >= 1080 },
        t.hdr.takeIf { it.isNotEmpty() }?.uppercase(java.util.Locale.ROOT),
        (t.audio.takeIf { it.isNotEmpty() } ?: t.channels.takeIf { it.isNotEmpty() })?.uppercase(java.util.Locale.ROOT)
    ).joinToString("  ·  ")

    /** The source's HDR as this screen shows it (Dolby Vision through its HDR10 layer counts). */
    private fun showsHdr(t: StreamTags, tv: TvAbility.Ability): Boolean = when (t.hdr) {
        "Dolby Vision" -> tv.dolbyVision || (t.hdrFallback && tv.hdr10)
        "HDR10+" -> tv.hdr10Plus || tv.hdr10
        "HDR" -> tv.hdr10
        "HLG" -> tv.hlg
        else -> false
    }

    /** Surround: 5.1 or more, or a sound kind that is surround by itself. */
    private fun surround(t: StreamTags): Boolean = t.channels != "2.0" && (
        t.channels == "5.1" || t.channels == "7.1" ||
            t.audio in setOf("Atmos", "TrueHD", "DTS-HD", "DTS", "Dolby Digital+", "Dolby Digital"))
}
