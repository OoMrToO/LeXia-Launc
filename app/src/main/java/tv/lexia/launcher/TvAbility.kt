package tv.lexia.launcher

import android.app.Activity
import android.view.Display

/**
 * What this TV can really show, read once: its biggest picture, the HDR kinds its screen takes
 * and the video kinds its own chip decodes. The source list puts the sources the TV cannot show
 * well at the bottom (a Dolby Vision-only copy turns purple and green without Dolby Vision; AV1
 * stutters without its chip); Ayarlar › Hakkında shows it in one line.
 */
internal object TvAbility {
    class Ability(
        val height: Int,
        val hdr10: Boolean,
        val hdr10Plus: Boolean,
        val hlg: Boolean,
        val dolbyVision: Boolean,
        val hevc: Boolean,
        val av1: Boolean,
        /** Sound kinds the TV can play itself (its own or the player's decoder, or sent out as is). */
        val sound: Sound = Sound.UNKNOWN
    ) {
        val anyHdr: Boolean get() = hdr10 || hdr10Plus || hlg || dolbyVision

        /** "4K · HDR10 · HLG · Dolby Vision yok · AV1 yok". */
        val summary: String
            get() = listOfNotNull(
                when {
                    height >= 2000 -> "4K"
                    height >= 1000 -> "Full HD"
                    else -> "HD"
                },
                if (hdr10) "HDR10" else null,
                if (hdr10Plus) "HDR10+" else null,
                if (hlg) "HLG" else null,
                if (!anyHdr) "HDR yok" else null,
                if (dolbyVision) "Dolby Vision" else "Dolby Vision yok",
                if (hevc) null else "HEVC yok",
                if (av1) "AV1" else "AV1 yok"
            ).joinToString("  ·  ") + sound.summary.let { if (it.isEmpty()) "" else "  ·  $it" }
    }

    /**
     * The sound side, as far as Android tells it: which kinds are decoded here (by the TV's own
     * decoders or the player's built-in one), which go out untouched to a sound system over HDMI
     * (passthrough), and whether an HDMI ARC/eARC output is there. Unknown parts stay false: only
     * what Android says is used.
     */
    class Sound(
        val decodes: Set<String>,
        val passthrough: Set<String>,
        /** "HDMI eARC", "HDMI ARC", "HDMI" or "" (the TV's own speakers, or not told). */
        val output: String
    ) {
        /** [kind] ("ac3", "eac3", "dts", "truehd", "atmos") is heard on this TV: decoded here or passed out. */
        fun plays(kind: String): Boolean = kind in decodes || kind in passthrough

        /** "Ses: Dolby Digital+ · DTS · Atmos (HDMI eARC)" style, only what is known. */
        val summary: String
            get() {
                if (this === UNKNOWN) return ""
                val names = listOf("ac3" to "Dolby Digital", "eac3" to "Dolby Digital+", "dts" to "DTS", "truehd" to "TrueHD", "atmos" to "Atmos")
                    .filter { plays(it.first) }.map { it.second }
                val out = if (output.isNotEmpty()) " ($output${if (passthrough.isNotEmpty()) ", dışarı aktarım" else ""})" else ""
                return if (names.isEmpty()) "" else "Ses: " + names.joinToString(", ") + out
            }

        companion object {
            /** Nothing read (an old TV, or a test): nothing is ruled out. */
            val UNKNOWN = Sound(setOf("ac3", "eac3", "dts", "truehd", "atmos"), emptySet(), "")
        }
    }

    @Volatile private var known: Ability? = null

    fun of(activity: Activity): Ability = known ?: read(activity).also { known = it }

    /** What was read already (any page opened once reads it); null before. */
    fun known(): Ability? = known

    private fun read(activity: Activity): Ability {
        @Suppress("DEPRECATION")
        val display = activity.windowManager.defaultDisplay
        val height = try {
            display.supportedModes.maxOfOrNull { it.physicalHeight }
        } catch (_: Exception) {
            null
        } ?: activity.resources.displayMetrics.heightPixels
        val types = try {
            display.hdrCapabilities?.supportedHdrTypes?.toSet().orEmpty()
        } catch (_: Exception) {
            emptySet()
        }
        return Ability(
            height = height,
            hdr10 = Display.HdrCapabilities.HDR_TYPE_HDR10 in types,
            hdr10Plus = HDR_TYPE_HDR10_PLUS in types,
            hlg = Display.HdrCapabilities.HDR_TYPE_HLG in types,
            // The screen takes it and the chip decodes it; otherwise the picture is decoded as plain HEVC.
            dolbyVision = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in types &&
                TrailerDecoders.hasHardwareDecoder("video/dolby-vision"),
            hevc = TrailerDecoders.hasHardwareDecoder("video/hevc"),
            av1 = TrailerDecoders.hasHardwareDecoder("video/av01"),
            sound = try { readSound(activity) } catch (_: Exception) { Sound.UNKNOWN }
        )
    }

    private val SOUND_MIMES = mapOf(
        "ac3" to "audio/ac3", "eac3" to "audio/eac3", "dts" to "audio/vnd.dts", "truehd" to "audio/true-hd", "atmos" to "audio/eac3-joc"
    )

    private fun readSound(activity: Activity): Sound {
        val decoders = try {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }.flatMap { it.supportedTypes.map { t -> t.lowercase() } }.toSet()
        } catch (_: Exception) { emptySet() }
        val ffmpeg: (String) -> Boolean = { mime ->
            try {
                androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() &&
                    androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(mime)
            } catch (_: Throwable) { false }
        }
        val decodes = SOUND_MIMES.filter { (kind, mime) ->
            // Atmos decoded here is heard as its Dolby Digital+ bed: counted only when sent out as is.
            kind != "atmos" && (mime in decoders || ffmpeg(mime))
        }.keys
        val am = activity.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val outs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).toList()
        val hdmi = outs.filter {
            it.type == android.media.AudioDeviceInfo.TYPE_HDMI || it.type == android.media.AudioDeviceInfo.TYPE_HDMI_ARC ||
                it.type == TYPE_HDMI_EARC
        }
        val encodings = hdmi.flatMap { it.encodings.toList() }.toSet()
        val pass = buildSet {
            if (android.media.AudioFormat.ENCODING_AC3 in encodings) add("ac3")
            if (android.media.AudioFormat.ENCODING_E_AC3 in encodings) add("eac3")
            if (android.media.AudioFormat.ENCODING_DTS in encodings || android.media.AudioFormat.ENCODING_DTS_HD in encodings) add("dts")
            if (android.media.AudioFormat.ENCODING_DOLBY_TRUEHD in encodings) add("truehd")
            if (ENCODING_E_AC3_JOC in encodings) add("atmos")
        }
        val output = when {
            hdmi.any { it.type == TYPE_HDMI_EARC } -> "HDMI eARC"
            hdmi.any { it.type == android.media.AudioDeviceInfo.TYPE_HDMI_ARC } -> "HDMI ARC"
            hdmi.isNotEmpty() -> "HDMI"
            else -> ""
        }
        return Sound(decodes, pass, output)
    }

    /** AudioDeviceInfo.TYPE_HDMI_EARC (Android 12) and AudioFormat.ENCODING_E_AC3_JOC (Android 9), by value. */
    private const val TYPE_HDMI_EARC = 29
    private const val ENCODING_E_AC3_JOC = 18

    /** Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS (Android 10), by value so older TVs read it too. */
    private const val HDR_TYPE_HDR10_PLUS = 4
}
