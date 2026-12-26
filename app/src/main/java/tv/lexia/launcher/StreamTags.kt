package tv.lexia.launcher

import java.util.Locale

/**
 * What a source says about itself, read out of its name, description and file name
 * ("2160p WEB-DL DV HDR10+ DDP5.1 Atmos HEVC 18.4 GB"): the facts behind the badges in the source
 * list, and behind the choice of the source that is played without asking.
 */
internal class StreamTags(
    /** Picture height: 2160, 1080, 720...; 0 when the source does not say. */
    val resolution: Int,
    /** "Dolby Vision", "HDR10+", "HDR", "HLG" or empty. */
    val hdr: String,
    /** "HEVC", "AV1", "H.264" or empty. */
    val codec: String,
    /** "Atmos", "DTS-HD", "Dolby Digital+"... or empty. */
    val audio: String,
    /** "7.1", "5.1", "2.0" or empty. */
    val channels: String,
    /** "REMUX", "BluRay", "WEB-DL", "WEBRip", "HDTV", "DVD", "CAM" or empty. */
    val source: String,
    /** "Dublaj", "Altyazılı" or empty. */
    val turkish: String,
    val threeD: Boolean,
    /** File size in bytes; 0 when unknown. */
    val sizeBytes: Long,
    /** Dolby Vision that also carries HDR10 ("DV HDR10"): a TV without Dolby Vision shows it as HDR10. */
    val hdrFallback: Boolean = false,
    /** A 10-bit picture ("10bit", "Hi10P"). */
    val tenBit: Boolean = false,
    /** Dubbed into another language ("Hindi Dubbed"): neither Türkçe dublaj nor the original sound. */
    val otherDub: Boolean = false
) {
    /** Filmed off a cinema screen. */
    val cinemaCopy: Boolean get() = source == "CAM"

    val resolutionName: String
        get() = when {
            resolution >= 4320 -> "8K"
            resolution >= 2160 -> "4K"
            resolution >= 1440 -> "1440p"
            resolution > 0 -> "${resolution}p"
            else -> ""
        }

    val sizeName: String
        get() = when {
            sizeBytes <= 0L -> ""
            sizeBytes >= GB -> String.format(TR, "%.1f GB", sizeBytes.toDouble() / GB)
            else -> String.format(TR, "%d MB", sizeBytes / MB)
        }

    /** The badges, most telling first. */
    val badges: List<String>
        get() = listOf(
            resolutionName, hdr, turkish, source, codec,
            listOf(audio, channels).filter { it.isNotEmpty() }.joinToString(" "),
            if (threeD) "3D" else "",
            sizeName
        ).filter { it.isNotEmpty() }

    /** What one hears, in a word; [subtitled]: it brings subtitles of its own; [turkishMade]: the film speaks Turkish itself. */
    fun heard(subtitled: Boolean, turkishMade: Boolean = false): String = when {
        turkish == "Dublaj" -> if (turkishMade) "Türkçe" else "Dublaj"
        otherDub -> "Yabancı dublaj"
        turkish == "Altyazılı" || subtitled -> "Altyazılı"
        else -> "Orijinal"
    }

    /** What the player shows of it as its icon badges ("4K", "Dolby Vision", "Atmos 5.1", "TR DUBLAJ"). */
    fun words(turkishMade: Boolean = false): List<String> = listOf(
        resolutionName.takeIf { resolution >= 720 }.orEmpty(),
        hdr,
        if (audio.isEmpty()) "" else listOf(audio, channels).filter { it.isNotEmpty() }.joinToString(" "),
        when (turkish) { "Dublaj" -> if (turkishMade) "" else "TR DUBLAJ"; "Altyazılı" -> "TR ALTYAZI"; else -> "" }
    ).filter { it.isNotEmpty() }

    /**
     * How good a first choice this source is on a screen [screenHeight] pixels tall. A picture
     * larger than the screen is worth a little less than one that fits it exactly: it looks the
     * same and loads slower. [wantDubbed] is true when the viewer's sound language is Turkish.
     */
    fun score(tv: TvAbility.Ability, wantDubbed: Boolean): Int {
        val screenHeight = tv.height
        val screenHdr = tv.anyHdr
        val screen = if (screenHeight >= 2000) 2160 else if (screenHeight >= 1300) 1440 else 1080
        var score = when {
            resolution == 0 -> 600
            resolution <= screen -> resolution
            else -> screen - 80
        }
        if (cinemaCopy) score -= 3000
        if (threeD) score -= 2000
        if (hdr.isNotEmpty()) score += if (screenHdr) 40 else -40
        // What this TV cannot show well goes below every source it can.
        if (troubleOn(tv).isNotEmpty()) score -= 500
        when (turkish) {
            "Dublaj" -> score += if (wantDubbed) 60 else -20
            "Altyazılı" -> score += if (wantDubbed) 0 else 60
        }
        // Someone else's dub comes after the original sound.
        if (otherDub) score -= 60
        score += when (source) {
            "REMUX" -> 12
            "BluRay" -> 10
            "WEB-DL" -> 8
            "WEBRip" -> 4
            else -> 0
        }
        return score + soundFit(tv)
    }

    /**
     * Between copies with the same dub and picture (22 Aralık), 0 to 3: on the TV's own speakers the
     * light, everyday sounds first; the big studio ones (TrueHD, DTS-HD) sound no better there and
     * only make the file heavier. Small enough never to outweigh a better picture. With a sound
     * system on HDMI ARC nothing is preferred.
     */
    internal fun soundFit(tv: TvAbility.Ability): Int = when {
        tv.sound.output.endsWith("ARC") -> 0
        audio == "TrueHD" || audio == "DTS-HD" -> 0
        // On a disc copy Atmos usually rides on TrueHD.
        audio == "Atmos" && (source == "REMUX" || source == "BluRay") -> 0
        audio == "DTS" || audio.isEmpty() -> 1
        else -> 3
    }

    /**
     * The picture class, for the source started without asking: what this TV cannot show well or a
     * cinema copy 0, below 720p 1, 720p (or not told) 2, Full HD and up 3. A site's record only orders
     * sources within one class, so a poor picture never wins just because its site played before.
     */
    fun tier(tv: TvAbility.Ability): Int = when {
        troubleOn(tv).isNotEmpty() || cinemaCopy || threeD -> 0
        resolution in 1..699 -> 1
        resolution == 0 || resolution < 1000 -> 2
        else -> 3
    }

    /**
     * Below the lowest picture wanted ([min] lines; 0 = any): a told resolution under it, or a cinema
     * copy. A source that does not tell its resolution is kept (many good ones do not).
     */
    fun belowMin(min: Int): Boolean = min > 0 && (resolution in 1 until min || cinemaCopy)

    /** Why this source may play badly on this TV ("" when it should play well). */
    fun troubleOn(tv: TvAbility.Ability): String = when {
        hdr == "Dolby Vision" && !hdrFallback && !tv.dolbyVision -> "Bu TV'de renkleri bozuk görünebilir"
        codec == "AV1" && !tv.av1 -> "Bu TV'de takılabilir"
        codec == "HEVC" && !tv.hevc -> "Bu TV'de takılabilir"
        soundKind.isNotEmpty() && !tv.sound.plays(soundKind) -> "Bu TV'de sesi çıkmayabilir"
        else -> ""
    }

    /**
     * The sound kind this TV must handle ("dts", "truehd", "eac3", "ac3"; "" when plain or not told).
     * Atmos rides on Dolby Digital+ or TrueHD: without Atmos the bed still plays.
     */
    val soundKind: String
        get() = when {
            audio.startsWith("DTS") -> "dts"
            audio == "TrueHD" -> "truehd"
            audio == "Dolby Digital+" -> "eac3"
            audio == "Dolby Digital" -> "ac3"
            else -> ""
        }

    companion object {
        private const val MB = 1024L * 1024L
        private const val GB = MB * 1024L
        private val TR = Locale.forLanguageTag("tr-TR")

        private fun word(pattern: String) = Regex("""(?<![a-z0-9])(?:$pattern)(?![a-z0-9])""")

        /** The picture's own lines ("1080p", "1080p60", "1920x800"): they tell more than any name. */
        private val pictures = listOf(
            4320 to word("4320p(?:\\d{2})?|7680 ?[x×] ?\\d{4}"),
            // Not the 4K a 1080p copy was made from ("4K Remastered 1080p").
            2160 to word("2160p(?:\\d{2})?|3840 ?[x×] ?\\d{4}|4k(?![ ._-]?(?:remaster|restor|scan))"),
            1440 to word("1440p(?:\\d{2})?|2560 ?[x×] ?\\d{4}"),
            1080 to word("1080[pi](?:\\d{2})?|1920 ?[x×] ?\\d{3,4}"),
            720 to word("720p(?:\\d{2})?|1280 ?[x×] ?\\d{3}"),
            576 to word("576p"),
            480 to word("480p"),
            360 to word("360p"),
            240 to word("240p"),
            // Names, asked when no lines are told: "1080p UHD BluRay" is a 1080p copy of a UHD disc.
            4320 to word("8k"),
            2160 to word("4k|uhd|ultra[ ._-]?hd"),
            1440 to word("2k"),
            1080 to word("fhd|full[ ._-]?hd"),
            480 to word("sd"),
            // On its own "HD" is the weakest hint, so it is asked last; the "HD" of "DTS HD" and "True HD" is the sound's.
            720 to Regex("""(?<![a-z0-9-])(?<!(?:dts|true)[ ._])hd(?![a-z0-9-])""")
        )
        private val dolbyVision = word("dolby[ ._-]?vision|dovi|dv")
        private val hdr10Plus = Regex("""(?<![a-z0-9])hdr ?10 ?(?:\+|plus|p(?![a-z0-9]))""")
        private val hdr = word("hdr(?:10)?")
        private val hlg = word("hlg")
        private val hevc = word("hevc|[hx] ?\\.?265")
        private val av1 = word("av1")
        private val avc = word("avc|[hx] ?\\.?264")
        private val atmos = Regex("""(?<![a-z0-9])(?:atmos(?![a-z0-9])|ddpa(?![a-z]))""")
        private val trueHd = Regex("""(?<![a-z0-9])true[ ._-]?hd(?![a-z])""")
        private val dtsHd = Regex("""(?<![a-z0-9])dts[ ._:-]?(?:hd|x|ma)(?![a-z0-9])""")
        // The channels may run into the name ("AAC2.0", "DTS5.1").
        private val dts = Regex("""(?<![a-z0-9])dts(?![a-z])""")
        private val ddPlus = Regex("""(?<![a-z0-9])(?:ddp|dd\+|e-?ac-?3|dolby[ ._-]digital[ ._-]?(?:plus|\+))""")
        private val dd = Regex("""(?<![a-z0-9])(?:ac-?3|dd|dolby[ ._-]digital)(?![a-z+])""")
        private val aac = Regex("""(?<![a-z0-9])aac(?![a-z])""")
        // "5.1", but not the "5.1" of "5.1 GB", "5.1 Mbps", "IMDb 5.1" or "5.1/10".
        private val channels = Regex(
            """(?<![0-9])(?:(?<![0-9]\.)|(?<=ac-?3\.))(?<!imdb[ :.]{0,2})([257])\.([01])(?![0-9])(?!\s*(?:[gmk]i?b|/ ?10))"""
        )
        private val remux = word("(?:bd|uhd)?[ ._-]?remux")
        private val bluRay = word("blu[ ._-]?ray(?:[ ._-]?rip)?|bd-?rip|br-?rip|bdmv")
        private val webRip = word("web[ ._-]?rip")
        private val webDl = word("web-?dl|web")
        private val hdtv = word("hdtv(?:[ ._-]?rip)?|pdtv")
        private val dvd = word("dvd-?rip|dvd")
        // "TS" and "TC" only inside a release name ("1080p.TS.x264"), not as the ".ts" of a file name. "Cam" is also
        // Turkish for glass ("Cam Perde"): on its own it counts alone, after a year or a picture, or before one.
        private val cam = Regex(
            """(?<![a-z0-9])(?:(?:hd|hq)[ ._-]?cam(?:-?rip)?|cam-?rip|hd-?t[sc](?:-?rip)?|t[sc]-?rip|telesync|telecine|(?:dvd|bd|web)?-?scr(?:eener)?|""" +
                """(?<!mpeg[ -])t[sc](?=[. _-][a-z0-9])|(?<=(?:(?:19|20)\d\d|\d{3,4}p)[)\]]?[ ._-]{1,3})cam|""" +
                """cam(?=[ ._-]{1,3}(?:\d{3,4}p|[xh]\.?26|rip|dublaj|t[uü]rk[cç]e|alt ?yaz))|(?<=^|\n)cam(?=\s*(?:\n|$)))(?![a-z0-9])"""
        )
        // Not the "3D" of a film's name, which its year follows ("Saw 3D 2010").
        private val threeD = word("3d(?![ ._-]{1,2}\\(?(?:19|20)\\d\\d(?![0-9p]))|hsbs|h-sbs|half-sbs")
        private val tenBit = Regex("""(?<![a-z0-9])(?:10[- ]?bit|hi10p?)(?![a-z0-9])""")
        private val size = Regex("""(\d+(?:[.,]\d+)?)\s*(gb|gib|mb|mib)(?![a-z])(?!\s*/\s*s)""")

        /** Reads the tags out of everything a source says about itself. */
        fun of(vararg texts: String, sizeBytes: Long = 0L): StreamTags {
            val text = texts.joinToString(" \n ")
                .replace('İ', 'i').replace('I', 'i')
                .lowercase(Locale.ROOT)
                .replace("̇", "")
            val resolution = pictures.firstOrNull { it.second.containsMatchIn(text) }?.first ?: 0
            val audioChannels = channels.findAll(text).map { it.value }
                .maxByOrNull { it.substringBefore('.').toInt() }.orEmpty()
            val bytes = if (sizeBytes > 0L) sizeBytes else size.find(text)?.let { m ->
                val amount = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let 0L
                (amount * if (m.groupValues[2].startsWith("g")) GB else MB).toLong()
            } ?: 0L
            val voice = SourceVoice.of(text)
            return StreamTags(
                resolution = resolution,
                hdr = when {
                    dolbyVision.containsMatchIn(text) -> "Dolby Vision"
                    hdr10Plus.containsMatchIn(text) -> "HDR10+"
                    hdr.containsMatchIn(text) -> "HDR"
                    hlg.containsMatchIn(text) -> "HLG"
                    else -> ""
                },
                hdrFallback = dolbyVision.containsMatchIn(text) &&
                    (hdr10Plus.containsMatchIn(text) || hdr.containsMatchIn(text)),
                codec = when {
                    hevc.containsMatchIn(text) -> "HEVC"
                    av1.containsMatchIn(text) -> "AV1"
                    avc.containsMatchIn(text) -> "H.264"
                    else -> ""
                },
                audio = when {
                    atmos.containsMatchIn(text) -> "Atmos"
                    trueHd.containsMatchIn(text) -> "TrueHD"
                    dtsHd.containsMatchIn(text) -> "DTS-HD"
                    dts.containsMatchIn(text) -> "DTS"
                    ddPlus.containsMatchIn(text) -> "Dolby Digital+"
                    dd.containsMatchIn(text) -> "Dolby Digital"
                    aac.containsMatchIn(text) -> "AAC"
                    else -> ""
                },
                channels = audioChannels,
                source = when {
                    cam.containsMatchIn(text) -> "CAM"
                    remux.containsMatchIn(text) -> "REMUX"
                    bluRay.containsMatchIn(text) -> "BluRay"
                    webRip.containsMatchIn(text) -> "WEBRip"
                    webDl.containsMatchIn(text) -> "WEB-DL"
                    hdtv.containsMatchIn(text) -> "HDTV"
                    dvd.containsMatchIn(text) -> "DVD"
                    else -> ""
                },
                turkish = when {
                    voice.dub -> "Dublaj"
                    voice.sub -> "Altyazılı"
                    else -> ""
                },
                threeD = threeD.containsMatchIn(text),
                sizeBytes = bytes,
                tenBit = tenBit.containsMatchIn(text),
                otherDub = voice.otherDub && !voice.dub
            )
        }
    }
}
