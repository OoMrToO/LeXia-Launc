package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.LeXiaFonts

/**
 * The player's quality as LeXia's icon badges ("4K UHD", "DOLBY VISION", "ATMOS 5.1", "TR ALTYAZI"),
 * each in its own colour, as on LeXia's source page (QualityBadges there; 17 Aralık).
 */
private class LeXiaBadgeLook(val icon: String, val word: String, val small: String, val color: Color)

private val Gold = Color(0xFFF5CF5A)
private val Violet = Color(0xFFC9A8FF)
private val Sun = Color(0xFFFFE27A)
private val Orange = Color(0xFFFFA25C)
private val Plain = Color(0xFFE9ECF2)

/** The same colours, dark, for a chosen (white) row. */
private val OnWhite = mapOf(
    Gold to Color(0xFF9A6A00), Violet to Color(0xFF6A3FC0), Sun to Color(0xFFA27100),
    Orange to Color(0xFFB2500C), Plain to Color(0xFF2A2E38)
)

/** The icons, drawn on a 24 grid: "s:" stroked, "f:" filled (the same drawings as LeXia's ic_q_*). */
private val Icons = mapOf(
    "screen" to listOf("s:M4.5,4H19.5A2,2 0,0 1,21.5 6V15A2,2 0,0 1,19.5 17H4.5A2,2 0,0 1,2.5 15V6A2,2 0,0 1,4.5 4ZM8,21H16M12,17V21"),
    "sun" to listOf(
        "f:M12,7a5,5 0,1 1,0 10a5,5 0,1 1,0 -10z",
        "s:M12,1.5V4.5M12,19.5V22.5M1.5,12H4.5M19.5,12H22.5M4.6,4.6L6.7,6.7M17.3,17.3L19.4,19.4M4.6,19.4L6.7,17.3M17.3,6.7L19.4,4.6"
    ),
    "dv" to listOf("f:M2,5H7A7,7 0,0 1,7 19H2ZM22,5H17A7,7 0,0 0,17 19H22Z"),
    "wave" to listOf("s:M3,10V14M7,7V17M11,4V20M15,8V16M19,10V14"),
    "talk" to listOf("s:M4,5H20V16H10L5,20V16H4Z")
)

// Made once: the badges are drawn again with the player's controls, often.
private val HEIGHT = Regex("""\d+p""")
private val CHANNELS = Regex("""(\d\.\d)$""")
private val CHANNELS_TAIL = Regex("""(?i)\s*(\d\.\d|stereo|mono)$""")

/** What a quality word of [lexiaQuality] (or a subtitle language) is as a badge. */
private fun lookOf(label: String, subtitle: Boolean): LeXiaBadgeLook {
    if (subtitle) return LeXiaBadgeLook("talk", if (label == "TÜRKÇE") "TR" else label, "ALTYAZI", Plain)
    // "TR DUBLAJ", "TR ALTYAZI" from LeXia's source page.
    if (label.startsWith("TR ")) return LeXiaBadgeLook("talk", "TR", label.substringAfter(' '), Plain)
    val l = label.lowercase()
    return when {
        l == "4k" -> LeXiaBadgeLook("screen", "4K", "UHD", Gold)
        l == "1080p" -> LeXiaBadgeLook("screen", "1080p", "FULL HD", Violet)
        l == "720p" -> LeXiaBadgeLook("screen", "720p", "HD", Plain)
        HEIGHT.matches(l) -> LeXiaBadgeLook("screen", label, "", Plain)
        "vision" in l || l == "dv" -> LeXiaBadgeLook("dv", "DOLBY", "VISION", Sun)
        l.startsWith("hdr") || l == "hlg" -> LeXiaBadgeLook("sun", label.uppercase(), "", Sun)
        else -> soundLook(label)
    }
}

/** Sound: "Dolby Atmos 5.1", "DTS-HD MA 7.1", "Dolby Digital+ 5.1", "AAC Stereo", "Stereo". */
private fun soundLook(label: String): LeXiaBadgeLook {
    val l = label.lowercase()
    val channels = CHANNELS.find(label)?.value
        ?: when { l.endsWith("stereo") -> "STEREO"; l.endsWith("mono") -> "MONO"; else -> "" }
    val codec = when {
        "atmos" in l -> "ATMOS"
        "truehd" in l -> "TRUEHD"
        "dts-hd" in l -> "DTS-HD"
        "dts" in l -> "DTS"
        "digital+" in l -> "DD+"
        "digital" in l -> "DD"
        else -> label.replace(CHANNELS_TAIL, "").trim().uppercase()
    }
    // Only "Stereo": the channels are the word.
    return if (codec.isEmpty()) LeXiaBadgeLook("wave", channels, "", Orange)
    else LeXiaBadgeLook("wave", codec, channels, Orange)
}

@Composable
private fun LeXiaBadgeIcon(name: String, color: Color, large: Boolean) {
    val paths = remember(name) {
        Icons[name].orEmpty().map { it.startsWith("s:") to PathParser().parsePathString(it.substring(2)).toPath() }
    }
    Canvas(Modifier.size(if (large) 22.dp else 17.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            // On the film itself: a dark edge around it, as the words have their shade.
            if (large) for ((_, path) in paths) drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(width = 4.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            for ((stroked, path) in paths) {
                if (stroked) drawPath(path, color, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                else drawPath(path, color)
            }
        }
    }
}

/** One badge: the icon, the word, and under it the small word ("UHD", "VISION", "5.1"). */
@Composable
internal fun LeXiaQualityBadge(
    label: String,
    subtitle: Boolean = false,
    /** On a white (chosen) row: the dark colours. */
    chosen: Boolean = false,
    /** What this TV may not play: soft, with a small orange "!" (as LeXia's source page). */
    dim: Boolean = false,
    sound: Boolean = false,
    /** On the pause screen, read from the sofa: the small word is no longer half the big one, and a shade under both (26 Aralık). */
    large: Boolean = false
) {
    val base = remember(label, subtitle, sound) { if (sound) soundLook(label) else lookOf(label, subtitle) }
    // Nothing to say (an unknown, empty word): no empty badge.
    if (base.word.isBlank()) return
    val tone = if (chosen) OnWhite[base.color] ?: base.color else base.color
    val look = LeXiaBadgeLook(base.icon, base.word, base.small, tone.copy(alpha = if (dim) 0.4f else 1f))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LeXiaBadgeIcon(look.icon, look.color, large)
        // Room for "p" and "İ" (TV: the big word and the small one under it ran into each other).
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            androidx.tv.material3.Text(
                look.word,
                maxLines = 1, softWrap = false,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = if (large) 18.sp else 15.sp, lineHeight = if (large) 21.sp else 18.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.2.sp, color = look.color, shadow = if (large) OnPicture else null)
            )
            if (look.small.isNotEmpty()) androidx.tv.material3.Text(
                look.small,
                maxLines = 1, softWrap = false,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = if (large) 12.sp else 7.sp, lineHeight = if (large) 15.sp else 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = look.color, shadow = if (large) OnPicture else null)
            )
        }
        if (dim) androidx.compose.foundation.layout.Box(
            Modifier.size(15.dp).background(Color(0xFFFF8A70), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center
        ) {
            androidx.tv.material3.Text("!", style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF111111)))
        }
    }
}
