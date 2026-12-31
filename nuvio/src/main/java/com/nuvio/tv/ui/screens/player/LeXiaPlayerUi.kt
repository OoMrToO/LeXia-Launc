// LeXia's own (not Nuvio code): the look of the player. Nuvio's PlayerScreen keeps everything it
// does (engine, keys, panels, skip intro, next episode); only its controls, seek bar and pause
// screen are drawn here instead, in LeXia's style. PlayerScreen calls these three in place of
// PlayerControlsOverlay, SeekOverlayHost and PauseOverlay (each call marked "LeXia:").
package com.nuvio.tv.ui.screens.player

import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Shape
import androidx.compose.animation.core.spring
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import kotlin.math.roundToInt
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.onPlaced
import coil3.request.transformations
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.allowHardware
import com.nuvio.tv.LeXiaCinema
import com.nuvio.tv.LeXiaEpisodeWords
import com.nuvio.tv.R
import com.nuvio.tv.LeXiaFonts
import com.nuvio.tv.ui.util.rememberRawSvgPainter
import kotlinx.coroutines.delay
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** LeXia's lime (31 Aralık): the bar, what is chosen, "İzle"; one colour in every film, as on the home screen. */
internal fun lexiaAccent(): Color = Lime
internal val Lime = Color(0xFFD2FC58)
/** Words and marks on [Lime]. */
internal val OnLime = Color(0xFF151A09)

internal val Ink2 = Color(0xFF0B0B0D)
private val TR = Locale.forLanguageTag("tr-TR")
private val Glass = Color.White.copy(alpha = 0.12f)
/** The buttons' spring: they settle with a soft bounce instead of a straight fade. */
private fun <T> lexiaSpring() = spring<T>(dampingRatio = 0.55f, stiffness = 520f)

/** A soft shade behind words that stand on the film itself: a bright scene (snow, sky) does not swallow them. */
internal val OnPicture = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 14f)

internal val Dim = Color.White.copy(alpha = 0.52f)
private val Dim2 = Color.White.copy(alpha = 0.32f)

/** "1 sa 37 dk", "42 dk", "40 sn". */
internal fun lexiaSpan(ms: Long): String {
    val m = (ms / 60_000L).toInt()
    return when {
        m >= 60 -> if (m % 60 == 0) "${m / 60} sa" else "${m / 60} sa ${m % 60} dk"
        m >= 1 -> "$m dk"
        else -> "${(ms / 1000L).coerceAtLeast(0)} sn"
    }
}

/**
 * As the film starts: for three seconds, top right, a small glass card with what really plays
 * ("4K  ·  Dolby Vision  ·  Dolby Atmos 5.1"), the first in the film's colour, as on Apple TV and
 * Netflix. Once per opening; nothing when the decoder tells nothing.
 */
@Composable
internal fun LeXiaQualityCard(viewModel: PlayerViewModel) {
    val state by viewModel.uiState.collectAsState()
    var started by remember { mutableStateOf(false) }
    if (!started && state.isPlaying && !state.showLoadingOverlay) started = true
    val age = lexiaAge()
    var items by remember { mutableStateOf(emptyList<String>()) }
    var shown by remember { mutableStateOf(false) }
    var ageFirst by remember { mutableStateOf(false) }
    LaunchedEffect(started) {
        if (!started) return@LaunchedEffect
        // After the opening has faded into the film.
        delay(1800)
        repeat(4) {
            if (items.isEmpty()) {
                items = lexiaQuality(viewModel.playerMediaInfo())
                if (items.isEmpty()) delay(700)
            }
        }
        if (state.parentalWarnings.isEmpty()) age?.let { items = listOf(it) + items; ageFirst = true }
        if (items.isEmpty()) return@LaunchedEffect
        if (state.coversTheCorner()) return@LaunchedEffect
        shown = true
        delay(3200)
        shown = false
    }
    // The controls' clock and buttons stand in this corner: they come, the card goes at once.
    val covered = state.coversTheCorner()
    LaunchedEffect(covered) { if (covered) shown = false }
    val accent = lexiaAccent()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        AnimatedVisibility(shown && !covered, enter = fadeIn(tween(600)), exit = fadeOut(tween(if (covered) 90 else 700))) {
            Row(
                Modifier
                    .padding(top = 27.dp, end = FootSide)
                    .clip(RoundedCornerShape(18.dp))
                    .background(PanelDark.copy(alpha = 0.72f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items.forEachIndexed { i, label ->
                    // The quality as LeXia's icon badges (17 Aralık); the age stays words, in the film's colour.
                    if (!(ageFirst && i == 0)) {
                        LeXiaQualityBadge(label)
                        return@forEachIndexed
                    }
                    Text(
                        label,
                        style = TextStyle(
                            fontFamily = LeXiaFonts.Inter,
                            fontSize = if (i == 0) 17.sp else 15.sp,
                            fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Medium,
                            letterSpacing = 0.4.sp,
                            color = if (i == 0) accent else Color.White.copy(alpha = 0.92f)
                        )
                    )
                }
            }
        }
    }
}

/** Something of the player's own is up where the quality card stands. */
private fun PlayerUiState.coversTheCorner(): Boolean =
    showControls || showPauseOverlay || showSourcesPanel || showEpisodesPanel || showChaptersPanel || showAudioOverlay ||
        showSubtitleOverlay || showStreamInfoOverlay || showMoreDialog || showSpeedDialog || error != null

/**
 * As the film starts, top left: what it holds (violence, language, fear…) on a small card of
 * LeXia's glass, a thin line in the film's colour beside it, as LeXia's trailer page shows it. It
 * comes in softly, line by line, stays five seconds and goes; the controls coming up take it away.
 */
@Composable
internal fun LeXiaParentalGuide(
    warnings: List<ParentalWarning>,
    isVisible: Boolean,
    onAnimationComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (warnings.isEmpty()) return
    val accent = lexiaAccent()
    val age = lexiaAge()
    val shown = remember { androidx.compose.animation.core.Animatable(0f) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(isVisible) {
        if (isVisible && !running) {
            running = true
            shown.animateTo(1f, tween(600))
            delay(5000)
            shown.animateTo(0f, tween(500))
            running = false
            onAnimationComplete()
        } else if (!isVisible && running) {
            shown.snapTo(0f)
            running = false
            onAnimationComplete()
        }
    }
    if (shown.value <= 0f) return
    Row(
        modifier
            .padding(start = FootSide, top = 27.dp)
            .graphicsLayer {
                alpha = shown.value
                translationX = (1f - shown.value) * -16.dp.toPx()
            }
            .clip(RoundedCornerShape(16.dp))
            .background(PanelDark.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height((21 * warnings.size + 24).dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(accent, accent)))
        )
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (age != null) {
                    Text(age, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    "İÇERİK",
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, color = accent)
                )
            }
            warnings.forEachIndexed { i, w ->
                // Line by line, as the card comes in.
                val step = ((shown.value - i * 0.08f) / 0.6f).coerceIn(0f, 1f)
                Row(Modifier.alpha(step), verticalAlignment = Alignment.CenterVertically) {
                    Text(w.label, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.92f)))
                    Text("  ·  ", style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, color = Color.White.copy(alpha = 0.35f)))
                    Text(w.severity, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, color = Color.White.copy(alpha = 0.6f)))
                }
            }
        }
    }
}

/** The film's age band ("16+") LeXia sent to the player; null when none. */
@Composable
private fun lexiaAge(): String? {
    val context = LocalContext.current
    return remember { (context as? android.app.Activity)?.intent?.getStringExtra(com.nuvio.tv.LeXiaPlayerActivity.EXTRA_AGE)?.takeIf { it.isNotBlank() } }
}

/** What really plays now, read from the decoder: "4K", "HDR10", "Dolby Atmos 5.1"… */
internal fun lexiaQuality(info: PlayerMediaInfo): List<String> = buildList {
    val w = info.videoWidth ?: 0
    val h = info.videoHeight ?: 0
    when {
        w >= 3200 || h >= 2000 -> add("4K")
        w >= 2400 || h >= 1400 -> add("2K")
        w >= 1800 || h >= 1000 -> add("1080p")
        w >= 1200 || h >= 700 -> add("720p")
        h > 0 -> add("${h}p")
    }
    info.hdr.distinct().forEach { add(if (it.equals("DV", true)) "Dolby Vision" else it) }
    val codec = info.audioCodec.orEmpty()
    val profiles = info.audioProfiles.joinToString(" ").lowercase()
    val name = when {
        "atmos" in profiles || "joc" in profiles -> "Dolby Atmos"
        codec.contains("TrueHD", true) -> "Dolby TrueHD"
        codec.contains("E-AC3", true) || codec.contains("EAC3", true) || codec.contains("Dolby Digital Plus", true) -> "Dolby Digital+"
        codec.contains("AC3", true) || codec.contains("AC-3", true) || codec.contains("Dolby Digital", true) -> "Dolby Digital"
        codec.contains("DTS", true) -> if ("ma" in profiles.split(' ', '-')) "DTS-HD MA" else "DTS"
        else -> null
    }
    val channels = when (info.audioChannels) {
        null, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${info.audioChannels} kanal"
    }
    val audio = listOfNotNull(name, channels).joinToString(" ")
    if (audio.isNotBlank()) add(audio)
}

internal fun lexiaLanguage(code: String?): String? {
    val c = code?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "und" } ?: return null
    val tag = when (c) { "tur" -> "tr"; "eng" -> "en"; else -> c }
    val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.forLanguageTag("tr-TR"))
    return name.takeIf { it.isNotBlank() && !it.equals(tag, true) }?.replaceFirstChar { it.titlecase(Locale.forLanguageTag("tr-TR")) }
}

@Composable
private fun LeXiaClock(modifier: Modifier = Modifier, style: TextStyle) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay((60_000L - now % 60_000L).coerceAtLeast(1_000L))
        }
    }
    Text(lexiaTime(context, now), modifier = modifier, style = style, color = Color.White)
}

private fun endTime(context: android.content.Context, remainingMs: Long, speed: Float): String =
    lexiaTime(context, System.currentTimeMillis() + (remainingMs / speed.coerceAtLeast(0.25f)).toLong())

/**
 * A time of day as LeXia writes it everywhere (Ayarlar › Saat biçimi): "21:30", or "9:30 ÖS" in
 * 12-hour form; the TV's own format (or its English "PM") is not used.
 */
internal fun lexiaTime(context: android.content.Context, at: Long): String {
    val h24 = try { context.applicationContext.getSharedPreferences("launcher", android.content.Context.MODE_PRIVATE).getBoolean("clock24", true) } catch (_: Exception) { true }
    val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val m = c.get(java.util.Calendar.MINUTE)
    if (h24) return String.format(Locale.US, "%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY), m)
    val h = c.get(java.util.Calendar.HOUR).let { if (it == 0) 12 else it }
    return String.format(Locale.US, "%d:%02d ", h, m) + if (c.get(java.util.Calendar.AM_PM) == java.util.Calendar.AM) "ÖÖ" else "ÖS"
}

/**
 * The film's logo as the player asks for it everywhere: read in software (its colour is looked at), a dark one
 * lit ([com.nuvio.tv.LeXiaLogo], as on LeXia's pages; its name in plain letters stood there until 25 Aralık).
 */
internal fun lexiaLogo(context: android.content.Context, logo: String?, soft: Boolean = true): ImageRequest =
    ImageRequest.Builder(context).data(logo).memoryCacheKey("$logo#lit").allowHardware(false).transformations(LitLogo).crossfade(soft).build()

/** A logo whole in its place, but drawn at most half as large again as its file is (26 Aralık: a small one was blown up 2,5 times). */
object LogoFit : ContentScale {
    override fun computeScaleFactor(srcSize: androidx.compose.ui.geometry.Size, dstSize: androidx.compose.ui.geometry.Size): androidx.compose.ui.layout.ScaleFactor {
        val k = minOf(ContentScale.Fit.computeScaleFactor(srcSize, dstSize).scaleX, com.nuvio.tv.LeXiaLogo.STRETCH)
        return androidx.compose.ui.layout.ScaleFactor(k, k)
    }
}

/** A TMDB picture of LeXia's ([url], 1280 wide) at the size of a full screen; any other address, and on a weak or small TV, as it is. */
fun lexiaFullScreen(url: String, screenWide: Int): String =
    if (screenWide <= 1280 || com.nuvio.tv.LeXiaCinema.light) url else url.replace("image.tmdb.org/t/p/w1280/", "image.tmdb.org/t/p/w1920_and_h1080_bestv2/")

private object LitLogo : coil3.transform.Transformation() {
    override val cacheKey = "lit"
    override suspend fun transform(input: android.graphics.Bitmap, size: coil3.size.Size): android.graphics.Bitmap = com.nuvio.tv.LeXiaLogo.lit(input)
}

@Composable
private fun LogoOrTitle(logo: String?, title: String, height: Int, alignment: Alignment = Alignment.BottomStart) {
    var failed by remember(logo) { mutableStateOf(logo.isNullOrBlank()) }
    if (!failed) {
        val context = LocalContext.current
        AsyncImage(
            model = remember(logo) { lexiaLogo(context, logo) },
            contentDescription = title,
            contentScale = LogoFit,
            alignment = alignment,
            modifier = Modifier.height(height.dp).widthIn(max = 420.dp),
            onError = { failed = true }
        )
    } else {
        Text(
            title,
            style = cinemaTitle((height * 0.56f).coerceIn(28f, 44f)),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** A row that shows its children left to right and leaves out, from the first that would not fit whole, the rest. */
@Composable
private fun WholeOnly(modifier: Modifier = Modifier, gap: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose.copy(maxWidth = androidx.compose.ui.unit.Constraints.Infinity)) }
        val space = gap.roundToPx()
        val shown = ArrayList<androidx.compose.ui.layout.Placeable>()
        var width = 0
        for (p in placeables) {
            val next = width + (if (shown.isEmpty()) 0 else space) + p.width
            if (constraints.hasBoundedWidth && next > constraints.maxWidth) break
            shown.add(p)
            width = next
        }
        val height = shown.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = 0
            shown.forEach { p ->
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width + space
            }
        }
    }
}

/**
 * The row under the bar (31 Aralık): play in lime with the white ring, then glass capsules with their names, as
 * beside "İzle" on the home screen; the one under the remote is white with dark words.
 */
@Composable
private fun RowButton(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    painter: Painter? = null,
    focusRequester: FocusRequester? = null,
    up: FocusRequester? = null,
    onDown: () -> Unit,
    onFocused: () -> Unit,
    onLeft: () -> Unit = {},
    /** Only its mark, in a circle; [label] is still said aloud. */
    markOnly: Boolean = false,
    /** The play button's own look. */
    lime: Boolean = false,
    active: Boolean = false,
    first: Boolean = false,
    last: Boolean = false,
    /** On its corner: a changed speed ("1,5×"). */
    tag: String? = null
) {
    var focused by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (focused && !lime) 1.05f else 1f, lexiaSpring(), label = "rowgrow")
    val shape = RoundedCornerShape(RowTall / 2)
    val ground = when {
        lime -> Lime
        focused -> Color.White
        active -> Color.White.copy(alpha = 0.26f)
        else -> RowGlass
    }
    val ink = if (lime) OnLime else if (focused) Ink2 else Color.White
    Box(
        Modifier
            .scale(grow)
            .drawBehind {
                // The remote's place on the lime one: a white ring standing a little off it.
                if (lime && focused) drawCircle(Color.White, size.minDimension / 2 + 3.5.dp.toPx(), style = Stroke(2.dp.toPx()))
            }
            .focusRequester(focusRequester ?: remember { FocusRequester() })
            .focusProperties {
                up?.let { this.up = it }
                if (first) left = FocusRequester.Cancel
                if (last) right = FocusRequester.Cancel
            }
            .onFocusChanged {
                if (focused && !it.isFocused) onLeft()
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                if (k.action != KeyEvent.ACTION_DOWN) {
                    return@onPreviewKeyEvent k.action == KeyEvent.ACTION_UP && k.keyCode in OK_KEYS
                }
                when (k.keyCode) {
                    in OK_KEYS -> { if (k.repeatCount == 0) onClick(); true }
                    KeyEvent.KEYCODE_DPAD_UP -> { up?.let { runCatching { it.requestFocus() } }; true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> first
                    KeyEvent.KEYCODE_DPAD_RIGHT -> last
                    else -> false
                }
            }
            .focusable()
    ) {
        Row(
            Modifier
                .height(RowTall)
                .then(if (markOnly) Modifier.width(RowTall) else Modifier)
                .background(ground, shape)
                .then(if (lime || focused) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), shape))
                .then(if (markOnly) Modifier else Modifier.padding(start = 14.dp, end = 15.dp)),
            horizontalArrangement = if (markOnly) Arrangement.Center else Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val size = Modifier.size(if (lime) 16.dp else 13.dp)
            when {
                painter != null -> Icon(painter, if (markOnly) label else null, tint = ink, modifier = size)
                icon != null -> Icon(icon, if (markOnly) label else null, tint = ink, modifier = size)
            }
            if (!markOnly) Text(
                label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = ink),
                modifier = Modifier.widthIn(max = 150.dp)
            )
        }
        if (tag != null) Text(
            tag,
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = OnLime),
            maxLines = 1,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp).background(Lime, RoundedCornerShape(7.dp)).padding(horizontal = 4.dp)
        )
    }
}

/** As tall as the home screen's capsules (66 of 1080). */
private val RowTall = 33.dp
/** The capsules' glass, a little smoked: a mark on it is read over a snowy scene too. */
private val RowGlass = Color.White.copy(alpha = 0.13f).compositeOver(Color(0x73141518))

/**
 * Where the remote is over the film, for the page that hears its keys first
 * ([com.nuvio.tv.LeXiaPlayerActivity.dispatchKeyEvent]) and for the parts that hand it on.
 */
internal object LeXiaRemote {
    /** "Girişi atla" (or its like) is on the screen: Geri takes it away, OK is its own. */
    @Volatile
    var skipShown = false

    /** The film itself, for what goes away with the remote on it. */
    var film: FocusRequester? = null

    /** Menü asked for the options; the controls open them. */
    var options by mutableStateOf(false)

    /** A list of LeXia's own is open: what Geri does in it (the player would close everything). */
    @Volatile
    var back: (() -> Unit)? = null

    /** The options are open (Menü closes them). */
    var optionsOpen = false

    /** The next episode's card has the remote: ◀ (false) and ▶ (true) go between its buttons; true when it was theirs. */
    @Volatile
    var card: ((right: Boolean) -> Boolean)? = null
}

internal val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

/** How much of the film is behind, 0 to 1. */
private fun PlaybackTimelineState.part(): Float = if (duration > 0) (currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f

/**
 * The bar: played part in the film's colour. With the remote on it, it thickens softly and its knob
 * shows; while skipping, a bubble over the knob says where the film goes ("1:12:40 · +30 sn").
 *
 * [time] is read as the bar is drawn, not as the page is made: the film's own pace moves the light a pixel every
 * few seconds, and only then is anything done (25 Aralık: the whole page was made anew twice a second).
 */
@Composable
private fun LeXiaBar(
    time: State<PlaybackTimelineState>,
    chapters: List<PlayerChapter>,
    accent: Color,
    focused: Boolean,
    /** What the bubble says where the film is now; null: no bubble. */
    bubble: ((PlaybackTimelineState) -> String)?,
    modifier: Modifier = Modifier,
    /** Giriş and jenerik stretches ([com.nuvio.tv.LeXiaSound.marks]); none when not known. */
    marks: List<com.nuvio.tv.LeXiaSound.Mark> = emptyList()
) {
    val shown = remember { Animatable(time.value.part()) }
    val wide = remember { intArrayOf(0) }
    LaunchedEffect(time) {
        snapshotFlow { time.value.part() }.collectLatest { to ->
            val px = abs(to - shown.value) * wide[0]
            // A skip glides there; the film's own pace is a pixel at a time.
            if (px > 3f) shown.animateTo(to, tween(100)) else if (px >= 1f || wide[0] == 0) shown.snapTo(to)
        }
    }
    val length by remember(time) { derivedStateOf { time.value.duration } }
    val barH by animateDpAsState(if (focused) 5.dp else 4.dp, tween(160), label = "barH")
    Box(modifier.fillMaxWidth().height(BarTall).onSizeChanged { wide[0] = it.width }) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .height(barH)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.22f))
                .drawBehind {
                    val ahead = time.value.let { if (it.duration > 0) (it.bufferedPosition.toFloat() / it.duration).coerceIn(0f, 1f) else 0f }
                    drawRect(Color.White.copy(alpha = 0.18f), size = Size((size.width * ahead).roundToInt().toFloat(), size.height))
                    drawRect(accent, size = Size(size.width * shown.value, size.height))
                    // Giriş (lighter) and jenerik (fainter) stretches, over the played part too.
                    marks.forEach { m ->
                        drawRect(
                            Color.White.copy(alpha = if (m.credits) 0.20f else 0.34f),
                            Offset(size.width * m.from, 0f), Size(size.width * (m.to - m.from), size.height)
                        )
                    }
                    if (length > 0) chapters.forEach { c ->
                        val f = c.startMs.toFloat() / length
                        if (f > 0f && f < 1f) drawRect(Color.Black.copy(alpha = 0.55f), Offset(size.width * f - 1f, 0f), Size(2f, size.height))
                    }
                }
        )
        // The knob: while the remote is on the bar, and while skipping.
        val dot = 18.dp
        val knob by animateFloatAsState(if (focused || bubble != null) 1f else 0f, tween(200), label = "knob")
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .graphicsLayer { alpha = knob }
                .offset { IntOffset((wide[0] * shown.value - dot.toPx() / 2).roundToInt(), 0) }
                .size(dot)
                // White, in a breath of the bar's own lime.
                .background(accent.copy(alpha = 0.42f), CircleShape)
                .padding(3.dp)
                .background(Color.White, CircleShape)
        )
        if (bubble != null) BarBubble(time, bubble, { shown.value }, Modifier.align(Alignment.TopStart))
    }
}

/** Over the knob while skipping: where the film goes. */
@Composable
private fun BarBubble(time: State<PlaybackTimelineState>, words: (PlaybackTimelineState) -> String, at: () -> Float, modifier: Modifier) {
    val parts = words(time.value).split("  ·  ", limit = 2)
    Text(
        buildAnnotatedString {
            append(parts[0])
            if (parts.size > 1) withStyle(SpanStyle(color = Color.White.copy(alpha = 0.62f), fontWeight = FontWeight.Medium)) { append("  ·  " + parts[1]) }
        },
        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFeatureSettings = "tnum"),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .offset(y = (-32).dp)
            // Centred over the knob by its own width, kept inside the bar's ends.
            .layout { m, c ->
                // (As tall as its words, not as the bar.)
                val p = m.measure(c.copy(minWidth = 0, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                val full = c.maxWidth
                layout(full, p.height) { p.place(((full * at()).roundToInt() - p.width / 2).coerceIn(0, (full - p.width).coerceAtLeast(0)), 0) }
            }
            .background(PanelDark, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 5.dp)
    )
}

/** The bar with the time on its left and the film's length on its right. Each is written anew only when it says something else. */
@Composable
private fun BarTimes(
    time: State<PlaybackTimelineState>,
    modifier: Modifier = Modifier,
    /** The list of "Diğer" stands over the film's length: half of it showed at the list's corner. */
    covered: Boolean = false,
    bar: @Composable (Modifier) -> Unit
) {
    val length by animateFloatAsState(if (covered) 0f else 1f, tween(140), label = "length")
    val now by remember(time) { derivedStateOf { formatTime(time.value.currentPosition) } }
    val all by remember(time) { derivedStateOf { time.value.duration.let { if (it > 0) formatTime(it) else "" } } }
    Row(modifier.fillMaxWidth().height(BarTall), verticalAlignment = Alignment.CenterVertically) {
        // As wide as the film's length from the first second on: the bar does not move as the figures grow.
        Box { Text(all, style = TimeStyle, modifier = Modifier.alpha(0f).clearAndSetSemantics { }); Text(now, style = TimeStyle, maxLines = 1, softWrap = false) }
        bar(Modifier.weight(1f).padding(horizontal = 13.dp))
        if (all.isNotEmpty()) Text(all, style = TimeStyle, maxLines = 1, modifier = Modifier.graphicsLayer { alpha = length })
    }
}

/** "48 dk kaldı · bitiş 23:29". */
@Composable
private fun barRest(time: State<PlaybackTimelineState>, speed: Float): State<String> {
    val context = LocalContext.current
    return remember(time, speed) {
        derivedStateOf {
            val t = time.value
            val left = (t.duration - t.currentPosition).coerceAtLeast(0)
            if (t.duration > 0) "${lexiaSpan(left)} kaldı  ·  bitiş ${endTime(context, left, speed)}" else ""
        }
    }
}

/** The film's giriş and jenerik stretches on its bar; they may become known while it plays. */
@Composable
private fun barMarks(viewModel: PlayerViewModel, time: State<PlaybackTimelineState>): List<com.nuvio.tv.LeXiaSound.Mark> {
    val skips by produceState(viewModel.controller.skipIntervals) {
        while (true) {
            value = viewModel.controller.skipIntervals
            delay(1000)
        }
    }
    val length by remember(time) { derivedStateOf { time.value.duration } }
    return remember(skips, length) { com.nuvio.tv.LeXiaSound.marks(skips.map { Triple(it.startTime, it.endTime, it.type) }, length) }
}

/** The bar and its times stand here on every player page: they must not move when one page takes over from another. */
private val FootSide = 42.dp
private val FootBottom = 35.dp
private val BarTall = 22.dp
/** The bar's foot over the screen's: the row of buttons stands under it. */
private val BarFoot = FootBottom + RowTall + 14.dp

private fun lerp(a: Color, b: Color, t: Float) = Color(
    a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f
)

private fun seekLabel(deltaMs: Long): String {
    val s = (abs(deltaMs) / 1000L).toInt()
    val text = if (s >= 60) "${s / 60} dk${if (s % 60 != 0) " ${s % 60} sn" else ""}" else "$s sn"
    return (if (deltaMs >= 0) "+" else "−") + text
}

/**
 * Apple TV + Netflix style controls. Film title top-left, pill buttons + clock top-right.
 * Info row (name, metadata, badges) and progress bar at the bottom, centered transport below.
 */
@Composable
internal fun LeXiaPlayerControls(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    playPauseFocusRequester: FocusRequester,
    progressBarFocusRequester: FocusRequester,
    streamInfoFocusRequester: FocusRequester,
    progressBarUpFocusRequester: FocusRequester? = null,
    onPlayPause: () -> Unit,
    onPlayNextEpisode: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekBackward: () -> Unit,
    onShowChaptersPanel: () -> Unit,
    onShowEpisodesPanel: () -> Unit,
    onShowSourcesPanel: () -> Unit,
    onShowAudioDialog: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onShowSubtitleDialog: () -> Unit,
    onShowSpeedDialog: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    onSwitchPlayerEngine: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onShowStreamInfo: () -> Unit,
    onResetHideTimer: () -> Unit,
    onHideControls: () -> Unit,
    @Suppress("UNUSED_PARAMETER") playerBadges: List<com.nuvio.tv.domain.model.StreamBadge> = emptyList(),
    @Suppress("UNUSED_PARAMETER") onSeekTo: (Long) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onShowPartyPanel: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") partyActive: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onReportPlaybackIssue: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onToggleMoreActions: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenInExternalPlayer: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") reportCodeVisible: Boolean = false,
    @Suppress("UNUSED_PARAMETER") skipButtonVisible: Boolean = false,
    subtitleReportingActive: Boolean = true,
    onSubtitleClearanceChanged: (Float) -> Unit = {},
    onSubtitleTitleBoundsChanged: (Float, Float) -> Unit = { _, _ -> }
) {
    val accent = lexiaAccent()
    // The bar's OK stops the film as softly as the key does ([com.nuvio.tv.LeXiaPlayerActivity.quietThen]).
    val page = LocalContext.current as? com.nuvio.tv.LeXiaPlayerActivity
    val playPause = { if (page != null) page.quietThen(onPlayPause) else onPlayPause() }
    val latestClearance by androidx.compose.runtime.rememberUpdatedState(onSubtitleClearanceChanged)
    val latestBounds by androidx.compose.runtime.rememberUpdatedState(onSubtitleTitleBoundsChanged)
    var clearance by remember { mutableStateOf(0f) }
    var barClearance by remember { mutableStateOf(0f) }
    LaunchedEffect(subtitleReportingActive, clearance) { if (subtitleReportingActive && clearance > 0f) latestClearance(clearance) }
    LaunchedEffect(subtitleReportingActive, barClearance) { if (subtitleReportingActive) latestBounds(barClearance, 0f) }
    // Read where it is drawn ([LeXiaBar], [BarTimes]): the page itself is not made anew at every tick.
    val time = viewModel.playbackTimeline.collectAsState()
    val live by remember(time) { derivedStateOf { time.value.isLive } }
    val topFocus = remember { FocusRequester() }
    var topHasFocus by remember { mutableStateOf(false) }
    // The remote is here the moment the controls are. The player itself hands it over a quarter of a second later: a
    // key in that time was lost or only woke the bar, and that late word took it back from "Kaynak" (25 Aralık).
    var has by remember { mutableStateOf(false) }
    // Live: no bar to land on, so the play button.
    val landing = if (live) topFocus else progressBarFocusRequester
    LaunchedEffect(uiState.showControls) {
        // Not under a card that asks something of its own at the end, or an error.
        if (!uiState.showControls || uiState.playbackEnded || uiState.error != null || has) return@LaunchedEffect
        val to = when {
            LeXiaRemote.options -> topFocus
            else -> landing
        }
        LeXiaRemote.options = false
        runCatching { to.requestFocus() }
    }
    LaunchedEffect(LeXiaRemote.options) {
        if (!LeXiaRemote.options) return@LaunchedEffect
        LeXiaRemote.options = false
        runCatching { topFocus.requestFocus() }
    }
    // Its own list of options (never drawn here) opened as "Bilgi" closed: the controls then stayed for good, the
    // pause screen never came, and the next Geri seemed to do nothing.
    LaunchedEffect(uiState.showMoreDialog) { if (uiState.showMoreDialog) viewModel.onEvent(PlayerEvent.OnDismissMoreDialog) }
    var barFocused by remember { mutableStateOf(false) }
    var seekDelta by remember { mutableLongStateOf(0L) }
    var seekShownAt by remember { mutableLongStateOf(0L) }
    var showEngineConfirm by remember { mutableStateOf(false) }
    // "⋯ Diğer": speed, picture, scenes, info and the other player, in a small list; "Görüntü" opens it on the picture's page.
    var moreOpen by remember { mutableStateOf(false) }
    var morePage by remember { mutableIntStateOf(0) }
    val closeMore = {
        moreOpen = false
        runCatching { streamInfoFocusRequester.requestFocus() }
        Unit
    }
    // The list's first row: ▲ on "Diğer" goes into the list while it is open (not up to the bar).
    val moreFirst = remember { FocusRequester() }
    // The options stay while the remote is on them. The player hides its controls three seconds
    // after the last move; resting on the top buttons or in the "Diğer" list lost them (TV, 1 Aralık:
    // the top row closed before "Kaynak" was pressed, the bar took the remote and the list stayed open).
    LaunchedEffect(moreOpen, live) { if (moreOpen && !live) LeXiaScenes.again(viewModel.controller) }
    LaunchedEffect(topHasFocus, moreOpen, showEngineConfirm) {
        // The "Diğer oynatıcıyla" question too: it went with the controls before it could be read.
        while (topHasFocus || moreOpen || showEngineConfirm) {
            onResetHideTimer()
            delay(1000)
        }
    }
    var quality by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(uiState.currentStreamUrl, uiState.isBuffering, uiState.internalPlayerEngine, uiState.audioTracks.firstOrNull { it.isSelected }?.index) {
        repeat(3) {
            if (!uiState.isBuffering) quality = lexiaQuality(viewModel.playerMediaInfo())
            delay(1500)
        }
    }
    LaunchedEffect(seekShownAt) {
        if (seekShownAt != 0L) {
            delay(1200)
            seekDelta = 0L
            seekShownAt = 0L
        }
    }
    // In capitals: a language name by Turkish rules ("İNGİLİZCE"), anything else as it is written.
    val subtitle = uiState.subtitleTracks.firstOrNull { it.isSelected }?.let { t ->
        lexiaLanguage(t.language)?.uppercase(TR) ?: t.name.takeIf { n -> n.isNotBlank() }?.uppercase(Locale.ROOT)
    } ?: uiState.selectedAddonSubtitle?.let { lexiaLanguage(it.lang)?.uppercase(TR) ?: it.lang.uppercase(Locale.ROOT) }
    val source = remember(uiState.currentStreamName) { lexiaSource(uiState.currentStreamName) }

    val subs = rememberRawSvgPainter(R.raw.ic_player_subtitles)
    val sourceIcon = rememberRawSvgPainter(R.raw.ic_player_source)
    val episodesIcon = rememberRawSvgPainter(R.raw.ic_player_episodes)
    val aspect = rememberRawSvgPainter(R.raw.ic_player_aspect_ratio)
    val sound = rememberRawSvgPainter(R.raw.ic_player_audio_outline)

    // Up from the buttons: the bar; in a live one, what stands over it.
    val barTarget = if (live) progressBarUpFocusRequester else progressBarFocusRequester
    val barUp = progressBarUpFocusRequester ?: topFocus

    Box(Modifier.fillMaxSize().onFocusChanged { has = it.hasFocus }) {
        // Here the player's late word ends: passed on only while the remote is not on the controls.
        Box(
            Modifier
                .focusRequester(playPauseFocusRequester)
                .focusProperties { canFocus = !has }
                .onFocusChanged { if (it.isFocused) runCatching { landing.requestFocus() } }
                .focusable()
        )
        // The dark under the words and the buttons, and a little of it behind the clock.
        Box(Modifier.fillMaxSize().footVeil())
        androidx.compose.runtime.SideEffect { LeXiaRemote.optionsOpen = topHasFocus || moreOpen }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LeXiaRemote.optionsOpen = false } }
        LeXiaClock(Modifier.align(Alignment.TopEnd).padding(top = 23.dp, end = FootSide), TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = FontWeight.Bold, shadow = OnPicture))

        // "⋯ Diğer" opened: a small list over the button.
        AnimatedVisibility(
            moreOpen,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 14 },
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = FootBottom + RowTall + 12.dp, end = FootSide)
                .zIndex(1f)
        ) {
            LeXiaMoreMenu(
                first = moreFirst,
                start = morePage,
                aspectMode = uiState.aspectMode,
                tunneling = uiState.tunnelingEnabled,
                tunneledFill = uiState.tunneledSurfaceFill,
                onAspectMode = { LeXiaPictureFit.choose(viewModel.controller, it) },
                onLeave = { moreOpen = false },
                speed = uiState.playbackSpeed,
                scenes = if (live) null else uiState.chapters,
                time = time,
                accent = accent,
                aspect = aspect,
                onSpeed = {
                    viewModel.onEvent(PlayerEvent.OnSetPlaybackSpeed(it))
                    closeMore()
                },
                onAspect = onToggleAspectRatio,
                onSources = {
                    closeMore()
                    onShowSourcesPanel()
                },
                onScene = {
                    closeMore()
                    viewModel.onEvent(PlayerEvent.OnSelectChapter(it))
                },
                onInfo = {
                    closeMore()
                    LeXiaTech.shown = !LeXiaTech.shown
                },
                onEngine = {
                    closeMore()
                    showEngineConfirm = true
                },
                onClose = closeMore,
                onFocused = onResetHideTimer
            )
        }

        // One block at the foot: the film's logo, which episode and when it ends, what plays on the right; the bar with
        // its times on either side; the buttons under it. The remote lands on the bar: OK plays and pauses, ◀ ▶ skip,
        // ▼ (or ▲) the buttons, ▼ again away.
        val series = uiState.currentSeason != null && uiState.currentEpisode != null
        val showNext = uiState.nextEpisode?.hasAired == true &&
            (uiState.postPlayMode as? PostPlayMode.AutoPlay)?.let { !it.searching && it.countdownSec == null } != false
        val rise = remember { androidx.compose.animation.core.Animatable(1f) }
        LaunchedEffect(Unit) { rise.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 260f)) }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .onGloballyPositioned { c ->
                    val root = c.findRootCoordinates().size.height
                    if (root > 0) clearance = (root - c.boundsInRoot().top).coerceAtLeast(0f)
                }
                .graphicsLayer { translationY = rise.value * 18.dp.toPx() }
                .padding(start = FootSide, end = FootSide, bottom = FootBottom)
        ) {
            AnimatedVisibility(uiState.activeSkipInterval == null, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 11.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        LogoOrTitle(uiState.logo, if (series) uiState.contentName ?: uiState.title else uiState.title, 40, Alignment.BottomStart)
                        val what = buildString {
                            if (series) {
                                append("${uiState.currentSeason}. Sezon ${uiState.currentEpisode}. Bölüm")
                                LeXiaEpisodeWords.name(uiState.currentSeason, uiState.currentEpisode, uiState.currentEpisodeTitle)?.let { append("  ·  $it") }
                            } else {
                                uiState.releaseYear?.takeIf { it.isNotBlank() }?.let { append(it) }
                                source?.let { if (isNotBlank()) append("  ·  "); append(it) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (what.isNotBlank()) Text(what, style = MetaStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (live) Text("Canlı  ·  ${lexiaSpan(time.value.watchedDurationMs)} izlendi", style = MetaStyle.copy(color = Lime), maxLines = 1)
                            else {
                                val rest by barRest(time, uiState.playbackSpeed)
                                if (rest.isNotEmpty()) Text(rest, style = MetaStyle.copy(color = Color.White.copy(alpha = 0.72f)), maxLines = 1)
                                if (uiState.showChapterTitle) SceneName(time, uiState.chapters)
                            }
                        }
                    }
                    // LeXia's icon badges, as on the source page (17 Aralık); only those that fit whole.
                    if (quality.isNotEmpty() || subtitle != null) WholeOnly(Modifier.widthIn(max = 400.dp), gap = 16.dp) {
                        quality.forEach { LeXiaQualityBadge(it) }
                        subtitle?.let { LeXiaQualityBadge(it, subtitle = true) }
                    }
                }
            }

            if (!live) {
                Box(
                    Modifier
                        .onGloballyPositioned { c ->
                            val root = c.findRootCoordinates().size.height
                            if (root > 0) barClearance = (root - c.boundsInRoot().top).coerceAtLeast(0f)
                        }
                        // The bar is where the remote lands when the controls come (no play button now).
                        .focusRequester(progressBarFocusRequester)
                        .focusProperties { up = barUp }
                        .onFocusChanged {
                            barFocused = it.isFocused
                            if (it.isFocused) onResetHideTimer()
                        }
                        .onPreviewKeyEvent { e ->
                            val k = e.nativeKeyEvent
                            if (k.action == KeyEvent.ACTION_UP) {
                                return@onPreviewKeyEvent when (k.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        viewModel.onEvent(PlayerEvent.OnCommitPreviewSeek); true
                                    }
                                    in OK_KEYS -> true
                                    else -> false
                                }
                            }
                            if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                            when (k.keyCode) {
                                in OK_KEYS -> { if (k.repeatCount == 0) playPause(); true }
                                KeyEvent.KEYCODE_DPAD_UP -> { runCatching { barUp.requestFocus() }; true }
                                KeyEvent.KEYCODE_DPAD_DOWN -> { runCatching { topFocus.requestFocus() }; true }
                                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    val forward = k.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                                    val d = PlayerScrubRates.deltaMsForKeyRepeat(repeatCount = k.repeatCount, forward = forward)
                                    viewModel.onEvent(PlayerEvent.OnPreviewSeekBy(d))
                                    seekDelta += d
                                    seekShownAt = System.currentTimeMillis()
                                    true
                                }
                                else -> false
                            }
                        }
                        .focusable()
                ) {
                    val marks = barMarks(viewModel, time)
                    BarTimes(time, covered = moreOpen) { place -> LeXiaBar(
                        time, uiState.chapters, accent, barFocused,
                        seekDelta.takeIf { it != 0L }?.let { by ->
                            { t ->
                                val inMark = com.nuvio.tv.LeXiaSound.at(marks, t.currentPosition, t.duration)
                                "${formatTime(t.currentPosition)}  ·  ${seekLabel(by)}" + (inMark?.let { m -> "  ·  ${m.label}" } ?: "")
                            }
                        },
                        marks = marks,
                        modifier = place
                    ) }
                }
            }
            // The buttons: always in sight with the bar; what is used most on the left, the source and the rest on the right.
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp).onFocusChanged { topHasFocus = it.hasFocus },
                horizontalArrangement = Arrangement.spacedBy(7.5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RowButton(
                    if (uiState.isPlaying) "Durdur" else "Oynat", playPause,
                    painter = rememberRawSvgPainter(if (uiState.isPlaying) R.raw.ic_player_pause else R.raw.ic_player_play),
                    focusRequester = topFocus, up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer, markOnly = true, lime = true, first = true
                )
                // Both open LeXia's one panel (LeXiaSoundPanel), each on its own list.
                if (uiState.subtitleTracks.isNotEmpty() || uiState.addonSubtitles.isNotEmpty()) RowButton(
                    "Altyazı", { LeXiaPanels.side = LeXiaPanels.Side.SUBTITLES; onShowAudioDialog() }, painter = subs,
                    up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer
                )
                if (uiState.audioTracks.isNotEmpty()) RowButton(
                    // The language heard now is its name.
                    uiState.audioTracks.firstOrNull { it.isSelected }?.let { lexiaLanguage(it.language) }?.let { "$it ses" } ?: "Ses",
                    { LeXiaPanels.side = LeXiaPanels.Side.SOUND; onShowAudioDialog() }, painter = sound,
                    up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer
                )
                RowButton("Görüntü", { morePage = 2; moreOpen = true }, painter = aspect, up = barTarget, onDown = onHideControls, onFocused = {
                    // Its page is one press away: the film's bars are read now, so the list has the right fits as it opens.
                    LeXiaPictureFit.listOpen = true
                    onResetHideTimer()
                }, onLeft = { if (!moreOpen) LeXiaPictureFit.listOpen = false })
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LeXiaPictureFit.listOpen = false } }
                if (series) RowButton("Bölümler", onShowEpisodesPanel, painter = episodesIcon, up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer)
                if (showNext && !live) RowButton("Sonraki bölüm", onPlayNextEpisode, icon = Icons.Default.SkipNext, up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer)
                Spacer(Modifier.weight(1f))
                RowButton("Kaynak", onShowSourcesPanel, painter = sourceIcon, up = barTarget, onDown = onHideControls, onFocused = onResetHideTimer)
                RowButton(
                    "Diğer", { morePage = 0; moreOpen = true }, icon = LeXiaIcons.more, focusRequester = streamInfoFocusRequester,
                    up = if (moreOpen) moreFirst else barTarget, onDown = onHideControls, onFocused = onResetHideTimer,
                    markOnly = true, active = moreOpen, last = true, tag = if (uiState.playbackSpeed != 1f) formatSpeed(uiState.playbackSpeed) else null
                )
            }
        }

    }

    LeXiaQuestion(
        showEngineConfirm,
        title = "Diğer oynatıcıyla denensin mi?",
        words = "Görüntü ya da ses sorunluysa öteki oynatıcı düzeltebilir. Film kaldığı yerden sürer.",
        yes = "Dene",
        onYes = {
            showEngineConfirm = false
            runCatching { landing.requestFocus() }
            onSwitchPlayerEngine()
        },
        onNo = {
            showEngineConfirm = false
            runCatching { streamInfoFocusRequester.requestFocus() }
        }
    )
}

/**
 * A question over the film: two buttons, the remote on the first; Geri is "Vazgeç". (The provider's own window was
 * left empty here: the question never came, and the controls stayed for good waiting for its answer. 25 Aralık.)
 */
@Composable
private fun LeXiaQuestion(shown: Boolean, title: String, words: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) {
    AnimatedVisibility(shown, enter = fadeIn(tween(180)), exit = fadeOut(tween(140)), modifier = Modifier.zIndex(3f)) {
        val no by androidx.compose.runtime.rememberUpdatedState(onNo)
        val first = remember { FocusRequester() }
        val second = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.take() }
        androidx.compose.runtime.DisposableEffect(Unit) {
            val back = { no() }
            LeXiaRemote.back = back
            LeXiaTech.asked = true
            onDispose { LeXiaTech.asked = false; if (LeXiaRemote.back === back) LeXiaRemote.back = null }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(520.dp).lexiaPanel(28).padding(horizontal = 36.dp, vertical = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center))
                Text(
                    words,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, lineHeight = 23.sp, color = Color.White.copy(alpha = 0.72f), textAlign = TextAlign.Center),
                    modifier = Modifier.padding(top = 12.dp, bottom = 24.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    QuestionButton(yes, first, onRight = { runCatching { second.requestFocus() } }, onClick = onYes)
                    QuestionButton("Vazgeç", second, onLeft = { runCatching { first.requestFocus() } }, onClick = onNo)
                }
            }
        }
    }
}

@Composable
private fun QuestionButton(label: String, focus: FocusRequester, onLeft: () -> Unit = {}, onRight: () -> Unit = {}, onClick: () -> Unit) {
    var on by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (on) 1.06f else 1f, lexiaSpring(), label = "question")
    Box(
        Modifier
            .graphicsLayer { scaleX = grow; scaleY = grow }
            .focusRequester(focus)
            .onFocusChanged { on = it.isFocused }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                val down = k.action == KeyEvent.ACTION_DOWN
                when (k.keyCode) {
                    in OK_KEYS -> { if (down && k.repeatCount == 0) onClick(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) onLeft(); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) onRight(); true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
            }
            .focusable()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (on) Color.White else Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 30.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) Ink2 else Color.White))
    }
}

/** The name of the scene that plays ("3. sahne" when it has none). */
@Composable
private fun SceneName(time: State<PlaybackTimelineState>, scenes: List<PlayerChapter>) {
    val i by remember(time, scenes) { derivedStateOf { PlayerChapters.indexAt(scenes, time.value.currentPosition) } }
    scenes.getOrNull(i)?.let {
        Text(
            lexiaScene(it.title, i),
            style = MetaStyle.copy(color = Lime),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** The dark at the foot, all of it in one pass over the picture, and a breath of it at the top right behind the clock. */
private fun Modifier.footVeil(): Modifier = drawWithCache {
    val from = size.height - 380.dp.toPx()
    val foot = Brush.verticalGradient(
        0f to Color.Transparent, 0.3f to Ground.copy(alpha = 0.30f), 0.6f to Ground.copy(alpha = 0.72f), 0.82f to Ground.copy(alpha = 0.90f), 1f to Ground.copy(alpha = 0.96f),
        startY = from, endY = size.height
    )
    val corner = Brush.radialGradient(
        0f to Ground.copy(alpha = 0.55f), 0.5f to Ground.copy(alpha = 0.26f), 1f to Color.Transparent,
        center = Offset(size.width, 0f), radius = 260.dp.toPx()
    )
    onDrawBehind {
        drawRect(foot, Offset(0f, from), Size(size.width, size.height - from))
        drawRect(corner, Offset(size.width - 260.dp.toPx(), 0f), Size(260.dp.toPx(), 260.dp.toPx()))
    }
}

/** The app's own dark (#0B0C0E). */
private val Ground = Color(0xFF0B0C0E)

/** Times under the bar: readable from the sofa, figures of one width so they do not jitter. */
private val TimeStyle = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFeatureSettings = "tnum", shadow = OnPicture)

/** What stands under the film's logo: the episode, the year, when it ends. */
private val MetaStyle = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, shadow = OnPicture)

private fun formatSpeed(rate: Float): String =
    if (rate % 1f == 0f) "${rate.toInt()}×" else "${"%.2f".format(Locale.US, rate).trimEnd('0').trimEnd('.').replace('.', ',')}×"

/** "Normal" or "1,5×". */
private fun speedName(rate: Float): String = if (rate == 1f) "Normal" else formatSpeed(rate)

/** A floating list, as the app's own cards: dark, a thin lit edge (31 Aralık; it had the film's light in it before). */
internal fun Modifier.lexiaPanel(radius: Int = 22): Modifier {
    val round = RoundedCornerShape(radius.dp)
    return this
        .shadow(24.dp, round, ambientColor = Color.Black, spotColor = Color.Black)
        .clip(round)
        .background(PanelDark)
        .border(1.dp, Color.White.copy(alpha = 0.10f), round)
}

private val PanelDark = Color(0xF0151619)

/**
 * Under "⋯": speed (opens its own list in place), picture, scenes, info and the other player.
 * The line under the remote is a white plate with dark words, as everywhere in the player; the
 * chosen speed has a tick in lime. Geri goes back to "⋯", ◀ from the
 * speeds back to the list.
 */
@Composable
private fun LeXiaMoreMenu(
    first: FocusRequester,
    start: Int,
    aspectMode: AspectMode,
    tunneling: Boolean,
    tunneledFill: Boolean,
    onAspectMode: (AspectMode) -> Unit,
    onLeave: () -> Unit,
    speed: Float,
    /** The film's own scenes; empty: its file has none (or they are still asked for), null: live, no such line. */
    scenes: List<PlayerChapter>?,
    time: State<PlaybackTimelineState>,
    accent: Color,
    aspect: Painter,
    onSpeed: (Float) -> Unit,
    onAspect: () -> Unit,
    onScene: (Int) -> Unit,
    onSources: () -> Unit,
    onInfo: () -> Unit,
    onEngine: () -> Unit,
    onClose: () -> Unit,
    onFocused: () -> Unit
) {
    // 0: the list, 1: speeds, 2: picture fits, 3: the film's scenes.
    var page by remember(start) { mutableIntStateOf(start) }
    // One requester per row of the page shown; the chosen row's is [first] (it takes the remote).
    val pool = remember(scenes?.size) { List(maxOf(12, scenes?.size ?: 0)) { FocusRequester() } }
    // The scenes came while their page said there were none: the remote goes to the one playing now.
    LaunchedEffect(page, page == 3 && !scenes.isNullOrEmpty()) {
        first.take()
    }
    // Geri goes back one step: from the speeds (fits, scenes) to the list, from the list to "Diğer". It closed the
    // controls altogether, and the way back was ▼ ▲ ▶ OK again (25 Aralık).
    val close by androidx.compose.runtime.rememberUpdatedState(onClose)
    androidx.compose.runtime.DisposableEffect(Unit) {
        val back = { if (page != 0) page = 0 else close() }
        LeXiaRemote.back = back
        onDispose { if (LeXiaRemote.back === back) LeXiaRemote.back = null }
    }
    // Which fits change this film is known by the time their page opens, mostly.
    androidx.compose.runtime.DisposableEffect(Unit) {
        LeXiaPictureFit.listOpen = true
        onDispose { LeXiaPictureFit.listOpen = false }
    }
    // The remote left the list (to the bar, the top buttons…): the list closes, nothing stays open.
    var inside by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(inside) {
        if (!inside && entered) {
            delay(250)
            if (!inside) onLeave()
        }
    }
    val fitName = if (tunneling) stringResource(if (tunneledFill) R.string.player_aspect_stretch else R.string.player_aspect_fit)
        else stringResource(aspectMode.labelResId)
    Column(
        Modifier
            .onFocusChanged {
                inside = it.hasFocus
                if (it.hasFocus) entered = true
            }
            .width(320.dp)
            .lexiaPanel()
            .padding(8.dp)
            .animateContentSize(tween(200)),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (page == 0) {
            val leave = LeXiaPanels.leave
            val n = (if (scenes != null) 5 else 4) + (if (leave != null) 1 else 0)
            val rq = List(n) { if (it == 0) first else pool[it] }
            fun up(i: Int) = rq.getOrNull(i - 1)
            fun down(i: Int) = rq.getOrNull(i + 1)
            MenuRow(icon = LeXiaIcons.speed, label = "Hız", value = speedName(speed), accent = accent, focusRequester = rq[0],
                first = true, down = down(0), onClick = { page = 1 }, onFocused = onFocused)
            MenuRow(painter = aspect, label = "Görüntü", value = fitName, accent = accent, focusRequester = rq[1], up = up(1), down = down(1), onClick = { page = 2 }, onFocused = onFocused)
            var at = 2
            if (scenes != null) {
                val i = at++
                val have = when {
                    scenes.isNotEmpty() -> "${scenes.size}"
                    LeXiaScenes.looking.value -> "Aranıyor…"
                    else -> "Bu dosyada yok"
                }
                MenuRow(icon = LeXiaIcons.scenes, label = "Sahneler", value = have, accent = accent, focusRequester = rq[i], up = up(i), down = down(i), onClick = { page = 3 }, onFocused = onFocused)
            }
            // What plays (source, file, picture, sound) and how it goes (what is loaded, dropped frames): one card.
            val info = at++
            MenuRow(icon = LeXiaIcons.info, label = "Bilgi", value = if (LeXiaTech.shown) "Açık" else null, accent = accent, focusRequester = rq[info], up = up(info), down = down(info), onClick = onInfo, onFocused = onFocused)
            val eng = at++
            MenuRow(icon = LeXiaIcons.swap, label = "Diğer oynatıcıyla dene", accent = accent, last = leave == null, focusRequester = rq[eng], up = up(eng), down = down(eng), onClick = onEngine, onFocused = onFocused)
            if (leave != null) MenuRow(icon = LeXiaIcons.leave, label = "Beğenmedim, bırak", accent = accent, last = true, focusRequester = rq[at], up = up(at), onClick = leave, onFocused = onFocused)
        } else if (page == 3 && scenes.isNullOrEmpty()) {
            PageHeading("SAHNELER")
            Text(
                if (LeXiaScenes.looking.value) "Filmin sahneleri aranıyor…"
                else "Sahne listesi filmin dosyasından gelir, bu dosyada yok. Başka bir kaynakta olabilir.",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, lineHeight = 21.sp, color = Color.White.copy(alpha = 0.78f)),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
            )
            MenuRow(painter = rememberRawSvgPainter(R.raw.ic_player_source), label = "Başka kaynak seç", accent = accent, focusRequester = first, compact = true, first = true, last = true,
                onLeft = { page = 0 }, onClick = onSources, onFocused = onFocused)
        } else if (page == 3 && scenes != null) {
            // The film's own scenes with their times, where it is now ticked; long lists run under the glass's edge.
            PageHeading("SAHNELER")
            val chosen = remember(scenes) { PlayerChapters.indexAt(scenes, time.value.currentPosition).coerceAtLeast(0) }
            val rq = remember(scenes, first) { List(scenes.size) { if (it == chosen) first else pool[it] } }
            Column(Modifier.heightIn(max = 322.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                scenes.forEachIndexed { i, scene ->
                    MenuRow(
                        label = lexiaScene(scene.title, i),
                        value = formatTime(scene.startMs),
                        selected = i == chosen,
                        accent = accent,
                        focusRequester = rq[i],
                        up = rq.getOrNull(i - 1),
                        down = rq.getOrNull(i + 1),
                        compact = true,
                        first = i == 0,
                        last = i == scenes.lastIndex,
                        onLeft = { page = 0 },
                        onClick = { onScene(i) },
                        onFocused = onFocused
                    )
                }
            }
        } else if (page == 2) {
            // The picture's fits, each by name, the current one ticked; ◀ back to the list.
            PageHeading("GÖRÜNTÜ")
            if (tunneling) {
                // This TV plays the picture straight to the screen: only fit or fill.
                val chosen = if (tunneledFill) 1 else 0
                val rq = List(2) { if (it == chosen) first else pool[it] }
                listOf(false, true).forEachIndexed { i, fill ->
                    MenuRow(
                        label = stringResource(if (fill) R.string.player_aspect_stretch else R.string.player_aspect_fit),
                        selected = fill == tunneledFill,
                        accent = accent,
                        focusRequester = rq[i],
                        up = rq.getOrNull(i - 1),
                        down = rq.getOrNull(i + 1),
                        compact = true,
                        first = i == 0,
                        last = i == 1,
                        onLeft = { page = 0 },
                        onClick = { if (fill != tunneledFill) onAspect() },
                        onFocused = onFocused
                    )
                }
            } else {
                // Only what changes this film. As it was when the page opened: a line gone under the remote would close the list.
                val modes = remember { LeXiaPictureFit.fits(aspectMode) }
                if (LeXiaPictureFit.full.value) Text(
                    "Bu filmde siyah bant yok, ekran zaten dolu.",
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, lineHeight = 21.sp, color = Color.White.copy(alpha = 0.78f)),
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)
                )
                val rq = List(modes.size) { if (modes[it] == aspectMode) first else pool[it] }
                modes.forEachIndexed { i, mode ->
                    MenuRow(
                        label = stringResource(mode.labelResId),
                        selected = mode == aspectMode,
                        accent = accent,
                        focusRequester = rq[i],
                        up = rq.getOrNull(i - 1),
                        down = rq.getOrNull(i + 1),
                        compact = true,
                        first = i == 0,
                        last = i == modes.lastIndex,
                        onLeft = { page = 0 },
                        onClick = { onAspectMode(mode) },
                        onFocused = onFocused
                    )
                }
            }
        } else {
            PageHeading("HIZ")
            val chosen = PLAYBACK_SPEEDS.indices.minByOrNull { abs(PLAYBACK_SPEEDS[it] - speed) } ?: 3
            val rq = List(PLAYBACK_SPEEDS.size) { if (it == chosen) first else pool[it] }
            PLAYBACK_SPEEDS.forEachIndexed { i, rate ->
                MenuRow(
                    label = speedName(rate),
                    selected = i == chosen,
                    accent = accent,
                    focusRequester = rq[i],
                    up = rq.getOrNull(i - 1),
                    down = rq.getOrNull(i + 1),
                    compact = true,
                    first = i == 0,
                    last = i == PLAYBACK_SPEEDS.lastIndex,
                    onLeft = { page = 0 },
                    onClick = { onSpeed(rate) },
                    onFocused = onFocused
                )
            }
        }
    }
}

/** The remote to here at once; a list not laid out yet is asked again a few times. */
internal suspend fun FocusRequester.take() {
    repeat(8) {
        if (runCatching { requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) return
        delay(30)
    }
}

/** Over a list opened from "Diğer": its name, and that ◀ goes back. */
@Composable
private fun PageHeading(text: String) {
    Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(LeXiaIcons.chevronBack, null, tint = Dim, modifier = Modifier.size(14.dp))
        Text(
            text,
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Dim),
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

/** A scene's name; one the file's maker only numbered ("Chapter 05", "00:15:00.000") is "5. sahne". */
internal fun lexiaScene(title: String?, index: Int): String =
    title?.trim()?.takeUnless { it.isEmpty() || NUMBERED.matches(it) } ?: "${index + 1}. sahne"

private val NUMBERED = Regex("""(?i)(?:chapter|chapitre|kapitel|cap[ií]tulo|capitolo|scene|sahne|b[öo]l[üu]m|part)?[\s._#-]*\d*|[\d:.,]+""")

@Composable
internal fun MenuRow(
    icon: ImageVector? = null,
    painter: Painter? = null,
    label: String,
    value: String? = null,
    selected: Boolean = false,
    accent: Color,
    focusRequester: FocusRequester? = null,
    compact: Boolean = false,
    first: Boolean = false,
    last: Boolean = false,
    onUp: (() -> Unit)? = null,
    onLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
    /** The rows above and below: ▲ ▼ go there and never leave the list (TV, 1 Aralık: ▲ closed it). */
    up: FocusRequester? = null,
    down: FocusRequester? = null,
    /** Icon badges after the name (the sound's "ATMOS 5.1"); given whether the row is chosen. */
    badge: (@Composable (focused: Boolean) -> Unit)? = null,
    onClick: () -> Unit,
    onFocused: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Color.White else Color.Transparent, tween(120), label = "mrow")
    val fg = if (focused) Ink2 else Color.White.copy(alpha = 0.92f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 42.dp else 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                if (k.action != KeyEvent.ACTION_DOWN) {
                    return@onPreviewKeyEvent k.action == KeyEvent.ACTION_UP && k.keyCode in OK_KEYS
                }
                when (k.keyCode) {
                    in OK_KEYS -> { if (k.repeatCount == 0) onClick(); true }
                    KeyEvent.KEYCODE_DPAD_UP -> when {
                        onUp != null -> { onUp(); true }
                        up != null -> { runCatching { up.requestFocus() }; true }
                        first -> true
                        else -> false
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> when {
                        down != null -> { runCatching { down.requestFocus() }; true }
                        else -> last
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { onLeft?.invoke(); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { onRight?.invoke(); true }
                    else -> false
                }
            }
            .focusable()
            .padding(horizontal = 14.dp)
    ) {
        when {
            painter != null -> Icon(painter, null, tint = fg, modifier = Modifier.size(20.dp))
            icon != null -> Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        }
        Text(
            label,
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (icon != null || painter != null) 12.dp else 4.dp)
        )
        badge?.let { Box(Modifier.padding(start = 10.dp, end = 10.dp)) { it(focused) } }
        if (value != null) {
            Text(value, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = fg.copy(alpha = 0.62f)), maxLines = 1)
        }
        if (selected) {
            Icon(
                LeXiaIcons.check, "Seçili", tint = if (focused) Ink2 else accent,
                modifier = Modifier.padding(start = if (value != null) 10.dp else 0.dp).size(18.dp)
            )
        }
    }
}

/** The picture's new fit ("Ekrana sığdır"…), in LeXia's glass instead of a black pill. */
@Composable
internal fun LeXiaAspectChip(text: String) {
    val aspect = rememberRawSvgPainter(R.raw.ic_player_aspect_ratio)
    Row(
        Modifier
            .lexiaPanel(radius = 24)
            .padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(aspect, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(
            text,
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
            modifier = Modifier.padding(start = 12.dp)
        )
        // Nothing changes at once: said why (the film's bars are being read, or it has none), not "broken".
        val note = when {
            LeXiaPictureFit.measuring.value -> "Siyah bantlar ölçülüyor"
            LeXiaPictureFit.sameAsBefore.value -> "Bu film ekranı zaten dolduruyor"
            else -> null
        }
        if (note != null) Text(
            "·  $note",
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.7f)),
            modifier = Modifier.padding(start = 10.dp)
        )
    }
}

/** A source's name as LeXia writes it: its first line, without the picture's height and without the provider's own name. */
internal fun lexiaSource(name: String?): String? = name?.lineSequence()?.firstOrNull { it.isNotBlank() }
    ?.replace(Regex("""(?i)\s*[-–|·]\s*(\d{3,4}p|4k|2160p).*$"""), "")
    ?.replace(Regex("""(?i)\bnuvio\b\s*[-–|·:]?\s*"""), "")
    ?.trim()?.takeIf { it.isNotEmpty() }

/** The new source's name for a moment, on the glass and in the place of the picture fit's; [name] null: gone. */
@Composable
internal fun LeXiaSourceChip(name: String?, skipped: Boolean = false) {
    var last by remember { mutableStateOf("") }
    if (name != null) last = name
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { AnimatedVisibility(
        name != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(260)), modifier = Modifier.padding(top = 80.dp)
    ) {
        Row(
            Modifier.lexiaPanel(radius = 24).padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (skipped) Icon(androidx.compose.material.icons.Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(20.dp))
            else Icon(rememberRawSvgPainter(R.raw.ic_player_source), null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text(
                if (skipped) last else "Kaynak: $last", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 420.dp)
            )
        }
    } }
}

/** While skipping with the controls hidden: the controls' own bar and times, where they stand there too. */
@Composable
internal fun LeXiaSeekOverlay(viewModel: PlayerViewModel, chapters: List<PlayerChapter>, @Suppress("UNUSED_PARAMETER") playbackSpeed: Float) {
    val accent = lexiaAccent()
    val time = viewModel.playbackTimeline.collectAsState()
    val marks = barMarks(viewModel, time)
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            .padding(start = FootSide, end = FootSide, top = 64.dp, bottom = BarFoot)
    ) {
        BarTimes(time) { LeXiaBar(time, chapters, accent, true, { t -> formatTime(t.currentPosition) }, marks = marks, modifier = it) }
    }
}

/**
 * Paused (31 Aralık): over the darkened film, at the lower left, its logo, when it ends, what plays and its story; the
 * bar stands where the controls have it. The remote brings the controls back. After a while the film's own picture
 * comes in behind the same words, which then move a little now and then so nothing stays burnt on the screen.
 */
@Composable
internal fun LeXiaPauseOverlay(
    visible: Boolean,
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier
) {
    // Paused a while: LeXia's own still screen instead of the TV's screen saver (TV, 25 Kasım). The screen stays on
    // for it, at most AMBIENT_FOR_MS, after which LeXia's screensaver comes (the launcher's PageSaver), or the TV may
    // sleep as usual.
    var ambient by remember { mutableStateOf(false) }
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(visible) {
        ambient = false
        if (!visible) return@LaunchedEffect
        view.keepScreenOn = true
        delay(AMBIENT_AFTER_MS)
        ambient = true
        delay(AMBIENT_FOR_MS)
        view.keepScreenOn = false
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { view.keepScreenOn = false } }
    androidx.compose.runtime.SideEffect { if (!visible && view.keepScreenOn) view.keepScreenOn = false }
    AnimatedVisibility(visible, enter = fadeIn(tween(600)), exit = fadeOut(tween(220)), modifier = modifier) {
        // How far the long screen has come; read as it is drawn.
        val long = animateFloatAsState(
            if (ambient) 1f else 0f,
            tween(if (ambient) 2200 else 300, easing = FastOutSlowInEasing),
            label = "toAmbient"
        )
        val comes by remember { derivedStateOf { long.value > 0f } }
        var corner by remember { mutableIntStateOf(0) }
        LaunchedEffect(ambient) {
            corner = 0
            while (ambient) {
                delay(4 * 60_000L)
                corner = (corner + 1) % 4
            }
        }
        val shift by animateFloatAsState(if (corner % 2 == 0) 0f else 24f, tween(3000), label = "shift")
        val lift by animateFloatAsState(if (corner < 2) 0f else 20f, tween(3000), label = "lift")
        val series = uiState.currentSeason != null && uiState.currentEpisode != null
        val time = viewModel.playbackTimeline.collectAsState()
        Box(Modifier.fillMaxSize()) {
            if (comes) PausePicture(uiState.backdrop, Modifier.graphicsLayer { alpha = long.value })
            Box(Modifier.fillMaxSize().pauseVeil())
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = shift.dp.toPx(); translationY = -lift.dp.toPx() }) {
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = FootSide, bottom = BarFoot + BarTall + 20.dp)
                        .widthIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Eyebrow("DURAKLATILDI")
                    PauseLogo(uiState.logo, if (series) uiState.contentName ?: uiState.title else uiState.title, TextAlign.Start)
                    // The end time moves on while paused: read again every quarter minute.
                    val minute by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
                        while (true) {
                            delay(15_000)
                            value = System.currentTimeMillis()
                        }
                    }
                    val rest = time.value.let { t ->
                        val left = (t.duration - t.currentPosition).coerceAtLeast(0L)
                        if (t.duration > 0L && minute > 0L) "${lexiaSpan(left)} kaldı  ·  bitiş ${endTime(LocalContext.current, left, uiState.playbackSpeed)}" else ""
                    }
                    val what = if (series) "${uiState.currentSeason}. Sezon ${uiState.currentEpisode}. Bölüm" +
                        (LeXiaEpisodeWords.name(uiState.currentSeason, uiState.currentEpisode, uiState.currentEpisodeTitle)?.let { "  ·  $it" } ?: "")
                        else uiState.releaseYear.orEmpty()
                    Text(
                        listOf(what, rest).filter { it.isNotBlank() }.joinToString("  ·  "),
                        style = MetaStyle, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    // What plays, as LeXia's icon badges (17 Aralık); read once per pause.
                    val quality = remember { lexiaQuality(viewModel.playerMediaInfo()) }
                    if (quality.isNotEmpty()) Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) { quality.forEach { LeXiaQualityBadge(it) } }
                    // LeXia's own Turkish story of this film or episode; the player's own may be English
                    // (TV, 30 Kasım). With no Turkish story, none rather than an English one.
                    val ownFor = if (series) "${uiState.currentSeason}:${uiState.currentEpisode}" else ""
                    // The player may have gone on to the next episode by itself: that one's own, when the list knew it.
                    val story = LeXiaCinema.description.takeIf { it.isNotBlank() && LeXiaCinema.descriptionOf == ownFor }
                        ?: if (series) LeXiaEpisodeWords.story(uiState.currentSeason, uiState.currentEpisode, null) else null
                    story?.let {
                        Text(
                            it,
                            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White, lineHeight = 17.5.sp, shadow = OnPicture),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 400.dp)
                        )
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(start = FootSide, end = FootSide, bottom = BarFoot)) {
                    BarTimes(time) { LeXiaBar(time, uiState.chapters, lexiaAccent(), false, null, modifier = it) }
                }
                Text("OK: devam et", style = PauseHint, modifier = Modifier.align(Alignment.BottomStart).padding(start = FootSide, bottom = FootBottom + 9.dp))
            }
        }
    }
}

private val Bars = listOf(Triple(0f, 9f, 6f), Triple(5.3f, 4f, 16f), Triple(10.7f, 8f, 8f), Triple(16f, 2f, 20f), Triple(21.4f, 9f, 6f))

/** The small line over a film's name, after the lime bars, as on the home screen. */
@Composable
private fun Eyebrow(words: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(13.5.dp, 9.dp).drawBehind {
            // The home screen's ic_bars, on its 24 grid.
            for ((x, y, h) in Bars) drawRect(Lime, Offset(size.width * x / 24f, size.height * y / 24f), Size(size.width * 2.6f / 24f, size.height * h / 24f))
        })
        Text(words, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.6.sp, color = Color.White, shadow = OnPicture))
    }
}

/** The dark over a paused film: all of it a little, the lower left and the foot more, where the words stand. */
private fun Modifier.pauseVeil(): Modifier = drawWithCache {
    val left = Brush.horizontalGradient(0f to Ground.copy(alpha = 0.88f), 0.28f to Ground.copy(alpha = 0.70f), 0.6f to Ground.copy(alpha = 0.18f), 0.8f to Color.Transparent)
    val foot = Brush.verticalGradient(0.45f to Color.Transparent, 0.75f to Ground.copy(alpha = 0.62f), 1f to Ground.copy(alpha = 0.95f))
    onDrawBehind {
        drawRect(left)
        drawRect(foot)
    }
}

private const val AMBIENT_AFTER_MS = 90_000L
private const val AMBIENT_FOR_MS = 45 * 60_000L

/** The pause screen's whole time; after it LeXia's screensaver comes, or the TV's own with that off. */
internal const val PAUSE_SCREEN_MS = AMBIENT_AFTER_MS + AMBIENT_FOR_MS


private val PauseHint = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.72f), shadow = OnPicture)

/** The film's own picture behind a long pause, in place of the frame it was stopped on. */
@Composable
private fun PausePicture(backdrop: String?, modifier: Modifier) {
    // The picture breathes twice (under three minutes), then rests: a film paused for hours kept the TV
    // drawing the whole screen on every frame.
    val zooming = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(Unit) {
        repeat(2) {
            zooming.animateTo(1.08f, tween(40_000))
            zooming.animateTo(1f, tween(40_000))
        }
    }
    Box(modifier.fillMaxSize().background(Ground)) {
        if (!backdrop.isNullOrBlank()) {
            // The whole screen for minutes on end: as sharp as the film page's (it was the opening's 1280 one, stretched).
            val wide = androidx.compose.ui.platform.LocalResources.current.displayMetrics.widthPixels
            var picture by remember(backdrop) { mutableStateOf(lexiaFullScreen(backdrop, wide)) }
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(picture).crossfade(true).build(),
                contentDescription = null,
                onError = { picture = backdrop },
                contentScale = ContentScale.Crop,
                alignment = Alignment.CenterEnd,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = zooming.value; scaleY = zooming.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f) }
            )
        }
    }
}

/** The pause screen's logo; the name when there is none. */
@Composable
private fun PauseLogo(logo: String?, title: String, textAlign: TextAlign) {
    var failed by remember(logo) { mutableStateOf(logo.isNullOrBlank()) }
    if (!failed) {
        val context = LocalContext.current
        AsyncImage(
            model = remember(logo) { lexiaLogo(context, logo) },
            contentDescription = title,
            contentScale = LogoFit,
            modifier = Modifier.heightIn(max = 84.dp).widthIn(max = 300.dp),
            onError = { failed = true }
        )
    } else {
        Text(
            title,
            style = cinemaTitle(36f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = Modifier.widthIn(max = 460.dp)
        )
    }
}

/**
 * LeXia's look in place of Nuvio's PostPlayOverlay (same arguments, plus [onDismissAutoPlay]): a
 * glass card at the bottom right with the next episode's still (a ring counting down over it), its
 * season, number and name, and what is happening; "İzle" in the film's colour and "Jeneriği izle"
 * (the card goes, the end plays on). "Hâlâ izliyor musun?" in the same card: "Devam et" · "Çık".
 * The chosen button is white with dark words, as everywhere in the player.
 */
@Composable
internal fun LeXiaPostPlayOverlay(
    mode: PostPlayMode?,
    controlsVisible: Boolean,
    blurUnwatchedEpisodes: Boolean,
    nextEpisodeFocusRequester: FocusRequester,
    progressBarFocusRequester: FocusRequester?,
    leftFocusRequester: FocusRequester?,
    onPlayNext: () -> Unit,
    onContinueStillWatching: () -> Unit,
    onDismissStillWatching: () -> Unit,
    modifier: Modifier = Modifier,
    onDismissAutoPlay: () -> Unit = {},
) {
    val accent = lexiaAccent()
    // The last card stays drawn while it slides away.
    var shown by remember { mutableStateOf(mode) }
    if (mode != null) shown = mode
    AnimatedVisibility(
        mode != null,
        enter = fadeIn(tween(220)) + slideInVertically(tween(280)) { it / 3 },
        exit = fadeOut(tween(160)),
        modifier = modifier
    ) {
        val current = shown ?: return@AnimatedVisibility
        val next = current.nextEpisode
        val still = current is PostPlayMode.StillWatching
        val auto = current as? PostPlayMode.AutoPlay
        val playable = auto?.nextEpisode?.hasAired == true
        val secondFocus = remember { FocusRequester() }
        var placed by remember(still, controlsVisible) { mutableStateOf(false) }
        // The player keeps ◀ ▶ for going through the film: ▶ never came to "Jeneriği izle".
        var onFirst by remember { mutableStateOf(false) }
        var onSecond by remember { mutableStateOf(false) }
        if (playable) androidx.compose.runtime.DisposableEffect(Unit) {
            val mine: (Boolean) -> Boolean = { right ->
                when {
                    right && onFirst -> { runCatching { secondFocus.requestFocus() }; true }
                    right -> onSecond
                    onSecond -> { runCatching { nextEpisodeFocusRequester.requestFocus() }; true }
                    // ◀ on the first one still goes back in the film.
                    else -> false
                }
            }
            LeXiaRemote.card = mine
            onDispose { if (LeXiaRemote.card === mine) LeXiaRemote.card = null }
        }
        // An episode without a picture of its own has the series' picture, not an empty card.
        val picture = next.thumbnail?.takeIf { it.isNotBlank() } ?: LeXiaPanels.player?.uiState?.value?.backdrop?.takeIf { it.isNotBlank() }
        // How far the countdown has gone: its first value is the whole ring.
        val count = auto?.countdownSec ?: (current as? PostPlayMode.StillWatching)?.countdownSec
        var total by remember(next.videoId) { mutableStateOf(0) }
        if (count != null && count > total) total = count
        val context = androidx.compose.ui.platform.LocalContext.current
        val name = if (next.isOtherType) next.title
            else "${next.season}. Sezon ${next.episode}. Bölüm" + LeXiaEpisodeWords.name(next.season, next.episode, next.title)?.let { " · $it" }.orEmpty()
        val status = when {
            still -> count?.let { "$it sn içinde duracak" }
            !next.hasAired -> lexiaAirDay(next.released)?.let { "Yeni bölüm $it" } ?: next.unairedMessage
            auto?.searching == true -> "Kaynak aranıyor…"
            !auto?.sourceName.isNullOrBlank() && count != null -> "${auto?.sourceName} ile $count sn içinde başlıyor"
            else -> null
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .width(if (picture != null) 720.dp else 480.dp)
                .lexiaPanel(26)
                .padding(16.dp)
        ) {
            if (picture != null) {
                Box(Modifier.size(width = 224.dp, height = 126.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1C22))) {
                    val request = remember(picture, blurUnwatchedEpisodes) {
                        coil3.request.ImageRequest.Builder(context).data(picture).apply {
                            if (blurUnwatchedEpisodes) transformations(com.nuvio.tv.ui.util.BlurTransformation())
                        }.build()
                    }
                    coil3.compose.AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (count != null && total > 0) {
                        val left = count.toFloat() / total
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(40.dp)
                                .drawBehind {
                                    drawCircle(Color.Black.copy(alpha = 0.72f))
                                    drawCircle(Color.White.copy(alpha = 0.22f), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                                    drawArc(
                                        accent, -90f, 360f * left, false,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                    )
                                }
                        ) {
                            Text(count.toString(), style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White))
                        }
                    }
                }
                Spacer(Modifier.width(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (still) "HÂLÂ İZLİYOR MUSUN?" else if (!next.hasAired) "YETİŞTİN" else "SONRAKİ BÖLÜM",
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Dim)
                )
                Text(
                    name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White),
                    modifier = Modifier.padding(top = 6.dp)
                )
                if (status != null) Text(
                    status,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // "40 sn içinde duracak" is what the question is about; on the other cards the episode's end is.
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = if (still) FontWeight.SemiBold else FontWeight.Medium, color = Color.White.copy(alpha = if (still) 0.92f else 0.66f)),
                    modifier = Modifier.padding(top = 4.dp)
                )
                // "Bir bölüm daha?" is answered at a glance: when it would be over.
                val ends = remember(next.videoId) { if (next.hasAired && !next.isOtherType) com.nuvio.tv.LeXiaCinema.nextEnds(next.season, next.episode) else null }
                if (ends != null) Text(
                    ends,
                    maxLines = 1,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = if (still) FontWeight.Medium else FontWeight.SemiBold, color = Color.White.copy(alpha = if (still) 0.66f else 0.86f)),
                    modifier = Modifier.padding(top = 4.dp)
                )
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val firstLabel = when {
                        still -> "Devam et"
                        playable -> "İzle"
                        else -> "Kapat"
                    }
                    val firstAction = when {
                        still -> onContinueStillWatching
                        playable -> onPlayNext
                        else -> onDismissAutoPlay
                    }
                    PostPlayButton(
                        label = firstLabel,
                        filled = still || playable,
                        play = still || playable,
                        accent = accent,
                        focusRequester = nextEpisodeFocusRequester,
                        right = secondFocus,
                        down = progressBarFocusRequester,
                        left = leftFocusRequester,
                        onFocus = { onFirst = it },
                        onClick = firstAction,
                        modifier = Modifier.onPlaced {
                            if (!placed && (still || !controlsVisible)) {
                                placed = true
                                runCatching { nextEpisodeFocusRequester.requestFocus() }
                            }
                        }
                    )
                    if (still || playable) PostPlayButton(
                        label = if (still) "Çık" else "Jeneriği izle",
                        filled = false,
                        play = false,
                        accent = accent,
                        focusRequester = secondFocus,
                        left = nextEpisodeFocusRequester,
                        down = progressBarFocusRequester,
                        onFocus = { onSecond = it },
                        onClick = if (still) onDismissStillWatching else onDismissAutoPlay
                    )
                }
            }
        }
    }
}

/**
 * "Salı, 22 Aralık" (or "yarın", "bugün") for an episode's air date ("2026-12-22…"): said on the
 * card when the episode that ended was the last one out (haftalık dizi, 16 Aralık).
 */
internal fun lexiaAirDay(released: String?): String? {
    val day = released?.trim()?.take(10)?.takeIf { it.length == 10 } ?: return null
    val utc = java.util.TimeZone.getTimeZone("UTC")
    val read = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply { timeZone = utc }
    val at = runCatching { read.parse(day) }.getOrNull() ?: return null
    val today = runCatching { read.parse(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())) }.getOrNull() ?: return null
    val days = Math.round((at.time - today.time) / 86_400_000.0).toInt()
    val tr = java.util.Locale.forLanguageTag("tr-TR")
    return when {
        days <= 0 -> "bugün"
        days == 1 -> "yarın"
        else -> java.text.SimpleDateFormat(if (days < 7) "EEEE" else "d MMMM EEEE", tr).apply { timeZone = utc }.format(at)
    }
}

@Composable
private fun PostPlayButton(
    label: String,
    filled: Boolean,
    play: Boolean,
    accent: Color,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    right: FocusRequester? = null,
    left: FocusRequester? = null,
    down: FocusRequester? = null,
    onFocus: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val fg = if (focused) Ink2 else if (filled) OnLime else Color.White
    val grow by animateFloatAsState(if (focused) 1.06f else 1f, tween(160), label = "ppgrow")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .scale(grow)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .then(
                when {
                    focused -> Modifier.background(Color.White)
                    filled -> Modifier.background(Brush.horizontalGradient(listOf(accent, accent)))
                    else -> Modifier.background(Glass)
                }
            )
            .border(if (focused) 0.dp else 1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
            .focusRequester(focusRequester)
            .focusProperties {
                right?.let { this.right = it }
                left?.let { this.left = it }
                down?.let { this.down = it }
            }
            .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                if (k.keyCode !in OK_KEYS) return@onPreviewKeyEvent false
                if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) onClick()
                true
            }
            .focusable()
            .padding(start = if (play) 20.dp else 24.dp, end = 24.dp)
    ) {
        if (play) {
            Icon(Icons.Default.PlayArrow, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = fg))
    }
}

/** A real episode name, or null for a stand-in ("Episode 1", "Bölüm 1"): the season and episode already say that. */
private val standInEpisode = Regex("^(\\d+\\.\\s*)?(bölüm|episode|episodio|épisode|folge)(\\s*\\d+)?$", RegexOption.IGNORE_CASE)

internal fun realEpisodeTitle(title: String?): String? =
    title?.trim()?.takeIf { it.isNotEmpty() && !standInEpisode.matches(it) && !it.equals("TBA", true) && !it.equals("TBD", true) }

/** A name with no logo, as on the home screen and the film page (31 Aralık): Manrope at its heaviest, close together. */
internal fun cinemaTitle(size: Float): TextStyle = TextStyle(
    fontFamily = LeXiaFonts.Inter,
    fontSize = size.sp,
    fontWeight = FontWeight.ExtraBold,
    color = Color.White,
    letterSpacing = (size * -0.045f).sp,
    lineHeight = (size * 1.05f).sp,
    shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 2f), 28f)
)

/**
 * "İzlemeye devam?" at the end of an episode ("Sonraki bölüme geçiş: Ben seçince"), on LeXia's
 * glass in place of NextEpisodeEndPromptOverlay (same arguments): the next episode's picture
 * behind, its season, number and name, and two round buttons (15 Aralık, kullanıcı "yap").
 */
@Composable
internal fun LeXiaEndPrompt(
    nextEpisode: NextEpisodeInfo,
    onContinue: () -> Unit,
    onReturnToDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = lexiaAccent()
    val play = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(nextEpisode.videoId) {
        focusManager.clearFocus(force = true)
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
        runCatching { play.requestFocus() }
    }
    Box(modifier.fillMaxSize().background(Color.Black).zIndex(3f)) {
        if (!nextEpisode.thumbnail.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(nextEpisode.thumbnail).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.5f
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Black.copy(alpha = 0.55f), Color.Transparent))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 72.dp, end = 72.dp).widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "SIRADAKİ BÖLÜM",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.8.sp, color = accent)
            )
            if (!nextEpisode.isOtherType) {
                Text(
                    "${nextEpisode.season}. Sezon  ·  ${nextEpisode.episode}. Bölüm",
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.78f))
                )
            }
            val name = if (nextEpisode.isOtherType) nextEpisode.title else LeXiaEpisodeWords.name(nextEpisode.season, nextEpisode.episode, nextEpisode.title)
            if (!name.isNullOrBlank()) {
                Text(
                    name,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = (-0.3).sp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            (if (nextEpisode.isOtherType) nextEpisode.overview?.takeIf { it.isNotBlank() } else LeXiaEpisodeWords.story(nextEpisode.season, nextEpisode.episode, nextEpisode.overview))?.let {
                Text(
                    it,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, color = Color.White.copy(alpha = 0.66f), lineHeight = 23.sp),
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PostPlayButton("Oynat", filled = true, play = true, accent = accent, focusRequester = play, onClick = onContinue, right = back)
                PostPlayButton("Dizi sayfasına dön", filled = false, play = false, accent = accent, focusRequester = back, onClick = onReturnToDetails, left = play)
            }
        }
    }
}

/**
 * The film would not open and LeXia's rescue could not help: LeXia's glass over the player's own
 * error screen, in plain words. The remote is held by the player screen ([chosen] is which button
 * is lit); "Başka kaynak" goes back to the source page with the failure, as the player's own did.
 */
@Composable
internal fun LeXiaErrorCard(
    message: String, backdrop: String?, chosen: Int, labels: List<String>,
    title: String = "Bu kaynak açılmadı",
    says: String = "Bağlantı ya da kaynağın kendisi yanıt vermedi. Başka bir kaynak genellikle sorunsuz açılır."
) {
    val accent = lexiaAccent()
    Box(Modifier.fillMaxSize().background(Color.Black).zIndex(4f)) {
        if (!backdrop.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(backdrop).size(480, 270)
                    .transformations(com.nuvio.tv.ui.util.BlurTransformation(10)).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.4f
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))))
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 640.dp).lexiaPanel(28).padding(horizontal = 40.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                title,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center)
            )
            Text(
                says,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, color = Color.White.copy(alpha = 0.72f), textAlign = TextAlign.Center, lineHeight = 23.sp)
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                labels.forEachIndexed { i, label ->
                    val on = i == chosen
                    val grow by animateFloatAsState(if (on) 1.06f else 1f, tween(160), label = "errgrow")
                    Box(
                        Modifier
                            .scale(grow)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                when {
                                    on -> Brush.horizontalGradient(listOf(Color.White, Color.White))
                                    i == 0 -> Brush.horizontalGradient(listOf(accent, accent))
                                    else -> Brush.horizontalGradient(listOf(Glass, Glass))
                                }
                            )
                            .border(if (on) 0.dp else 1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                            .padding(horizontal = 26.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) Ink2 else if (i == 0) OnLime else Color.White))
                    }
                }
            }
            val detail = message.trim().lineSequence().firstOrNull { it.isNotBlank() }?.take(140)
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, color = Color.White.copy(alpha = 0.38f), textAlign = TextAlign.Center),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

/**
 * The credits of an episode with no next one to offer (the series' last episode, or the last one
 * out): LeXia's card when they begin, as the next-episode card would, with "Çık" and "Jeneriği izle"
 * (TV, 20 Aralık: "jeneriği yakalayamadı", the credits ran to the end and only then the player closed).
 * The credits begin where the credits data says, else at the next-episode card's own moment
 * (Ayarlar: 97 % by default, or minutes before the end).
 *
 * The remote (20 Aralık denetimi): the card takes the focus only while nothing else wants it
 * ([mayTakeFocus]: the controls are hidden and no "Girişi atla" button is up), and an OK in the
 * first moment after it took the focus does nothing (it was meant for the film, not for "Çık").
 * Geri on the card closes the card only ([LeXiaCreditsBack], from LeXiaPlayerActivity); the focus
 * goes back to [returnFocus].
 */
@Composable
internal fun LeXiaCreditsCard(
    viewModel: PlayerViewModel,
    series: Boolean,
    hasNext: Boolean,
    otherCardShowing: Boolean,
    outroNow: Boolean,
    title: String,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    mayTakeFocus: Boolean = true,
    returnFocus: FocusRequester? = null,
) {
    // The film's own place for the remote: also for "Girişi atla", which is not told it.
    androidx.compose.runtime.SideEffect { LeXiaRemote.film = returnFocus }
    val time = viewModel.playbackTimeline.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    // The setting is read off the main thread (it waits on the settings file): 97 % until it is known.
    val at by androidx.compose.runtime.produceState(97) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.nuvio.tv.LeXiaNuvio.nextEpisodeCard(context) }.getOrDefault(97)
        }
    }
    var dismissed by remember(title) { mutableStateOf(false) }
    // Asked of the time only for what changes the card, not at every tick.
    val atEnd by remember(outroNow, at) {
        derivedStateOf {
            val length = time.value.duration
            val pos = time.value.currentPosition
            !time.value.isLive && length > 10 * 60_000L && pos < length && (outroNow || if (at < 0) length - pos <= -at * 60_000L else pos >= length * at / 100)
        }
    }
    val visible = series && !hasNext && !otherCardShowing && !dismissed && atEnd
    val accent = lexiaAccent()
    val exitFocus = remember { FocusRequester() }
    val watchFocus = remember { FocusRequester() }
    var focusInside by remember { mutableStateOf(false) }
    var armedAt by remember { mutableLongStateOf(0L) }
    val close = {
        val had = focusInside
        dismissed = true
        if (had) runCatching { returnFocus?.requestFocus() }
    }
    val armed = { LeXiaCreditsBack.armed(android.os.SystemClock.uptimeMillis(), armedAt) }
    androidx.compose.runtime.DisposableEffect(visible) {
        val back: (KeyEvent) -> Boolean = { e -> LeXiaCreditsBack.onBack(focusInside, e.action, close) }
        if (visible) LeXiaCreditsBack.handler = back
        onDispose { if (LeXiaCreditsBack.handler === back) LeXiaCreditsBack.handler = null }
    }
    // The card went by itself (the next episode's card came, the film was rewound) with the focus on
    // it: the focus goes back to the player, or the remote would have nothing to move.
    LaunchedEffect(visible) {
        if (!visible && focusInside) {
            focusInside = false
            runCatching { returnFocus?.requestFocus() }
        }
    }
    AnimatedVisibility(
        visible,
        enter = fadeIn(tween(220)) + slideInVertically(tween(280)) { it / 3 },
        exit = fadeOut(tween(160)),
        modifier = modifier
    ) {
        LaunchedEffect(mayTakeFocus) {
            if (!mayTakeFocus || focusInside) return@LaunchedEffect
            // After the player's own focus moves (controls hiding) have settled.
            delay(250)
            if (runCatching { exitFocus.requestFocus() }.isSuccess) armedAt = android.os.SystemClock.uptimeMillis()
        }
        Column(
            Modifier
                .onFocusChanged { focusInside = it.hasFocus }
                .width(560.dp)
                .lexiaPanel(26)
                .padding(20.dp)
        ) {
            Text(
                "JENERİK",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Dim)
            )
            Text(
                title.ifBlank { "Bölüm bitti" },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White),
                modifier = Modifier.padding(top = 6.dp)
            )
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PostPlayButton(
                    label = "Çık",
                    filled = true,
                    play = false,
                    accent = accent,
                    focusRequester = exitFocus,
                    right = watchFocus,
                    onClick = { if (armed()) onExit() }
                )
                PostPlayButton(
                    label = "Jeneriği izle",
                    filled = false,
                    play = false,
                    accent = accent,
                    focusRequester = watchFocus,
                    left = exitFocus,
                    onClick = { if (armed()) close() }
                )
            }
        }
    }
}

/**
 * The "Jenerik" card and the remote. Geri while the card holds the focus: the card goes, the film
 * stays (asked by LeXiaPlayerActivity before the player's own Geri, which would leave the film).
 * Tested in the app's CreditsCardKeysTest.
 */
object LeXiaCreditsBack {
    /** An OK this soon after the card took the focus is not taken as a choice. */
    const val OK_GRACE_MS = 700L

    @Volatile
    var handler: ((KeyEvent) -> Boolean)? = null

    fun take(event: KeyEvent): Boolean = handler?.invoke(event) == true

    /** The card may take the focus: the controls are hidden and no "Girişi atla" button is up. */
    fun mayTakeFocus(controlsShown: Boolean, skipShown: Boolean): Boolean = !controlsShown && !skipShown

    /** An OK at [now] counts (the card took the focus at [armedAt]; 0 when it was moved to by hand). */
    fun armed(now: Long, armedAt: Long): Boolean = armedAt == 0L || now - armedAt >= OK_GRACE_MS

    /** Geri: taken only with the focus on the card; the card closes as the key comes up. */
    fun onBack(focusInside: Boolean, action: Int, close: () -> Unit): Boolean {
        if (!focusInside) return false
        if (action == KeyEvent.ACTION_UP) close()
        return true
    }
}
