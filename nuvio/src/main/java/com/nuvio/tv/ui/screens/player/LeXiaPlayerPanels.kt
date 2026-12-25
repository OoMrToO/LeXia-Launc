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

    /**
     * The subtitle the viewer chose in the panel, kept by the player (TV, 10 Aralık: "ne seçersem
     * altyazı vermiyor"): the player's own automatic choice must not take it back. Null: none chosen
     * in this play. Set anew by each player.
     */
    @Volatile var subtitlePin: SubtitlePin? = null
}

/** A chosen subtitle: [key] as [lexiaSubtitleNow] says it, and how to put it on again. */
internal class SubtitlePin(val key: String, val pick: () -> Unit)

/** What subtitle is on: "off", "t:<index>" (the film's own) or "a:<id>|<url>" (an add-on's). */
internal fun lexiaSubtitleNow(state: PlayerUiState): String {
    state.selectedAddonSubtitle?.let { return "a:${it.id}|${it.url}" }
    val index = if (state.serverSubtitleTracks.isEmpty()) state.selectedSubtitleTrackIndex
        else state.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
    return if (index >= 0) "t:$index" else "off"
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
    val accent = lexiaAccent()
    // Türkçe sounds first (the film's own order kept within each).
    val audio = uiState.serverAudioTracks.ifEmpty { uiState.audioTracks }.sortedBy { if (isTurkish(it.language)) 0 else 1 }
    val audioChosen = uiState.serverAudioTracks.firstOrNull { it.isSelected }?.index ?: uiState.selectedAudioTrackIndex
    val subChosen = if (uiState.serverSubtitleTracks.isEmpty()) uiState.selectedSubtitleTrackIndex
        else uiState.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1
    val chosenAddon = uiState.selectedAddonSubtitle
    // One row per language (TV, 10 Aralık: "birden fazla Türkçe, İngilizce"): the film's own and
    // the add-ons' subtitles of a language are one row, the film's own first; forced ones apart.
    // OK on the language already on gives its next subtitle ("2/3"), for one that is out of time.
    val tracks = uiState.serverSubtitleTracks.ifEmpty { uiState.subtitleTracks }
    val rows = LinkedHashMap<String, MutableList<SubOption>>()
    tracks.forEach { t ->
        val name = lexiaLanguage(t.language) ?: t.name.ifBlank { "Altyazı ${t.index + 1}" }
        val key = (lang(t.language) ?: t.name.lowercase(Locale.ROOT)) + if (t.isForced) "|zorunlu" else ""
        rows.getOrPut(key) { mutableListOf() }.add(SubOption(
            name + if (t.isForced) " · Zorunlu" else "", "Filmin içinde", isTurkish(t.language),
            chosen = chosenAddon == null && t.index == subChosen,
            key = "t:${t.index}",
            pick = { onEvent(PlayerEvent.OnSelectSubtitleTrack(t.index)) }
        ))
    }
    uiState.addonSubtitles.forEach { sub ->
        val name = lexiaLanguage(sub.lang) ?: sub.getDisplayLanguage()
        val key = lang(sub.lang) ?: name.lowercase(Locale.ROOT)
        val from = sub.addonName.replace(Regex("(?i)\\bnuvio\\b[\\s:·|-]*"), "").trim().takeIf { it.isNotBlank() && !it.equals(name, ignoreCase = true) } ?: "Ek altyazı"
        rows.getOrPut(key) { mutableListOf() }.add(SubOption(
            name, from, isTurkish(sub.lang),
            chosen = chosenAddon != null && chosenAddon.id == sub.id && chosenAddon.url == sub.url,
            key = "a:${sub.id}|${sub.url}",
            pick = { onEvent(PlayerEvent.OnSelectAddonSubtitle(sub)) }
        ))
    }
    // Türkçe first, then the rest as they came.
    val languages = rows.values.sortedBy { if (it.first().turkish) 0 else 1 }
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
                            // The sound as an icon badge (17 Aralık); soft with "!" when this TV may not play it.
                            value = soundNote(t),
                            badge = soundBadge(t)?.let { (word, dim) -> { f: Boolean -> LeXiaQualityBadge(word, chosen = f, dim = dim, sound = true) } },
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
                    onClick = {
                        LeXiaPanels.subtitlePin = SubtitlePin("off") { onEvent(PlayerEvent.OnDisableSubtitles) }
                        onEvent(PlayerEvent.OnDisableSubtitles); onEvent(PlayerEvent.OnDismissTransientOverlay)
                    },
                    onFocused = {}
                )
                languages.forEach { options ->
                    val at = options.indexOfFirst { it.chosen }
                    val shown = options.getOrElse(at) { options.first() }
                    val count = if (at >= 0 && options.size > 1) "  ·  ${at + 1}/${options.size}" else ""
                    MenuRow(
                        label = shown.name,
                        value = shown.from + count,
                        selected = at >= 0,
                        accent = accent,
                        focusRequester = if (at >= 0) subsFirst else null,
                        compact = true,
                        onLeft = toAudio,
                        onClick = {
                            // On already: its next subtitle; otherwise the language's first (the film's own).
                            val next = options[if (at >= 0) (at + 1) % options.size else 0]
                            LeXiaPanels.subtitlePin = SubtitlePin(next.key, next.pick)
                            next.pick()
                            onEvent(PlayerEvent.OnDismissTransientOverlay)
                        },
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

/** One subtitle under its language's row: where it is from, whether it is on, how to put it on. */
private class SubOption(val name: String, val from: String, val turkish: Boolean, val chosen: Boolean, val key: String, val pick: () -> Unit)

/** A language code made comparable: "tur", "tr", "tr-TR" are one. */
private fun lang(code: String?): String? =
    code?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { lexiaLanguage(it) ?: it.substringBefore('-') }

internal fun isTurkish(code: String?): Boolean = code?.trim()?.lowercase(Locale.ROOT)?.let { it == "tr" || it == "tur" || it.startsWith("tr-") || it == "turkish" } == true

/** "Türkçe", "İngilizce", else the track's own name. */
private fun soundName(t: TrackInfo): String =
    lexiaLanguage(t.language) ?: t.name.ifBlank { "Ses ${t.index + 1}" }

/** "Dolby Digital+ 5.1" for the badge, and whether this TV may not play it; null when the codec is not told. */
private fun soundBadge(t: TrackInfo): Pair<String, Boolean>? {
    val name = com.nuvio.tv.LeXiaSound.codecName(t.codec) ?: return null
    val word = listOfNotNull(name, com.nuvio.tv.LeXiaSound.channelsName(t.channelCount)).joinToString(" ")
    val kind = com.nuvio.tv.LeXiaSound.kind(t.codec)
    return word to (kind.isNotEmpty() && com.nuvio.tv.LeXiaSound.plays(kind) == false)
}

/** Beside the name: "Sesli betimleme" or "Yorumlu" ([LeXiaMainSound]; two rows only said "Türkçe"), else what the badge leaves out. */
internal fun soundNote(t: TrackInfo): String? = LeXiaMainSound.aside(t.name)
    ?: if (com.nuvio.tv.LeXiaSound.codecName(t.codec) == null) soundDetail(t)
    else "Sesi çıkmayabilir".takeIf { soundBadge(t)?.second == true }

/** "Dolby Digital+ · 5.1", "AAC · Stereo"; marked when this TV may not play it ([com.nuvio.tv.LeXiaSound]). */
private fun soundDetail(t: TrackInfo): String? = com.nuvio.tv.LeXiaSound.detail(t.codec, t.channelCount)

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
