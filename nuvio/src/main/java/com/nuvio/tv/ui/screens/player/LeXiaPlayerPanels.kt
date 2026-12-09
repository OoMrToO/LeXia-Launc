// LeXia's own (not Nuvio code): the player's panels in LeXia's glass.
package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.LeXiaTheme
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.theme.InterFamily
import kotlinx.coroutines.delay
import java.util.Locale

/** What LeXia's panels keep while the player runs. */
internal object LeXiaPanels {
    /** "Ses ayarları" chosen: the sound's own settings (delay, boost, night) show instead of the panel. */
    var soundSettings by mutableStateOf(false)
}

/**
 * Sound and subtitles in one LeXia glass panel, side by side: the sound tracks on the left, the
 * subtitles (off, the film's own, the add-ons') on the right, each chosen one ticked in the film's
 * colour. ◀ ▶ go between the two, OK chooses, Geri closes. Below each list the rest of their
 * settings: "Ses ayarları" (delay, boost, night mode) and, for subtitles, timing and look (the
 * full subtitle window). Opened with the player's sound event, so the player treats it as its own.
 */
@Composable
internal fun LeXiaSoundPanel(
    uiState: PlayerUiState,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val open = uiState.showAudioOverlay
    LaunchedEffect(open) { if (!open) LeXiaPanels.soundSettings = false }
    val visible = open && !LeXiaPanels.soundSettings
    AnimatedVisibility(visible, enter = fadeIn(tween(160)), exit = fadeOut(tween(140)), modifier = modifier) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
    }
    AnimatedVisibility(
        visible,
        enter = fadeIn(tween(180)) + slideInHorizontally(tween(240)) { it / 10 },
        exit = fadeOut(tween(140)),
        modifier = modifier
    ) {
        Box(Modifier.fillMaxSize().padding(28.dp)) {
            SoundPanelBody(uiState, onEvent, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun SoundPanelBody(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, modifier: Modifier) {
    val accent = remember { lexiaAccent() }
    val audio = uiState.serverAudioTracks.ifEmpty { uiState.audioTracks }
    val audioChosen = uiState.serverAudioTracks.firstOrNull { it.isSelected }?.index ?: uiState.selectedAudioTrackIndex
    val subChosen = if (uiState.serverSubtitleTracks.isEmpty()) uiState.selectedSubtitleTrackIndex
        else uiState.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
    val chosenAddon = uiState.selectedAddonSubtitle
    // One row per language (and forced or not) for the film's own, one per language and add-on for
    // the rest: repeats of the same choice only lengthen the list. The chosen one always stays.
    val subs = onePerKind(uiState.serverSubtitleTracks.ifEmpty { uiState.subtitleTracks },
        key = { Triple(lang(it.language) ?: it.name, it.isForced, 0) }, chosen = { it.index == subChosen })
    val addon = onePerKind(uiState.addonSubtitles,
        key = { Triple(lang(it.lang), it.addonName.trim().lowercase(Locale.ROOT), 1) },
        chosen = { chosenAddon != null && chosenAddon.id == it.id && chosenAddon.url == it.url })
        .sortedBy { if (isTurkish(it.lang)) 0 else 1 }
    val off = subChosen < 0 && chosenAddon == null

    // Into the chosen sound (or, with none, the chosen subtitle) as soon as the panel is there.
    val audioFirst = remember { FocusRequester() }
    val subsFirst = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(6) {
            delay(40)
            val target = if (audio.isNotEmpty()) audioFirst else subsFirst
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    val toSubs = { runCatching { subsFirst.requestFocus() }; Unit }
    val toAudio = { if (audio.isNotEmpty()) runCatching { audioFirst.requestFocus() }; Unit }

    Row(
        modifier
            .fillMaxHeight()
            .width(if (audio.isNotEmpty()) 820.dp else 440.dp)
            .lexiaPanel(28)
            .padding(horizontal = 14.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (audio.isNotEmpty()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Heading("SES")
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val chosenRow = audio.indexOfFirst { it.index == audioChosen }.coerceAtLeast(0)
                    audio.forEachIndexed { i, t ->
                        MenuRow(
                            label = soundName(t),
                            value = soundDetail(t),
                            selected = t.index == audioChosen,
                            accent = accent,
                            focusRequester = if (i == chosenRow) audioFirst else null,
                            compact = true,
                            first = i == 0,
                            onRight = toSubs,
                            onClick = { onEvent(PlayerEvent.OnSelectAudioTrack(t.index)) },
                            onFocused = {}
                        )
                    }
                }
                Line()
                MenuRow(
                    icon = LeXiaIcons.more,
                    label = "Ses ayarları",
                    value = if (uiState.audioDelayMs != 0) "${uiState.audioDelayMs} ms" else null,
                    accent = accent,
                    compact = true,
                    last = true,
                    onRight = toSubs,
                    onClick = { LeXiaPanels.soundSettings = true },
                    onFocused = {}
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Heading("ALTYAZI")
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MenuRow(
                    label = "Kapalı",
                    selected = off,
                    accent = accent,
                    focusRequester = if (off) subsFirst else null,
                    compact = true,
                    first = true,
                    onLeft = toAudio,
                    onClick = { onEvent(PlayerEvent.OnDisableSubtitles); onEvent(PlayerEvent.OnDismissTransientOverlay) },
                    onFocused = {}
                )
                subs.forEach { t ->
                    val chosen = chosenAddon == null && t.index == subChosen
                    MenuRow(
                        label = lexiaLanguage(t.language) ?: t.name.ifBlank { "Altyazı ${t.index + 1}" },
                        value = listOfNotNull("Filmin kendi", "Zorunlu".takeIf { t.isForced }).joinToString(" · "),
                        selected = chosen,
                        accent = accent,
                        focusRequester = if (chosen) subsFirst else null,
                        compact = true,
                        onLeft = toAudio,
                        onClick = { onEvent(PlayerEvent.OnSelectSubtitleTrack(t.index)); onEvent(PlayerEvent.OnDismissTransientOverlay) },
                        onFocused = {}
                    )
                }
                addon.forEach { sub ->
                    val chosen = chosenAddon != null && chosenAddon.id == sub.id && chosenAddon.url == sub.url
                    MenuRow(
                        label = lexiaLanguage(sub.lang) ?: sub.getDisplayLanguage(),
                        value = sub.addonName.takeIf { it.isNotBlank() && !it.equals(lexiaLanguage(sub.lang) ?: sub.getDisplayLanguage(), ignoreCase = true) },
                        selected = chosen,
                        accent = accent,
                        focusRequester = if (chosen) subsFirst else null,
                        compact = true,
                        onLeft = toAudio,
                        onClick = { onEvent(PlayerEvent.OnSelectAddonSubtitle(sub)); onEvent(PlayerEvent.OnDismissTransientOverlay) },
                        onFocused = {}
                    )
                }
                if (uiState.isLoadingAddonSubtitles) {
                    Text(
                        "Altyazılar aranıyor…",
                        style = TextStyle(fontFamily = InterFamily, fontSize = 14.sp, color = Dim),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
            Line()
            MenuRow(
                icon = LeXiaIcons.more,
                label = "Zamanlama ve görünüm",
                value = if (uiState.subtitleDelayMs != 0) "${uiState.subtitleDelayMs} ms" else null,
                accent = accent,
                compact = true,
                last = true,
                onLeft = toAudio,
                // The full subtitle window: timing, size, colour, position.
                onClick = { onEvent(PlayerEvent.OnShowSubtitleOverlay) },
                onFocused = {}
            )
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = TextStyle(fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Dim),
        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 10.dp)
    )
}

@Composable
private fun Line() {
    Box(
        Modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.10f))
    )
}

/** The list with one item per [key], in the first one's place: the [chosen] one if a kind has it, else the first. */
private fun <T> onePerKind(items: List<T>, key: (T) -> Any?, chosen: (T) -> Boolean): List<T> {
    val kept = LinkedHashMap<Any?, T>()
    items.forEach { item -> val k = key(item); if (k !in kept || chosen(item)) kept[k] = item }
    return items.filter { item -> kept[key(item)] === item }
}

/** A language code made comparable: "tur", "tr", "tr-TR" are one. */
private fun lang(code: String?): String? =
    code?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { lexiaLanguage(it) ?: it.substringBefore('-') }

private fun isTurkish(code: String?): Boolean = code?.trim()?.lowercase(Locale.ROOT)?.let { it == "tr" || it == "tur" || it.startsWith("tr-") || it == "turkish" } == true

/** "Türkçe", "İngilizce", else the track's own name. */
private fun soundName(t: TrackInfo): String =
    lexiaLanguage(t.language) ?: t.name.ifBlank { "Ses ${t.index + 1}" }

/** "5.1 · EAC3", "Stereo". */
private fun soundDetail(t: TrackInfo): String? {
    val channels = when (t.channelCount) {
        null, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${t.channelCount} kanal"
    }
    val codec = t.codec?.substringAfterLast('/')?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() && it.length <= 8 }
    return listOfNotNull(channels, codec).joinToString(" · ").ifBlank { null }
}

/**
 * The player's side panels (sources, episodes) on LeXia's glass: a floating dark glass plate with
 * a lit rim, set in from the screen's edges; the panel's own plate is made clear (LeXiaTheme.Glass).
 */
@Composable
internal fun LeXiaGlassSide(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(top = 24.dp, bottom = 24.dp, end = 24.dp)) {
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(520.dp).lexiaPanel(28))
        LeXiaTheme.Glass { Box(Modifier.fillMaxSize(), content = content) }
    }
}
