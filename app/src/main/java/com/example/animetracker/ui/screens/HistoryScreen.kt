package com.example.animetracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import com.example.animetracker.ui.components.ProgressDialog
import com.example.animetracker.ui.components.SearchBar
import com.example.animetracker.viewmodel.AnimeViewModel

/**
 * One-time setup of past viewing: search a show and mark it Completed or "watched up to episode N"
 * in a single tap, without opening every season.
 */
@Composable
fun HistoryScreen(
    viewModel: AnimeViewModel,
    onBack: () -> Unit,
    onAnimeClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val query by viewModel.historyQuery.collectAsState()
    val results by viewModel.historyResults.collectAsState()
    val loading by viewModel.isHistoryLoading.collectAsState()
    val error by viewModel.historyError.collectAsState()
    var dialogFor by remember { mutableStateOf<Anime?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("history_screen")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Add shows you've watched", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Search, then tap Completed or set the last episode you saw.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SearchBar(
            query = query,
            onQueryChange = { viewModel.setHistoryQuery(it) },
            placeholder = "Search anime (English or Japanese title)…"
        )
        Spacer(Modifier.height(8.dp))

        when {
            loading && results.isEmpty() -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Text(error ?: "", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            query.isBlank() -> Text(
                "Tip: each season is a separate entry on AniList, so mark every season you watched.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(results.distinctBy { it.aniListId }, key = { it.aniListId }) { anime ->
                HistoryRow(
                    anime = anime,
                    onOpen = { onAnimeClick(anime.aniListId) },
                    onCompleted = { viewModel.markCompleted(anime) },
                    onUpTo = { dialogFor = anime },
                    onClear = { viewModel.removeFromList(anime) }
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    dialogFor?.let { anime ->
        ProgressDialog(
            anime = anime,
            onDismiss = { dialogFor = null },
            onConfirm = { watched, status ->
                viewModel.setProgress(anime, watched, status)
                dialogFor = null
            }
        )
    }
}

@Composable
private fun HistoryRow(
    anime: Anime,
    onOpen: () -> Unit,
    onCompleted: () -> Unit,
    onUpTo: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("history_row_${anime.aniListId}")
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = anime.coverImageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 56.dp, height = 80.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpen)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    anime.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onOpen)
                )
                val meta = listOfNotNull(
                    anime.format?.replace('_', ' '),
                    anime.seasonYear?.toString(),
                    anime.episodes?.let { "$it eps" }
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                if (anime.isTracked) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(
                            onClick = onUpTo,
                            label = {
                                Text(
                                    (anime.watchStatus?.getDisplayName() ?: "Watching") + " · " + anime.progressText
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        IconButton(onClick = onClear) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Remove from list")
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onCompleted, modifier = Modifier.testTag("history_completed_${anime.aniListId}")) {
                            Text("Completed")
                        }
                        OutlinedButton(onClick = onUpTo) { Text("Up to ep…") }
                    }
                }
            }
        }
    }
}
