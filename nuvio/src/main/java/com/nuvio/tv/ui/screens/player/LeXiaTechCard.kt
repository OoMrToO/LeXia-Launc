package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.LeXiaFonts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/** The information card's switch ("⋯ › Bilgi", and the remote's own information key). */
object LeXiaTech {
    var shown by mutableStateOf(false)
    /** A question of LeXia's own is on the screen ([LeXiaQuestion]). */
    internal var asked by mutableStateOf(false)
}

/**
 * What plays and how it goes: a small glass card at the top left, read every second: the source and its file, the
 * picture (size, codec, HDR, frames a second), the sound, the subtitle, the data rate, how much is ready ahead,
 * frames dropped, and one line saying what is wrong when something is. Opened from "⋯ › Bilgi" or with the remote's
 * information key; the same again, or Geri, closes it. (Two lines and two pages until 25 Aralık, one of them the
 * provider's own.)
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun LeXiaTechCard(viewModel: PlayerViewModel) {
    var lines by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var verdict by remember { mutableStateOf("" to false) }
    val shown = LeXiaTech.shown
    // Under a list or a question it would lie across it (or be cut by it): it steps aside and comes back.
    val under by remember(viewModel) {
        viewModel.uiState.map { it.showAudioOverlay || it.showSubtitleOverlay || it.showSubtitleStylePanel || it.showSourcesPanel || it.showEpisodesPanel || it.showChaptersPanel }.distinctUntilChanged()
    }.collectAsState(false)
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        var lastDropped = -1
        var lastAt = 0L
        while (true) {
            val p = viewModel.exoPlayer
            // The other player (mpv) answers the same questions from its own properties.
            val m = runCatching { if (viewModel.controller.isUsingMpvEngine()) viewModel.controller.mpvView?.mpv else null }.getOrNull()
            val info = runCatching { viewModel.playerMediaInfo() }.getOrDefault(PlayerMediaInfo())
            val v = runCatching { p?.videoFormat }.getOrNull()
            val a = runCatching { p?.audioFormat }.getOrNull()
            val out = ArrayList<Pair<String, String>>()
            val st = viewModel.uiState.value
            val file = runCatching { viewModel.controller.buildStreamInfoData() }.getOrNull()
            lexiaSource(st.currentStreamName ?: file?.addonName)?.let { out.add("Kaynak" to it) }
            listOfNotNull(file?.filename?.takeIf { it.isNotBlank() }, file?.fileSize?.let { size(it) })
                .takeIf { it.isNotEmpty() }?.let { out.add("Dosya" to it.joinToString("  ·  ")) }
            val w = info.videoWidth ?: v?.width ?: 0
            val h = info.videoHeight ?: v?.height ?: 0
            val picture = buildList {
                if (w > 0 && h > 0) add("$w×$h")
                codecName(info.videoCodec ?: v?.sampleMimeType)?.let { add(it) }
                info.hdr.distinct().forEach { add(if (it.equals("DV", true)) "Dolby Vision" else it) }
                info.bitDepth?.takeIf { it > 8 }?.let { add("$it bit") }
                (v?.frameRate?.takeIf { it > 0f } ?: m?.let { runCatching { it.getPropertyDouble("container-fps") }.getOrNull()?.toFloat() }?.takeIf { it > 0f })?.let { add(String.format(Locale.US, if (it % 1f == 0f) "%.0f fps" else "%.3f fps", it).replace(".", ",")) }
            }
            if (picture.isNotEmpty()) out.add("Görüntü" to picture.joinToString("  ·  "))
            val sound = lexiaQuality(info).filterNot { it == "4K" || it.endsWith("p") || it in info.hdr || it == "Dolby Vision" }
                .ifEmpty { listOfNotNull(codecName(info.audioCodec ?: a?.sampleMimeType)) }
            val lang = a?.language?.let { runCatching { Locale(it).getDisplayLanguage(Locale("tr", "TR")) }.getOrNull() }
                ?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
            if (sound.isNotEmpty() || lang != null) out.add("Ses" to (sound + listOfNotNull(lang)).joinToString("  ·  "))
            val own = st.subtitleTracks.firstOrNull { it.isSelected }
            val added = st.selectedAddonSubtitle
            out.add("Altyazı" to when {
                added != null -> "${lexiaLanguage(added.lang) ?: added.lang}  ·  Ek altyazı"
                own != null -> (lexiaLanguage(own.language) ?: own.name) + (if (own.isForced) "  ·  Zorunlu" else "") + "  ·  Filmin içinde"
                else -> "Kapalı"
            })
            // The data rate: as the stream gives it, else the file's own size over its length.
            val now = System.currentTimeMillis()
            val said = (v?.bitrate ?: -1).takeIf { it > 0 }?.plus((a?.bitrate ?: 0).coerceAtLeast(0))
                ?: m?.let { mm ->
                    val vb = runCatching { mm.getPropertyDouble("video-bitrate") }.getOrNull() ?: 0.0
                    val ab = runCatching { mm.getPropertyDouble("audio-bitrate") }.getOrNull() ?: 0.0
                    (vb + ab).toInt().takeIf { it > 0 }
                }
                ?: file?.fileBitrate?.takeIf { it > 0 }
            if (said != null) out.add("Bit hızı" to mbps(said.toLong()))
            val ahead = p?.let { (it.bufferedPosition - it.currentPosition).coerceAtLeast(0L) }
                ?: m?.let { mm -> runCatching { mm.getPropertyDouble("demuxer-cache-duration") }.getOrNull()?.let { (it * 1000).toLong().coerceAtLeast(0L) } }
                ?: -1L
            if (ahead >= 0) out.add("Hazır" to "${ahead / 1000} sn ileri yüklü")
            val dropped = runCatching { p?.videoDecoderCounters?.droppedBufferCount }.getOrNull()
                ?: m?.let { mm -> runCatching { (mm.getPropertyInt("frame-drop-count") ?: 0) + (mm.getPropertyInt("decoder-frame-drop-count") ?: 0) }.getOrNull() }
                ?: 0
            out.add("Atlanan kare" to if (dropped == 0) "Yok" else "$dropped")
            // What the "Görüntü" fit really did (TV, 13 Aralık: none of the fits showed).
            LeXiaPictureFit.status.takeIf { it.isNotEmpty() }?.let { out.add("Sığdırma" to it) }
            val newlyDropped = if (lastDropped >= 0) dropped - lastDropped else 0
            if (lastDropped < 0 || now - lastAt > 10_000L) {
                lastDropped = dropped
                lastAt = now
            }
            val mpvWaiting = m?.let { mm -> runCatching { mm.getPropertyBoolean("paused-for-cache") }.getOrNull() } == true
            val playing = p?.isPlaying == true ||
                (m != null && !mpvWaiting && runCatching { m.getPropertyBoolean("pause") }.getOrNull() == false)
            verdict = when {
                p == null && m == null -> "Bu oynatıcıda ayrıntı az" to false
                p?.playbackState == androidx.media3.common.Player.STATE_BUFFERING || mpvWaiting -> "Yükleniyor: internet ya da kaynak yavaş" to true
                playing && ahead in 0 until 4_000 -> "İnternet yetişmiyor: çok az ileri yüklü" to true
                newlyDropped > 8 -> "TV zorlanıyor: kareler atlanıyor" to true
                playing -> "Akıcı oynuyor" to false
                else -> "" to false
            }
            lines = out
            delay(1_000)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        AnimatedVisibility(shown && !under && !LeXiaTech.asked && lines.isNotEmpty(), enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
            Column(
                Modifier.padding(start = 48.dp, top = 40.dp).width(430.dp).lexiaPanel(20).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "BİLGİ",
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Color.White.copy(alpha = 0.55f))
                )
                lines.forEach { (k, v) ->
                    Row {
                        Text(
                            k,
                            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, color = Color.White.copy(alpha = 0.5f)),
                            modifier = Modifier.width(108.dp)
                        )
                        Text(
                            v,
                            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, fontFeatureSettings = "tnum"),
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
                if (verdict.first.isNotEmpty()) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (verdict.second) Color(0xFFFF9F0A) else Color(0xFF30D158)))
                    Text(
                        verdict.first,
                        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

/** "1,4 GB", "870 MB". */
private fun size(bytes: Long): String? = when {
    bytes <= 0 -> null
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble()).replace(".", ",")
    bytes >= 100L shl 20 -> "${bytes shr 20} MB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble()).replace(".", ",")
}

private fun mbps(bits: Long): String = if (bits >= 1_000_000) String.format(Locale.US, "%.1f Mb/sn", bits / 1_000_000f).replace(".", ",")
    else "${bits / 1000} kb/sn"

/** "video/hevc" → "HEVC", "audio/eac3" → "E-AC3"… */
private fun codecName(mime: String?): String? {
    val m = mime?.lowercase(Locale.ROOT)?.substringAfter('/')?.trim().orEmpty()
    if (m.isEmpty()) return null
    return when {
        "hevc" in m || "h265" in m -> "HEVC"
        "avc" in m || "h264" in m -> "H.264"
        "av01" in m || m == "av1" -> "AV1"
        "vp9" in m -> "VP9"
        "eac3" in m || "e-ac-3" in m -> "E-AC3"
        "ac3" in m || "ac-3" in m -> "AC3"
        "mp4a" in m || "aac" in m -> "AAC"
        "true-hd" in m || "truehd" in m -> "TrueHD"
        "dts" in m -> "DTS"
        "opus" in m -> "Opus"
        else -> m.uppercase(Locale.ROOT)
    }
}
