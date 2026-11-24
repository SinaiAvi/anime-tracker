package com.example.animetracker.ui.components

import com.example.animetracker.data.franchise.FranchiseItem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.SeasonGroup

@Composable
fun SeasonGroupCard(
    group: SeasonGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSeasonClick: (Anime) -> Unit,
    onIncrementClick: ((Anime) -> Unit)? = null,
    onMarkWatched: ((List<FranchiseItem>) -> Unit)? = null,
    onAddPlanned: ((FranchiseItem) -> Unit)? = null,
    /** "⬇ 3 on PC · 1 new" per season (PC link), null = none. */
    pcBadge: (Anime) -> String? = { null },
    modifier: Modifier = Modifier
) {
    val pcNew = group.seasons.sumOf { s -> pcBadge(s)?.substringAfter(" · ", "")?.substringBefore(" new")?.toIntOrNull() ?: 0 }
    val arrowRotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("season_group_card_${group.groupId}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column {
            // Group Header Click Target
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Folder / Series icon
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.List,
                        contentDescription = "Group",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                // Titles
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.groupTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    val next = group.nextMissing.firstOrNull()
                    Text(
                        text = "${group.seasons.size} on your list" + when {
                            next == null -> ""
                            group.newSeason -> "  ·  New: ${next.label} is out!"
                            else -> "  ·  ${next.label} " + releaseText(next)
                        } + if (pcNew > 0) "  ·  ⬇ $pcNew new on PC" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (group.newSeason) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (group.newSeason) FontWeight.Bold else FontWeight.Normal
                    )
                }

                // Expand Chevron
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .rotate(arrowRotation)
                )
            }

            // Expanded seasons listing
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                ) {
                    group.seasons.forEachIndexed { idx, season ->
                        Column {
                            // Label season sequence, e.g. "Season 1" or "Movie 2020"
                            val seasonNumberText = (group.labels[season.aniListId] ?: season.getSeasonLabel()) +
                                (pcBadge(season)?.let { "   $it" } ?: "")
                            Text(
                                text = seasonNumberText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            
                            AnimeCard(
                                anime = season,
                                onClick = { onSeasonClick(season) },
                                onIncrementClick = if (onIncrementClick != null) { { onIncrementClick(season) } } else null,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (idx < group.seasons.size - 1) {
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }
                    }

                    // Smart rows: earlier seasons that aren't on the list, and the next / announced season
                    if (group.earlierMissing.isNotEmpty() && onMarkWatched != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        SmartRow(
                            text = "Not on your list: " + group.earlierMissing.joinToString { it.label },
                            action = "Mark watched",
                            onClick = { onMarkWatched(group.earlierMissing) },
                            tag = "mark_earlier_${group.groupId}"
                        )
                    }
                    if (onAddPlanned != null) {
                        group.movies.take(4).forEach { item ->
                            Spacer(modifier = Modifier.height(8.dp))
                            SmartRow(
                                text = "${item.label} · ${item.title}",
                                action = "Add",
                                onClick = { onAddPlanned(item) },
                                tag = "add_movie_${item.id}"
                            )
                        }
                        group.nextMissing.take(2).forEach { item ->
                            Spacer(modifier = Modifier.height(8.dp))
                            SmartRow(
                                text = "${item.label} · ${item.title} (${releaseText(item)})",
                                action = "Add",
                                onClick = { onAddPlanned(item) },
                                tag = "add_next_${item.id}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartRow(text: String, action: String, onClick: () -> Unit, tag: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        androidx.compose.material3.TextButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
            Text(action)
        }
    }
}

private fun releaseText(item: FranchiseItem): String = when (item.status) {
    "NOT_YET_RELEASED" -> "announced" + (item.year?.let { " $it" } ?: "")
    "RELEASING" -> "airing now"
    "FINISHED" -> "out"
    else -> ""
}
