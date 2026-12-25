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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.util.parseEpisodeReleaseLocalDate
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.LeXiaFonts
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** An episode on the list; [out]: it has been shown. */
private class EpisodeLine(val video: Video, val name: String, val note: String, val out: Boolean, val playing: Boolean, val seen: Boolean, val part: Float)

/**
 * The series' episodes while one plays (25 Aralık), in the place of the provider's page: the one under the remote a
 * white plate, its picture, what it is called and whether it was watched. It opens on the one playing; ◀ ▶ go
 * through the seasons, Geri closes. An episode chosen opens from LeXia's source page ([LeXiaPanels.episode]), which
 * takes the site and the sound this one played with; the provider took the first source it found.
 */
@Composable
internal fun LeXiaEpisodeList(controller: PlayerRuntimeController, modifier: Modifier = Modifier) {
    val state by controller._uiState.collectAsState()
    val accent = lexiaAccent()
    val rows = remember(state.episodes, state.currentSeason, state.currentEpisode, state.watchedEpisodeKeys, state.episodeWatchProgressMap) { linesOf(state) }
    val seasons = state.episodesAvailableSeasons
    val season = state.episodesSelectedSeason
    val list = rememberLazyListState()
    val here = remember { FocusRequester() }
    val rest = remember { FocusRequester() }
    val start = rows.indexOfFirst { it.playing }.let { i -> if (i >= 0) i else rows.indexOfFirst { it.out && !it.seen }.coerceAtLeast(0) }
    LaunchedEffect(season, rows.size) {
        if (rows.isEmpty()) { rest.take(); return@LaunchedEffect }
        // The one before it stays in sight above it.
        list.scrollToItem((start - 1).coerceAtLeast(0))
        here.take()
    }
    fun turn(way: Int) { seasons.getOrNull(seasons.indexOf(season) + way)?.takeIf { season in seasons }?.let { controller.onEvent(PlayerEvent.OnEpisodeSeasonSelected(it)) } }

    Column(
        modifier.fillMaxHeight().width(520.dp).padding(horizontal = 14.dp, vertical = 18.dp).onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent
            if (k.keyCode != KeyEvent.KEYCODE_DPAD_LEFT && k.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return@onPreviewKeyEvent false
            if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) turn(if (k.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            true
        }
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Heading("BÖLÜMLER")
            Box(Modifier.weight(1f))
            if (rows.isNotEmpty()) Text("${rows.size} bölüm", style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 12.sp, color = Dim), modifier = Modifier.padding(bottom = 6.dp))
        }
        if (seasons.size > 1 && season != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (season != seasons.first()) Text("◂", style = TextStyle(fontSize = 13.sp, color = Dim), modifier = Modifier.padding(end = 8.dp))
            Text(
                if (season == 0) "Özel bölümler" else "$season. Sezon",
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = accent), modifier = Modifier.padding(end = 8.dp)
            )
            if (season != seasons.last()) Text("▸", style = TextStyle(fontSize = 13.sp, color = Dim))
        }
        if (rows.isEmpty()) Text(
            if (state.isLoadingEpisodes) "Bölümler geliyor…" else "Bölüm listesi şu an gelmedi.",
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, color = Color.White.copy(alpha = 0.85f)),
            modifier = Modifier.focusRequester(rest).focusable().padding(start = 16.dp, top = 8.dp)
        )
        else LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(rows, key = { i, l -> "${l.video.id}#$i" }) { i, l ->
                EpisodeRow(l, accent, if (i == start) here else null, i == 0, i == rows.lastIndex) {
                    when {
                        l.playing -> controller.onEvent(PlayerEvent.OnDismissEpisodesPanel)
                        l.out -> LeXiaPanels.episode?.invoke(l.video)
                    }
                }
            }
        }
    }
}

private val day = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("tr-TR"))

private fun linesOf(state: PlayerUiState): List<EpisodeLine> {
    val today = LocalDate.now()
    return state.episodes.map { v ->
        val key = if (v.season != null && v.episode != null) v.season to v.episode else null
        val date = parseEpisodeReleaseLocalDate(v.released)
        val out = if (date != null) !date.isAfter(today) else v.available != false
        val playing = v.season == state.currentSeason && v.episode == state.currentEpisode
        val done = key?.let { state.episodeWatchProgressMap[it] }
        val seen = key in state.watchedEpisodeKeys || (done?.progressPercentage ?: 0f) >= 0.9f
        EpisodeLine(
            video = v, name = listOfNotNull(v.episode?.let { "$it. Bölüm" }, realEpisodeTitle(v.title)).joinToString("  ·  "),
            note = listOfNotNull(
                if (!out) (date?.let { "${day.format(it)} günü çıkacak" } ?: "Henüz çıkmadı") else date?.let { day.format(it) },
                v.runtime?.takeIf { it > 0 && out }?.let { "$it dk" }, if (seen && !playing) "İzlendi" else null
            ).joinToString("  ·  "),
            out = out, playing = playing, seen = seen, part = if (seen) 0f else done?.progressPercentage ?: 0f
        )
    }
}

@Composable
private fun EpisodeRow(line: EpisodeLine, accent: Color, focus: FocusRequester?, first: Boolean, last: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val plate by animateColorAsState(if (focused) Color.White else Color.Transparent, tween(120), label = "episode")
    val ink = if (focused) Ink2 else Color.White.copy(alpha = if (line.out) 0.92f else 0.45f)
    Row(
        Modifier.fillMaxWidth().height(82.dp).clip(RoundedCornerShape(16.dp)).background(plate)
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                when {
                    k.keyCode in OK_KEYS -> { if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) onClick(); true }
                    first && k.keyCode == KeyEvent.KEYCODE_DPAD_UP || last && k.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
            }
            .focusable()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A30))) {
            if (!line.video.thumbnail.isNullOrBlank()) AsyncImage(line.video.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (line.out) 1f else 0.45f)
            else Text(
                "${line.video.episode ?: ""}", modifier = Modifier.align(Alignment.Center),
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.5f))
            )
            // How far it was watched: a line in the film's colour at the picture's foot.
            if (line.part > 0.02f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.5f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(line.part).background(accent))
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Text(
                line.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink)
            )
            if (line.note.isNotEmpty()) Text(
                line.note, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, color = ink.copy(alpha = 0.6f))
            )
        }
        if (line.playing) Text(
            "Oynuyor", modifier = Modifier.padding(end = 8.dp),
            style = TextStyle(fontFamily = LeXiaFonts.Inter, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (focused) Ink2.copy(alpha = 0.7f) else accent)
        )
    }
}
