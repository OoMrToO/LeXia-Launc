package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.LeXiaSources
import com.nuvio.tv.order
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.LeXiaFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A source on the list: what it is, and [stream] to open it with. */
private class SourceLine(val key: String, val stream: Stream, val name: String, val badges: List<String>, val size: String, val note: String, val playing: Boolean)

/**
 * The film's other sources while it plays (25 Aralık), in the place of the provider's page: the one
 * under the remote a white plate, each site's name once with its badges, in the order LeXia's source
 * page would try them ([LeXiaSources]). It opens on the one playing. OK changes to it, ◀ ▶ show one
 * add-on's alone, Geri closes.
 */
@Composable
internal fun LeXiaSourceList(controller: PlayerRuntimeController, modifier: Modifier = Modifier) {
    val state by controller._uiState.collectAsState()
    val accent = lexiaAccent()
    val streams = state.sourceFilteredStreams
    // The player gives its list a hundred at a time, to be asked for the rest as it is walked; the order needs all.
    LaunchedEffect(streams.size) { controller.expandSourceFilteredStreamsIfNeeded() }
    var lines by remember { mutableStateOf<List<SourceLine>?>(null) }
    LaunchedEffect(streams, state.currentStreamUrl) {
        val file = controller.currentFilename
        lines = withContext(Dispatchers.Default) { linesOf(streams, state, file) }
    }
    val list = rememberLazyListState()
    val here = remember { FocusRequester() }
    val again = remember { FocusRequester() }
    // Until the viewer goes through the list the remote stays on the source playing (or the best), whatever still comes in.
    var walked by remember { mutableStateOf(false) }
    val rows = lines.orEmpty()
    val start = rows.indexOfFirst { it.playing }.coerceAtLeast(0)
    val target = rows.getOrNull(start)?.key
    LaunchedEffect(target, rows.isEmpty()) {
        if (rows.isEmpty()) { again.take(); return@LaunchedEffect }
        if (walked) return@LaunchedEffect
        list.scrollToItem(start)
        here.take()
    }
    val addons = state.sourceAvailableAddons
    fun only(way: Int) {
        if (addons.size < 2) return
        val all = listOf<String?>(null) + addons
        val to = all.getOrNull(all.indexOf(state.sourceSelectedAddonFilter) + way) ?: if (way < 0) null else return
        if (to == state.sourceSelectedAddonFilter) return
        walked = false
        controller.onEvent(PlayerEvent.OnSourceAddonFilterSelected(to))
    }

    Column(
        modifier.fillMaxHeight().width(520.dp).padding(horizontal = 14.dp, vertical = 18.dp).onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent
            if (k.action == KeyEvent.ACTION_DOWN) when (k.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> walked = true
                KeyEvent.KEYCODE_DPAD_LEFT -> { only(-1); return@onPreviewKeyEvent true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { only(1); return@onPreviewKeyEvent true }
            }
            false
        }
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Heading("KAYNAKLAR")
            Box(Modifier.weight(1f))
            Text(
                if (state.isLoadingSourceStreams) "Aranıyor…" else if (rows.isEmpty()) "" else "${rows.size} kaynak",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, color = Dim), modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        if (addons.size > 1) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val one = state.sourceSelectedAddonFilter
            if (one != null) Text("◂", style = TextStyle(fontSize = 13.sp, color = Dim), modifier = Modifier.padding(end = 8.dp))
            Text(
                one ?: "Hepsi", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = accent),
                modifier = Modifier.padding(end = 8.dp)
            )
            if (one != addons.last()) Text("▸", style = TextStyle(fontSize = 13.sp, color = Dim))
        }
        if (rows.isEmpty() && lines != null && !state.isLoadingSourceStreams) Text(
            "Başka kaynak bulunamadı.",
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, color = Color.White.copy(alpha = 0.85f)),
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 14.dp)
        )
        if (rows.isNotEmpty()) LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(rows, key = { _, l -> l.key }) { i, l ->
                SourceRow(l, accent, if (l.key == target) here else null, first = i == 0) { controller.onEvent(PlayerEvent.OnSourceStreamSelected(l.stream)) }
            }
        }
        if (rows.isNotEmpty()) Line()
        MenuRow(
            label = "Yeniden ara", accent = accent, compact = true, first = rows.isEmpty(), last = true, focusRequester = again,
            onClick = { walked = false; if (!state.isLoadingSourceStreams) controller.onEvent(PlayerEvent.OnReloadSourceStreams) }, onFocused = {}
        )
    }
}

private fun linesOf(streams: List<Stream>, state: PlayerUiState, file: String?): List<SourceLine> {
    val now = findCurrentStreamIndex(
        streams = streams, currentStreamInfoHash = state.currentStreamInfoHash, currentStreamFileIdx = state.currentStreamFileIdx,
        currentStreamAddonName = state.currentStreamAddonName, currentStreamUrl = state.currentStreamUrl,
        currentStreamName = state.currentStreamName, currentStreamDescription = state.currentStreamDescription, currentFilename = file
    )
    val seen = HashMap<String, Int>()
    val keys = streams.map { s -> s.stableKey(0).let { k -> val n = seen[k] ?: 0; seen[k] = n + 1; s.stableKey(n) } }
    val read = LeXiaSources.order(streams)
        ?: streams.mapIndexed { i, s -> LeXiaSources.Row(i, lexiaSource(s.name.orEmpty()) ?: s.addonName, emptyList(), "") }
    return read.map { r ->
        val note = if (r.badges.isEmpty()) streams[r.at].getDisplayDescription().orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it != r.name }.take(2).joinToString("  ·  ") else ""
        SourceLine(keys[r.at], streams[r.at], r.name, r.badges, r.size, note, r.at == now)
    }
}

@Composable
private fun SourceRow(line: SourceLine, accent: Color, focus: FocusRequester?, first: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val plate by animateColorAsState(if (focused) Color.White else Color.Transparent, tween(120), label = "source")
    val ink = if (focused) Ink2 else Color.White.copy(alpha = 0.92f)
    Column(
        Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(14.dp)).background(plate)
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                when {
                    k.keyCode in OK_KEYS -> { if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) onClick(); true }
                    first && k.keyCode == KeyEvent.KEYCODE_DPAD_UP -> true
                    else -> false
                }
            }
            .focusable()
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                line.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink)
            )
            if (line.playing) Text(
                "Oynuyor",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (focused) Ink2.copy(alpha = 0.7f) else accent)
            )
        }
        Row(Modifier.padding(top = 3.dp).height(29.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            line.badges.forEach { LeXiaQualityBadge(it, chosen = focused) }
            val rest = line.size.ifEmpty { line.note }
            if (rest.isNotEmpty()) Text(
                rest, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, color = ink.copy(alpha = 0.6f))
            )
        }
    }
}
