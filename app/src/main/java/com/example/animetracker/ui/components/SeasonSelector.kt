package com.example.animetracker.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.animetracker.domain.model.Anime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeasonSelector(
    currentAnime: Anime,
    sisterSeasons: List<Anime>,
    onSeasonSelected: (Anime) -> Unit,
    modifier: Modifier = Modifier
) {
    if (sisterSeasons.size <= 1) return // No sister seasons to select between

    val activeIdx = sisterSeasons.indexOfFirst { it.aniListId == currentAnime.aniListId }
    val progressLabel = if (activeIdx != -1) {
        "${currentAnime.getSeasonLabel()} (${activeIdx + 1} of ${sisterSeasons.size})"
    } else {
        currentAnime.getSeasonLabel()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("season_selector_container")
    ) {
        RowHeaderAndIndicator(progressLabel)

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(sisterSeasons) { season ->
                val isSelected = season.aniListId == currentAnime.aniListId
                val label = season.getSeasonLabel()

                ElevatedFilterChip(
                    selected = isSelected,
                    onClick = { if (!isSelected) onSeasonSelected(season) },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.elevatedFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    modifier = Modifier.testTag("season_chip_${season.aniListId}")
                )
            }
        }
    }
}

@Composable
private fun RowHeaderAndIndicator(progressLabel: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        Text(
            text = "Seasons & Franchises",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = progressLabel,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
