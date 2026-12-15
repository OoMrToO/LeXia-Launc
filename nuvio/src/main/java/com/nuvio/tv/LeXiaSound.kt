package com.nuvio.tv

import java.util.Locale

/**
 * Ses ve altyazı paneli (15 Aralık, kullanıcı seçti): each sound of the film with its real format in
 * plain names ("Dolby Digital+ · 5.1"), Türkçe first, and the ones this TV may not play marked. What
 * this TV plays is read once, off the main thread ([warm]): its own decoders, the player's built-in
 * one, and what its HDMI output passes on untouched. Until then nothing is marked.
 *
 * Also the zaman çubuğu's giriş/jenerik marks ([marks]): from the intro and credits times the player
 * already fetches (IntroDB, AniSkip); a film without them shows none.
 */
object LeXiaSound {
    /** "audio/eac3" → "Dolby Digital+", "audio/eac3-joc" → "Dolby Atmos"…; null for one without a known name. */
    fun codecName(codec: String?): String? {
        val c = codec?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        val k = c.substringAfterLast('/')
        return when {
            "joc" in k || "atmos" in k -> "Dolby Atmos"
            k == "eac3" || k == "e-ac3" || k == "ec-3" || k == "ec3" -> "Dolby Digital+"
            k == "ac3" || k == "ac-3" -> "Dolby Digital"
            "truehd" in k || "true-hd" in k || k == "mlp" -> "Dolby TrueHD"
            "dts" in k || k == "dca" -> if ("hd" in k || "ma" in k) "DTS-HD" else "DTS"
            "mp4a" in k || "aac" in k -> "AAC"
            k == "opus" -> "Opus"
            k == "flac" -> "FLAC"
            k == "vorbis" -> "Vorbis"
            k == "mpeg" || "mp3" in k -> "MP3"
            "raw" in k || "pcm" in k -> "PCM"
            k.length <= 8 -> k.uppercase(Locale.ROOT)
            else -> null
        }
    }

    fun channelsName(count: Int?): String? = when (count) {
        null, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count kanal"
    }

    /** The kind that decides whether a TV plays it ("ac3", "eac3", "dts", "truehd"), or "" for one every TV plays. */
    fun kind(codec: String?): String = when (codecName(codec)) {
        "Dolby Digital" -> "ac3"
        "Dolby Digital+", "Dolby Atmos" -> "eac3"
        "Dolby TrueHD" -> "truehd"
        "DTS", "DTS-HD" -> "dts"
        else -> ""
    }

    /** "Dolby Digital+ · 5.1", then "Bu TV'de sesi çıkmayabilir" when this TV is known not to play it. */
    fun detail(codec: String?, channels: Int?, plays: (String) -> Boolean? = ::plays): String? {
        val parts = listOfNotNull(codecName(codec), channelsName(channels)).toMutableList()
        val k = kind(codec)
        if (k.isNotEmpty() && plays(k) == false) parts.add("Bu TV'de sesi çıkmayabilir")
        return parts.joinToString(" · ").ifBlank { null }
    }

    /** True or false once read; null while not known (nothing is marked then). */
    fun plays(kind: String): Boolean? = known?.let { kind in it }

    @Volatile private var known: Set<String>? = null
    @Volatile private var reading = false

    /** Reads, once and off the main thread, what this TV plays. */
    fun warm(context: android.content.Context) {
        if (known != null || reading) return
        reading = true
        val app = context.applicationContext
        Thread {
            known = try { read(app) } catch (_: Throwable) { null }
            reading = false
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private val MIMES = mapOf("ac3" to "audio/ac3", "eac3" to "audio/eac3", "dts" to "audio/vnd.dts", "truehd" to "audio/true-hd")

    private fun read(context: android.content.Context): Set<String> {
        val decoders = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }.flatMap { it.supportedTypes.map { t -> t.lowercase(Locale.ROOT) } }.toSet()
        val ffmpeg: (String) -> Boolean = { mime ->
            try {
                androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() &&
                    androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(mime)
            } catch (_: Throwable) { false }
        }
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val enc = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == android.media.AudioDeviceInfo.TYPE_HDMI || it.type == android.media.AudioDeviceInfo.TYPE_HDMI_ARC || it.type == 29 }
            .flatMap { it.encodings.toList() }.toSet()
        val pass = mapOf(
            "ac3" to listOf(android.media.AudioFormat.ENCODING_AC3),
            "eac3" to listOf(android.media.AudioFormat.ENCODING_E_AC3),
            "dts" to listOf(android.media.AudioFormat.ENCODING_DTS, android.media.AudioFormat.ENCODING_DTS_HD),
            "truehd" to listOf(android.media.AudioFormat.ENCODING_DOLBY_TRUEHD)
        )
        return MIMES.filter { (k, mime) -> mime in decoders || ffmpeg(mime) || pass[k].orEmpty().any { it in enc } }.keys
    }

    /** A giriş (intro, recap) or jenerik (credits) stretch of the bar, as shares of the length. */
    class Mark(val from: Float, val to: Float, val credits: Boolean, val label: String)

    /**
     * The marks for a film [durationMs] long, from the player's intervals ([type]: "intro", "op",
     * "recap", "outro", "ed", "movie-credits", "post-credits"; seconds). Ones outside the film or
     * shorter than a few seconds are left out; nothing is guessed.
     */
    fun marks(intervals: List<Triple<Double, Double, String>>, durationMs: Long): List<Mark> {
        if (durationMs <= 0) return emptyList()
        val len = durationMs / 1000.0
        return intervals.mapNotNull { (start, end, type) ->
            val t = type.lowercase(Locale.ROOT)
            val credits = t == "outro" || t == "ed" || t == "movie-credits" || t == "credits"
            val intro = t == "intro" || t == "op" || t == "recap" || t == "opening"
            if (!credits && !intro) return@mapNotNull null
            val a = start.coerceAtLeast(0.0)
            val b = end.coerceAtMost(len)
            if (b - a < 3.0 || a >= len) return@mapNotNull null
            Mark((a / len).toFloat(), (b / len).toFloat(), credits, when {
                credits -> "Jenerik"
                t == "recap" -> "Özet"
                else -> "Giriş"
            })
        }
    }

    /** The mark the position [ms] stands in, for the bubble while skipping. */
    fun at(marks: List<Mark>, ms: Long, durationMs: Long): Mark? {
        if (durationMs <= 0) return null
        val f = ms.toFloat() / durationMs
        return marks.firstOrNull { f >= it.from && f <= it.to }
    }
}
