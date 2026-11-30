package com.example.animetracker.ui.screens

import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.ui.components.AccountCard
import com.example.animetracker.ui.components.SearchBar
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.OutlinedButton
import com.example.animetracker.ui.components.SeasonGroupCard
import com.example.animetracker.viewmodel.AnimeViewModel

import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.FilterChipDefaults
import com.example.animetracker.domain.model.WatchStatus

@Composable
fun MyListScreen(
    viewModel: AnimeViewModel,
    onSeasonClick: (Anime) -> Unit,
    onAddWatchedShows: () -> Unit,
    modifier: Modifier = Modifier
) {
    val account by viewModel.account.collectAsState()
    val pcState by viewModel.pcState.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val lastSyncAt by viewModel.lastSyncAt.collectAsState()
    val groupedList by viewModel.savedGroupedAnime.collectAsState()
    val myListQuery by viewModel.myListSearchQuery.collectAsState()
    val selectedStatus by viewModel.myListStatusFilter.collectAsState()
    val expandedGroups by viewModel.expandedGroupIds.collectAsState()
    val pcLinked = viewModel.pcState.collectAsState().value.linked

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("mylist_screen")
    ) {
        // the title, account, filter and chips scroll away with the list (on a TV they'd fill the screen)
        val header: @Composable () -> Unit = {
          Column {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "My Progress Tracking",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Saves automatically on episode or status completion",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            AccountCard(
                account = account,
                syncState = syncState,
                lastSyncAt = lastSyncAt,
                signInUrl = viewModel.signInUrl(),
                onSyncNow = { viewModel.syncNow() },
                onSignOut = { viewModel.signOut() },
                onSignInFromPc = if (pcLinked) ({ viewModel.signInFromPc() }) else null
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onAddWatchedShows,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_watched_shows_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add shows you've already watched")
            }
            Spacer(modifier = Modifier.height(12.dp))

            SearchBar(
                query = myListQuery,
                onQueryChange = { viewModel.setMyListSearchQuery(it) },
                placeholder = "Filter tracking list..."
            )
            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                item {
                    ElevatedFilterChip(
                        selected = selectedStatus == null,
                        onClick = { viewModel.setMyListStatusFilter(null) },
                        label = { Text("All") },
                        colors = FilterChipDefaults.elevatedFilterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("status_chip_all")
                    )
                }
                items(WatchStatus.values()) { status ->
                    ElevatedFilterChip(
                        selected = selectedStatus == status,
                        onClick = { viewModel.setMyListStatusFilter(status) },
                        label = { Text(status.getDisplayName()) },
                        colors = FilterChipDefaults.elevatedFilterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("status_chip_${status.name}")
                    )
                }
                // groups start closed; one button opens / closes them all (fast to move through on a TV)
                item {
                    val anyOpen = groupedList.any { expandedGroups.contains(it.groupId) }
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            if (anyOpen) viewModel.collapseAllGroups()
                            else viewModel.expandAllGroups(groupedList.map { it.groupId })
                        },
                        modifier = Modifier.testTag("groups_open_close_all")
                    ) {
                        Icon(
                            if (anyOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (anyOpen) "Close all" else "Open all")
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
          }
        }
        if (groupedList.isEmpty()) {
            header()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Empty",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Your Watch List is Empty",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Go search AniList on the Discover tab, select a status or increment watched episodes to organize seasons automatically!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("mylist_grouped_seasons")
            ) {
                item(key = "header") { header() }
                items(groupedList.distinctBy { it.groupId }, key = { "g_" + it.groupId }) { group ->
                    val isCollapsed = !expandedGroups.contains(group.groupId)
                    SeasonGroupCard(
                        group = group,
                        expanded = !isCollapsed,
                        onToggleExpand = { viewModel.toggleGroupExpanded(group.groupId) },
                        onSeasonClick = onSeasonClick,
                        onIncrementClick = { anime -> viewModel.incrementEpisode(anime) },
                        onMarkWatched = { items -> viewModel.markSeasonsWatched(items) },
                        onAddPlanned = { item -> viewModel.addToPlanned(item) },
                        pcBadge = { anime -> com.example.animetracker.ui.components.pcBadge(anime, pcState) },
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                item {
                    Spacer(modifier = Modifier.height(80.dp)) // Padding for bottom nav
                }
            }
        }
    }
}
