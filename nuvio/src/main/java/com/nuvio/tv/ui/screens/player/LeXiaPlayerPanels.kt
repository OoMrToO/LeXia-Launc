// LeXia's own (not Nuvio code): the player's panels in LeXia's glass.
package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.LeXiaTheme
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.LeXiaFonts
import kotlinx.coroutines.launch
import java.util.Locale

/** What LeXia's panels keep while the player runs. */
internal object LeXiaPanels {
    /** The provider's own page of sound settings is never shown: they are in the panel ([SoundSettings]). */
    val soundSettings = false

    /** The player on the screen, for LeXia's own lists in it and for the work on its sound. */
    @Volatile var player: PlayerRuntimeController? = null

    /** An episode chosen from the list ([LeXiaEpisodeList]): LeXia's source page opens it. */
    @Volatile var episode: ((com.nuvio.tv.domain.model.Video) -> Unit)? = null

    /** "Beğenmedim, bırak" ("Diğer"): the film closes and LeXia lets go of it. */
    @Volatile var leave: (() -> Unit)? = null

    /**
     * The subtitle the viewer chose in the panel, kept by the player (TV, 10 Aralık: "ne seçersem
     * altyazı vermiyor"): the player's own automatic choice must not take it back. Null: none chosen
     * in this play. Set anew by each player.
     */
    @Volatile var subtitlePin: SubtitlePin? = null

    /** The list of the panel a coloured key asked for (red: the subtitles, green: the sound); null: none did. */
    var side by mutableStateOf<Side?>(null)
    enum class Side { SOUND, SUBTITLES }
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
 * settings, in the same place on the same glass: "Ses ayarları" ([SoundSettings]) and "Zamanlama ve görünüm"
 * ([SubtitleSettings]). Opened with the player's sound event, so the player treats it as its own.
 */
@Composable
internal fun LeXiaSoundPanel(
    uiState: PlayerUiState,
    onEvent: (PlayerEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val open = uiState.showAudioOverlay
    AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(140)), modifier = modifier) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
    }
    AnimatedVisibility(
        open,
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
    val side = LeXiaPanels.side
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { LeXiaPanels.side = null } }
    // Which list has its settings open in its place; Geri goes back to the list, on the line it was opened from.
    var page by remember { mutableStateOf(PanelPage.LISTS) }
    val soundMore = remember { FocusRequester() }
    val subsMore = remember { FocusRequester() }
    var from by remember { mutableStateOf<FocusRequester?>(null) }
    var fromDetails by remember { mutableStateOf(false) }
    LaunchedEffect(side) {
        // (Another coloured key while the panel is open: its list, whatever stood open in its place.)
        from = null
        page = PanelPage.LISTS
        (if (audio.isNotEmpty() && side != LeXiaPanels.Side.SUBTITLES) audioFirst else subsFirst).take()
    }
    LaunchedEffect(page) { if (page == PanelPage.LISTS) from?.take() }
    if (page != PanelPage.LISTS) androidx.compose.runtime.DisposableEffect(page) {
        val back = {
            if (page == PanelPage.DETAILS) { fromDetails = true; page = PanelPage.SOUND }
            else if (page == PanelPage.LINES) page = PanelPage.SUBTITLES
            else { from = if (page == PanelPage.SOUND) soundMore else subsMore; page = PanelPage.LISTS }
        }
        LeXiaRemote.back = back
        onDispose { if (LeXiaRemote.back === back) LeXiaRemote.back = null }
    }
    // Its settings stay while the film's sound is taken up again ([com.nuvio.tv.LeXiaSoundNow]) and has no tracks for a moment.
    val sounds = audio.isNotEmpty() || page == PanelPage.SOUND || page == PanelPage.DETAILS
    val toSubs = { runCatching { subsFirst.requestFocus() }; Unit }
    val toAudio = { if (audio.isNotEmpty()) runCatching { audioFirst.requestFocus() }; Unit }

    Row(
        modifier
            // As tall as its lists are, not the whole screen's height with nothing in it (25 Aralık).
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .width(if (sounds) 820.dp else 440.dp)
            .lexiaPanel(28)
            .padding(horizontal = 14.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (sounds) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (page == PanelPage.SOUND) SoundSettings(uiState, onEvent, accent, fromDetails) { page = PanelPage.DETAILS }
                else if (page == PanelPage.DETAILS) SoundDetails(uiState, onEvent, accent) else {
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
                    focusRequester = soundMore,
                    onRight = toSubs,
                    onClick = { fromDetails = false; page = PanelPage.SOUND },
                    onFocused = {}
                )
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (page == PanelPage.SUBTITLES) SubtitleSettings(uiState, onEvent, accent) { page = PanelPage.LINES }
            else if (page == PanelPage.LINES) SubtitleLines(uiState, onEvent, accent) { page = PanelPage.SUBTITLES }
            else {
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
                        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, color = Dim),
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
                focusRequester = subsMore,
                onLeft = toAudio,
                onClick = { page = PanelPage.SUBTITLES },
                onFocused = {}
            )
            }
        }
    }
}

private enum class PanelPage { LISTS, SOUND, DETAILS, SUBTITLES, LINES }

/** A setting on its line: ◀ ▶ change it at once, faster while held; OK puts it back as it was at first. */
@Composable
private fun StepRow(label: String, value: String, accent: Color, focus: FocusRequester? = null, first: Boolean = false, last: Boolean = false, onOk: () -> Unit, onHint: () -> Unit = {}, onStep: (by: Int) -> Unit) {
    val held = remember { longArrayOf(0L, 0L) }
    fun step(way: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        held[1] = if (now - held[0] < 130) held[1] + 1 else 0
        held[0] = now
        onStep(if (held[1] > 8) way * 4 else way)
    }
    MenuRow(
        label = label, value = "◂  $value  ▸", accent = accent, focusRequester = focus, compact = true, first = first, last = last,
        onLeft = { step(-1) }, onRight = { step(1) }, onClick = onOk, onFocused = onHint
    )
}

/** What the lines of a settings page do, under them. */
@Composable
internal fun Hint(text: String) {
    Text(
        text,
        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, lineHeight = 18.sp, color = Dim),
        modifier = Modifier.padding(horizontal = 18.dp)
    )
}

private val NIGHT_NAMES = mapOf("off" to "Kapalı", "light" to "Hafif", "medium" to "Orta", "strong" to "Güçlü")
private val DIALOGUE_STEPS = listOf(0 to "Kapalı", 3 to "Hafif", 6 to "Güçlü")

/** "Sesi yükselt" goes up by so much: one dB at a time nobody hears. */
private const val LOUDER_STEP_DB = 2

/**
 * The sound's settings in plain words, those this film and player have (25 Aralık, the owner's wish): one line
 * for all of it ("Ses tarzı"), what belongs to this film under it, and each setting alone in [SoundDetails].
 */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SoundSettings(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, accent: Color, fromDetails: Boolean, onDetails: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val now = com.nuvio.tv.LeXiaSoundNow
    // The other player has no such work on its sound. (Not asked of the player playing: there is none
    // for a moment while the film's sound is taken up again, and the lines went from under the remote.)
    val worked = uiState.internalPlayerEngine != com.nuvio.tv.data.local.InternalPlayerEngine.MVP_PLAYER
    val first = remember { FocusRequester() }
    val details = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { now.read(context) } } }
    val night = now.night ?: uiState.nightMode
    Heading("SES AYARLARI")
    SoundHeard(uiState, worked, accent)
    val style = com.nuvio.tv.LeXiaSoundStyle.ALL.getOrNull(now.style(night))
    SoundLines(uiState, if (fromDetails && worked) details else first, style?.hint ?: com.nuvio.tv.LeXiaSoundStyle.OWN_HINT) { say ->
        if (worked) {
            StepRow("Ses tarzı", style?.name ?: com.nuvio.tv.LeXiaSoundStyle.OWN, accent, focus = first, first = true,
                onOk = { now.style(context, night, 1) }, onHint = { say(null) }) {
                now.style(context, night, it.coerceIn(-1, 1))
            }
            val any = now.any(now.night ?: uiState.nightMode, uiState.audioAmplificationDb)
            StepRow("Farkı dinle", if (!any) "Ayar yok" else if (now.plain) "Ayarsız" else "Ayarlı", accent, onOk = { if (any) now.plain(!now.plain) },
                onHint = { say("OK'ye her basışta filmi bir ayarsız, bir ayarlı duyarsın. Ayarların değişmez.") }) { if (any) now.plain(!now.plain) }
        }
        val gain = uiState.audioAmplificationDb
        StepRow("Sesi yükselt", if (gain == 0) "Kapalı" else "+$gain", accent, focus = first.takeIf { !worked }, first = !worked,
            onOk = { now.louder(context, (gain + LOUDER_STEP_DB).let { if (it > AUDIO_AMPLIFICATION_MAX_DB) 0 else it }, onEvent) },
            onHint = { say("TV'nin sesi sonuna kadar açıkken bile kısık kalan filmler için. Bu film ya da dizi için hatırlanır.") }) {
            now.louder(context, (gain + it.coerceIn(-1, 1) * LOUDER_STEP_DB).coerceIn(AUDIO_AMPLIFICATION_MIN_DB, AUDIO_AMPLIFICATION_MAX_DB), onEvent)
        }
        if (!worked) LouderAlways(uiState, onEvent, accent, say = say)
        // Only where it is needed: the TV tells of another output, or the viewer has said otherwise.
        if (worked && (now.place == com.nuvio.tv.LeXiaSoundPath.Place.OUTSIDE || now.saysSpeaker)) {
            StepRow("Ses çıkışı", if (now.saysSpeaker) "TV hoparlörü" else "Kendiliğinden", accent, onOk = { now.speakerOut(context, !now.saysSpeaker) },
                onHint = { say("TV, sesin bir ses sistemine gittiğini söylüyor. TV'nin kendi hoparlöründen dinliyorsan \"TV hoparlörü\" yap.") }) { now.speakerOut(context, it > 0) }
        }
        val delay = uiState.audioDelayMs
        StepRow("Ses gecikmesi", signed(delay, "ms"), accent, last = !worked, onOk = { now.delay(0, onEvent) },
            onHint = { say("Ses dudaklardan önce geliyorsa artır, sonra geliyorsa azalt. OK sıfırlar. Bu film ya da dizi için hatırlanır.") }) {
            now.delay((delay + it * AUDIO_DELAY_STEP_MS).coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS), onEvent)
        }
        if (worked) MenuRow(label = "İnce ayar", accent = accent, compact = true, last = true, focusRequester = details, onClick = onDetails,
            onFocused = { say("Hoparlör modu, filme göre ses, salon hissi, diyalog ve gece sesi tek tek.") })
    }
}

/** "İnce ayar": what "Ses tarzı" sets as one, each on its own line. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SoundDetails(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, accent: Color) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val now = com.nuvio.tv.LeXiaSoundNow
    val first = remember { FocusRequester() }
    Heading("İNCE AYAR")
    SoundHeard(uiState, true, accent)
    SoundLines(uiState, first) { say ->
        StepRow("TV hoparlörü modu", word(now.speaker), accent, focus = first, first = true, onOk = { now.speaker(context, !now.speaker) },
            onHint = { say("Ses dolgunlaşır, konuşma netleşir; cızırdatan derin basın yerine duyulan bas gelir. Yalnızca TV hoparlöründe.") }) { now.speaker(context, it > 0) }
        StepRow("Filme göre ses", word(now.character), accent, onOk = { now.character(context, !now.character) }, onHint = {
            say("Ses filmin türüne uyar. Bu filmde " + when (now.film) {
                "wide" -> "geniş, saran bir ses."
                "dialogue" -> "konuşma öne çıkar."
                else -> "ses olduğu gibi kalır."
            })
        }) { now.character(context, it > 0) }
        StepRow("Salon hissi", word(now.hall), accent, onOk = { now.hall(context, !now.hall) }, onHint = {
            say(when (now.film) {
                "wide" -> "Müzik ve efektler büyük bir sinema salonundaymış gibi yankılanır; konuşma yankılanmaz."
                "dialogue" -> "Müzik ve efektler küçük bir sinema salonundaymış gibi yankılanır; konuşma yankılanmaz."
                else -> "Müzik ve efektler sinema salonundaymış gibi yankılanır. Bu filmde ses olduğu gibi kalır."
            })
        }) { now.hall(context, it > 0) }
        val talk = DIALOGUE_STEPS.indexOfLast { now.dialogue >= it.first }.coerceAtLeast(0)
        StepRow("Diyalog netleştirme", DIALOGUE_STEPS[talk].second, accent, onOk = { now.dialogue(context, DIALOGUE_STEPS[(talk + 1) % DIALOGUE_STEPS.size].first) },
            onHint = { say("Biri konuşurken sesi öne gelir, müzik ve efektler geri çekilir; susunca geri gelirler.") }) {
            now.dialogue(context, DIALOGUE_STEPS[(talk + it.coerceIn(-1, 1)).coerceIn(0, DIALOGUE_STEPS.lastIndex)].first)
        }
        val modes = com.nuvio.tv.data.local.NightMode.entries
        val night = now.night ?: uiState.nightMode
        val at = night.ordinal
        StepRow("Gece sesi", NIGHT_NAMES[night.settingValue].orEmpty(), accent, onOk = { now.night(context, modes[(at + 1) % modes.size]) },
            onHint = { say("Patlamalar kısılır, fısıltılar yükselir, konuşma yerinde kalır; duvardan geçen bas azalır.") }) {
            val to = (at + it.coerceIn(-1, 1)).coerceIn(0, modes.lastIndex)
            if (to != at) now.night(context, modes[to])
        }
        LouderAlways(uiState, onEvent, accent, last = true, say = say)
    }
}

private fun word(on: Boolean) = if (on) "Açık" else "Kapalı"

@Composable
private fun LouderAlways(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, accent: Color, last: Boolean = false, say: (String?) -> Unit) {
    val kept = uiState.persistAudioAmplification
    val turn = { onEvent(PlayerEvent.OnSetPersistAudioAmplification(!kept)) }
    StepRow("Sonraki filmlerde de yükselt", word(kept), accent, last = last, onOk = turn,
        onHint = { say("\"Sesi yükselt\" bütün filmlerde aynı olur. Kapalıyken her film ve dizi kendininkini hatırlar.") }) { if (kept != it > 0) turn() }
}

/** The lines of a page of sound settings, opened on [start], and under them what the chosen one does ([own]: what the one that says null does, as it changes). */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SoundLines(uiState: PlayerUiState, start: FocusRequester, own: String = "", content: @Composable (say: (String?) -> Unit) -> Unit) {
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { start.take() }
    // The player takes the remote to the film as its controls go, and they go while the film's sound is
    // taken up again: it comes back to the line it was on.
    val lines = remember { FocusRequester() }
    var here by remember { mutableStateOf(true) }
    LaunchedEffect(here, uiState.showAudioOverlay) { if (!here && uiState.showAudioOverlay) lines.take() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.nuvio.tv.LeXiaSoundNow.plain(false) } }
    Column(Modifier.weight(1f).focusRequester(lines).onFocusChanged { here = it.hasFocus }.focusRestorer(start).focusGroup().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content { hint = it }
    }
    Line()
    // Two lines high whatever it says: the list above it does not move.
    Box(Modifier.height(38.dp)) { Hint(hint ?: own) }
}

/**
 * Whether the settings are heard in this film, told by the sound itself ([com.nuvio.tv.LeXiaSoundCharacter.pieces]:
 * what was worked on in the last moment), and why not: "Açık" on a line said nothing of it (26 Aralık).
 */
@Composable
private fun SoundHeard(uiState: PlayerUiState, worked: Boolean, accent: Color) {
    val now = com.nuvio.tv.LeXiaSoundNow
    val state by androidx.compose.runtime.rememberUpdatedState(uiState)
    var heard by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        var seen = com.nuvio.tv.LeXiaSoundCharacter.pieces
        var still = 0
        while (true) {
            kotlinx.coroutines.delay(500)
            val pieces = com.nuvio.tv.LeXiaSoundCharacter.pieces
            if (pieces != seen) { heard = true; still = 0 }
            else if (!state.isPlaying || state.isBuffering) still = 0
            else if (++still >= 4) heard = false
            seen = pieces
        }
    }
    val any = now.any(now.night ?: uiState.nightMode, uiState.audioAmplificationDb)
    val toned = now.speaker || now.dialogue > 0
    val (good, text) = when {
        !worked -> null to "Öteki oynatıcı: yalnızca yükseltme ve gecikme var."
        now.character && now.film.isEmpty() && !any -> null to "Bu filmin türünde ses olduğu gibi kalır."
        !any -> null to "Hepsi kapalı: ses filmde olduğu gibi."
        now.plain -> null to "Şu an ayarsız hâlini dinliyorsun."
        toned && now.place == com.nuvio.tv.LeXiaSoundPath.Place.OPTICAL -> false to "Ses optik kabloda: ayarlar çalışmıyor."
        toned && now.place == com.nuvio.tv.LeXiaSoundPath.Place.OUTSIDE -> false to "Çalışmıyor: aşağıda Ses çıkışı satırına bak."
        heard == true -> true to "Ayarlar bu filmde çalışıyor."
        heard == false -> false to "Bu filmin sesinde ayarlar çalışmıyor."
        else -> null to "Film oynayınca duyulur."
    }
    Text(
        (if (good == null) "" else if (good) "●  " else "!  ") + text,
        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, color = if (good == true) accent else if (good == false) Color(0xFFFFC46B) else Dim),
        modifier = Modifier.padding(start = 16.dp, end = 12.dp, bottom = 8.dp)
    )
}

private val SUB_LOOKS = listOf("Klasik", "Kutulu", "Kalın", "Sarı")

/** The subtitles' time and look, seen at once in the line of example on top; every other detail one line further. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SubtitleSettings(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, accent: Color, onLines: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val work = androidx.compose.runtime.rememberCoroutineScope()
    val style = uiState.editableSubtitleStyle
    Heading("ALTYAZI AYARLARI")
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SubtitleExample(style)
        val delay = uiState.subtitleDelayMs
        StepRow("Zamanlama", signed(delay, "ms"), accent, focus = first, first = true, onOk = { onEvent(PlayerEvent.OnResetSubtitleDelay(showOverlay = false)) }) {
            onEvent(PlayerEvent.OnAdjustSubtitleDelay(it * SUBTITLE_DELAY_STEP_MS, showOverlay = false))
        }
        // Only an add-on's: the film's own subtitle is not a list the player can read.
        if (uiState.selectedAddonSubtitle != null) MenuRow(label = "Duyduğun cümleyi seç", accent = accent, compact = true, onClick = onLines, onFocused = {})
        StepRow("Boyut", "%${style.size}", accent, onOk = { onEvent(PlayerEvent.OnSetSubtitleSize(120)) }) {
            onEvent(PlayerEvent.OnSetSubtitleSize((style.size + it.coerceIn(-1, 1) * 10).coerceIn(50, 200)))
        }
        StepRow("Yükseklik", "${style.verticalOffset}", accent, onOk = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(5)) }) {
            onEvent(PlayerEvent.OnSetSubtitleVerticalOffset((style.verticalOffset + it.coerceIn(-1, 1) * 5).coerceIn(-20, 50)))
        }
        val look = com.nuvio.tv.LeXiaNuvio.lookOf(style)
        val dress = { to: Int -> work.launch(kotlinx.coroutines.Dispatchers.IO) { com.nuvio.tv.LeXiaNuvio.setSubtitleLook(context, to) }; Unit }
        StepRow("Stil", SUB_LOOKS[look], accent, onOk = { dress(0) }) { dress((look + it.coerceIn(-1, 1) + SUB_LOOKS.size) % SUB_LOOKS.size) }
        MenuRow(label = "Bütün ayrıntılar", accent = accent, compact = true, last = true, onClick = { onEvent(PlayerEvent.OnShowSubtitleOverlay) }, onFocused = {})
    }
    Line()
    Hint("Yazı konuşmadan önce geliyorsa zamanlamayı artır, sonra geliyorsa azalt. OK ilk hâline döndürür.")
}

/** How the subtitle will look over the film, on a strip of dusk. */
@Composable
private fun SubtitleExample(style: com.nuvio.tv.data.local.SubtitleStyleSettings) {
    val size = (16f * style.size / 100f).sp
    val base = TextStyle(
        fontFamily = when (style.fontId) {
            com.nuvio.tv.core.player.SubtitleFonts.SERIF -> androidx.compose.ui.text.font.FontFamily.Serif
            com.nuvio.tv.core.player.SubtitleFonts.MONO -> androidx.compose.ui.text.font.FontFamily.Monospace
            else -> androidx.compose.ui.text.font.FontFamily.Default
        },
        fontSize = size, fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal
    )
    Box(
        Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(62.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF3A4A5E), Color(0xFF8A8F96), Color(0xFF5B4B45)))),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(style.backgroundRadius.dp)).background(Color(style.backgroundColor)).padding(horizontal = 8.dp, vertical = 2.dp)) {
            if (style.outlineEnabled) Text(
                "Örnek altyazı", maxLines = 1,
                style = base.copy(
                    color = Color(style.outlineColor),
                    drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f * style.outlineWidth, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                )
            )
            Text("Örnek altyazı", maxLines = 1, style = base.copy(color = Color(style.textColor)))
        }
    }
}

/** "+75 ms", "-25 ms", "0 ms". */
private fun signed(n: Int, unit: String): String = ((if (n > 0) "+$n" else "$n") + " $unit").trim()

@Composable
internal fun Heading(text: String) {
    Text(
        text,
        style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp, color = Dim),
        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 10.dp)
    )
}

@Composable
internal fun Line() {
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
 * The sources and the episodes are LeXia's own lists on it ([LeXiaSourceList], [LeXiaEpisodeList]), not the
 * provider's pages; the sources of an episode that could not be found by itself are still the provider's.
 */
@Composable
internal fun LeXiaGlassSide(content: @Composable BoxScope.() -> Unit) {
    // Which of the two it is, as it opens: it stays that while it slides away.
    val sources = remember { LeXiaPanels.player?.takeIf { it._uiState.value.showSourcesPanel } }
    val player = remember { LeXiaPanels.player }
    val picking = player != null && player._uiState.collectAsState().value.showEpisodeStreams
    Box(Modifier.fillMaxSize().padding(top = 24.dp, bottom = 24.dp, end = 24.dp)) {
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(520.dp).lexiaPanel(28))
        if (sources != null) LeXiaSourceList(sources, Modifier.align(Alignment.CenterEnd))
        else if (player != null && !picking) LeXiaEpisodeList(player, Modifier.align(Alignment.CenterEnd))
        else LeXiaTheme.Glass { Box(Modifier.fillMaxSize(), content = content) }
    }
}
