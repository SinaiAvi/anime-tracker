package com.example.animetracker.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.animetracker.data.pclink.PcLinkState
import com.example.animetracker.domain.model.Anime

/** What an episode is on the PC. */
enum class PcMark { ON_PC, BUSY, ASKED, NONE }

fun pcMark(state: PcLinkState, aniListId: Int, episode: Int): PcMark = when {
    state.downloaded[aniListId]?.containsKey(episode) == true -> PcMark.ON_PC
    state.busy.containsKey(aniListId to episode) -> PcMark.BUSY
    (aniListId to episode) in state.requested -> PcMark.ASKED
    else -> PcMark.NONE
}

/** "⬇ 3 on PC · 1 new" for a list card (new = after your progress), or null when nothing is on the PC. */
fun pcBadge(anime: Anime, state: PcLinkState): String? {
    val eps = state.downloaded[anime.aniListId]?.keys ?: return null
    if (eps.isEmpty()) return null
    val new = eps.count { it > anime.watchedEpisodes }
    return "⬇ ${eps.size} on PC" + if (new > 0) " · $new new" else ""
}

/** How many episode boxes to show: AniList's count, else as far as anything is known. */
fun pcEpisodeCount(anime: Anime, state: PcLinkState): Int {
    anime.episodes?.let { return it }
    val known = listOfNotNull(
        state.downloaded[anime.aniListId]?.keys?.maxOrNull(),
        state.busy.keys.filter { it.first == anime.aniListId }.maxOfOrNull { it.second },
        anime.watchedEpisodes + 1
    )
    return known.maxOrNull() ?: 1
}

/**
 * Details screen, "On your PC": every episode as a box - ⬇ = downloaded on the PC (tap: Play from PC),
 * … = the PC is working on it; tap any other to "Download on PC". Plus "Whole season on PC".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcEpisodesSection(
    anime: Anime,
    state: PcLinkState,
    busy: Boolean,
    onPlay: (Int) -> Unit,
    onDownload: (List<Int>, Boolean) -> Unit,
    onRetry: () -> Unit,
    onWatchOnline: (Int) -> Unit = {},
    /** Save to phone: episodes saved here, copy progress (0-100) of the ones being copied. */
    saved: Set<Int> = emptySet(),
    copying: Map<Int, Int> = emptyMap(),
    onSave: (List<Int>) -> Unit = {},
    onDeleteSaved: (Int) -> Unit = {}
) {
    val here = if (com.example.animetracker.ui.Tv.isTv(androidx.compose.ui.platform.LocalContext.current)) "TV" else "phone"
    if (!state.linked) return
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val count = pcEpisodeCount(anime, state).coerceAtMost(2000)
    val onPc = state.onPc(anime.aniListId)

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("pc_episodes_section")
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("On your PC", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Text("${onPc.size} of $count ⬇", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!state.connected && state.error != null) {
                Text(state.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp))
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            val next = anime.watchedEpisodes + 1
            if (anime.episodes == null || next <= anime.episodes) {
                androidx.compose.material3.Button(onClick = { onWatchOnline(next) }, enabled = !busy,
                    modifier = Modifier.padding(top = 8.dp).testTag("watch_on_aniplus")) {
                    Text("▶ Watch episode $next on aniplus")
                }
            }
            Text("⬇ on the PC (tap to play) · … downloading · tap another to download it on the PC",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (ep in 1..count) {
                    EpisodeBox(ep, pcMark(state, anime.aniListId, ep), ep <= anime.watchedEpisodes,
                        when { ep in saved -> "📱"; ep in copying -> "${copying[ep]}%"; else -> "" }) { picked = ep }
                }
            }
            Spacer(Modifier.size(10.dp))
            val toSave = onPc.keys.filter { it > anime.watchedEpisodes && it !in saved && it !in copying }.sorted().take(3)
            if (toSave.isNotEmpty()) {
                OutlinedButton(onClick = { onSave(toSave) }, enabled = !busy && state.connected,
                    modifier = Modifier.testTag("save_next_to_phone")) {
                    Text("📱 Save episode${if (toSave.size > 1) "s" else ""} ${toSave.joinToString(", ")} to the phone")
                }
            }
            val missing = (1..count).filter { pcMark(state, anime.aniListId, it) == PcMark.NONE }
            OutlinedButton(
                onClick = { onDownload(if (anime.episodes != null) missing else emptyList(), true) },
                enabled = !busy && state.connected && missing.isNotEmpty(),
                modifier = Modifier.testTag("pc_download_season")
            ) { Text("Download the whole season on PC") }
        }
    }

    picked?.let { ep ->
        val mark = pcMark(state, anime.aniListId, ep)
        val file = onPc[ep]
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("Episode $ep") },
            text = {
                Text(when (mark) {
                    PcMark.ON_PC -> "On your PC" + (file?.let { " (${it.size / 1_048_576} MB)" } ?: "") + "." +
                        when { ep in saved -> " Saved on this ${here} too - plays without the PC; deleted after you watch it."
                               ep in copying -> " Saving to the phone: ${copying[ep]}%."
                               else -> "" }
                    PcMark.BUSY -> when (state.busy[anime.aniListId to ep]?.state) {
                        "downloading" -> "The PC is downloading it" +
                            (state.busy[anime.aniListId to ep]?.progress?.let { " (${(it * 100).toInt()}%)" } ?: "") + "."
                        "chrome" -> "The PC is trying aniplus's free servers for it right now."
                        else -> "Waiting in the PC's download line."
                    }
                    PcMark.ASKED -> "You asked the PC for it - it's sent / reported as soon as the PC is on."
                    PcMark.NONE -> "Not on your PC. The PC opens it on aniplus, tries the free servers and " +
                        "downloads the best one - you'll get a notification."
                })
            },
            confirmButton = {
                when (mark) {
                    PcMark.ON_PC -> Row {
                        if (ep in saved) TextButton(onClick = { picked = null; onDeleteSaved(ep) }) { Text("Delete from phone") }
                        else if (ep !in copying) TextButton(onClick = { picked = null; onSave(listOf(ep)) }) { Text("Save to $here") }
                        TextButton(onClick = { picked = null; onPlay(ep) }) { Text(if (ep in saved) "Play" else "Play from PC") }
                    }
                    PcMark.NONE, PcMark.ASKED -> TextButton(onClick = { picked = null; onDownload(listOf(ep), false) },
                        enabled = !busy) { Text("Download on PC") }
                    PcMark.BUSY -> TextButton(onClick = { picked = null }) { Text("OK") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { picked = null; onWatchOnline(ep) }) { Text("aniplus") }
                    TextButton(onClick = { picked = null }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
private fun EpisodeBox(ep: Int, mark: PcMark, watched: Boolean, phone: String, onClick: () -> Unit) {
    val (bg, fg) = when (mark) {
        PcMark.ON_PC -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        PcMark.BUSY, PcMark.ASKED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        PcMark.NONE -> MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurface
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(width = 52.dp, height = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg.copy(alpha = if (watched) 0.55f else 1f))
            .border(1.dp, if (mark == PcMark.NONE) MaterialTheme.colorScheme.outlineVariant else Color.Transparent,
                RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag("pc_episode_$ep")
    ) {
        val sign = when (mark) { PcMark.ON_PC -> "⬇"; PcMark.BUSY, PcMark.ASKED -> "…"; PcMark.NONE -> "" }
        Text((if (watched) "✓" else "") + "$ep$sign" + (if (phone.isNotEmpty()) "\n$phone" else ""), color = fg,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 12.sp, style = MaterialTheme.typography.labelLarge,
            fontWeight = if (mark == PcMark.ON_PC) FontWeight.Bold else FontWeight.Normal)
    }
}
