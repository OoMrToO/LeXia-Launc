package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * "Duyduğun cümleyi seç" (27 Aralık): OK as a line is heard, then that line from the list, and the subtitle stands
 * there. The lines are those on the screen: a subtitle put right by itself is read as it was put right, not as its
 * file has it.
 */
internal object LeXiaSubtitleLines {
    /** From hearing the line to the press of OK. */
    private const val PRESS_MS = 300L
    private const val SHOWN = 31

    /** The delay that shows the line of [startMs] when it was heard, OK having come at [heardMs]. */
    fun delay(heardMs: Long, startMs: Long): Int =
        (heardMs - PRESS_MS - startMs).coerceIn(SUBTITLE_DELAY_MIN_MS.toLong(), SUBTITLE_DELAY_MAX_MS.toLong()).toInt()

    /** The [SHOWN] lines about [atMs] in the subtitle's own time, in order, and which of them is nearest to it. */
    fun near(lines: List<SubtitleSyncCue>, atMs: Long): Pair<List<SubtitleSyncCue>, Int> {
        val told = lines.filter { it.text.isNotBlank() }.sortedBy { it.startTimeMs }
        if (told.isEmpty()) return emptyList<SubtitleSyncCue>() to 0
        val at = told.indices.minBy { abs(told[it].startTimeMs - atMs) }
        val from = (at - SHOWN / 2).coerceIn(0, (told.size - SHOWN).coerceAtLeast(0))
        return told.subList(from, minOf(told.size, from + SHOWN)) to at - from
    }

    /** The lines the player itself puts on the screen; empty when another part of it draws them. */
    fun onScreen(player: PlayerRuntimeController?): List<SubtitleSyncCue> =
        if (player?.activeSidecarSubtitleKey == null) emptyList() else player.sidecarTimedCues.map { c ->
            SubtitleSyncCue(c.startTimeUs / 1000, c.endTimeUs / 1000, plain(c.cues.joinToString(" ") { it.text?.toString().orEmpty() }))
        }

    fun plain(text: String): String = text.replace(TAGS, "").replace("\\N", " ").replace("\\n", " ").replace(SPACES, " ").trim()

    private val TAGS = Regex("""\{\\[^{}]*\}|<[^<>]{1,40}>""")
    private val SPACES = Regex("""\s+""")
}

@Composable
internal fun ColumnScope.SubtitleLines(uiState: PlayerUiState, onEvent: (PlayerEvent) -> Unit, accent: Color, onDone: () -> Unit) {
    val player = LeXiaPanels.player
    var heard by remember { mutableStateOf<Long?>(null) }
    var own by remember { mutableStateOf<List<SubtitleSyncCue>>(emptyList()) }
    val first = remember { FocusRequester() }
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Not among the player's own (the other player draws them): read from the subtitle's file.
        if (player?.activeSidecarSubtitleKey == null) onEvent(PlayerEvent.OnReloadSubtitleAutoSyncCues)
        first.take()
    }
    val at = heard
    Heading("DUYDUĞUN CÜMLEYİ SEÇ")
    if (at == null) {
        Column(Modifier.weight(1f)) {
            MenuRow(label = "Şimdi duydum", accent = accent, focusRequester = first, compact = true, first = true, last = true, onClick = {
                val now = player?.currentPlaybackPositionMs()
                if (now != null) {
                    own = LeXiaSubtitleLines.onScreen(player)
                    heard = now.coerceAtLeast(0L) + if (own.isNotEmpty()) uiState.audioDelayMs else 0
                }
            }, onFocused = {})
        }
        Line()
        Hint("Filmde bir cümle duyduğun an OK'ye bas. Sonra o cümleyi listeden seç, altyazı oraya oturur.")
        return
    }
    val lines = own.ifEmpty { uiState.subtitleAutoSyncCues }
    val (near, nearest) = remember(lines, at) { LeXiaSubtitleLines.near(lines, at - uiState.subtitleDelayMs) }
    LaunchedEffect(near.size) { (if (near.isEmpty()) first else here).take() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        near.forEachIndexed { i, line ->
            MenuRow(
                label = LeXiaSubtitleLines.plain(line.text), accent = accent, compact = true, first = i == 0, last = i == near.lastIndex,
                focusRequester = if (i == nearest) here else null,
                onClick = {
                    onEvent(PlayerEvent.OnAdjustSubtitleDelay(LeXiaSubtitleLines.delay(at, line.startTimeMs) - uiState.subtitleDelayMs, showOverlay = false))
                    onDone()
                },
                onFocused = {}
            )
        }
        if (near.isEmpty()) MenuRow(
            label = if (uiState.subtitleAutoSyncLoading) "Cümleler okunuyor…" else "Bu altyazının cümleleri okunamadı",
            accent = accent, compact = true, first = true, last = true, focusRequester = first, onClick = {}, onFocused = {}
        )
    }
    Line()
    Hint(if (near.isEmpty()) "Geri tuşu altyazı ayarlarına döner." else "Duyduğun cümleyi bul, OK'ye bas. Yanlış anda bastıysan Geri ile dön.")
}
