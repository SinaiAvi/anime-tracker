package com.example.animetracker.ui.screens

import com.example.animetracker.openSafely
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.animetracker.ui.components.ProgressDialog

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import com.example.animetracker.ui.components.PcEpisodesSection
import com.example.animetracker.ui.components.SeasonSelector
import com.example.animetracker.ui.components.StatusDropdown
import com.example.animetracker.ui.components.WatchLinkSection
import com.example.animetracker.viewmodel.AnimeViewModel

@Composable
fun AnimeDetailsScreen(
    aniListId: Int,
    viewModel: AnimeViewModel,
    onBack: () -> Unit,
    onNavigateToDetails: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // Trigger details load on entry
    LaunchedEffect(aniListId) {
        viewModel.loadAnimeDetails(aniListId)
    }

    val anime by viewModel.selectedAnime.collectAsState()
    val sisterSeasons by viewModel.sisterSeasons.collectAsState()
    val isLoading by viewModel.isDetailsLoading.collectAsState()
    val potentialLink by viewModel.potentialWatchLink.collectAsState()
    val pcState by viewModel.pcState.collectAsState()
    val pcBusy by viewModel.pcBusy.collectAsState()
    val offlineSaved by viewModel.offlineSaved.collectAsState()
    val offlineCopying by viewModel.offlineCopying.collectAsState()
    val offlineError by viewModel.offlineError.collectAsState()
    LaunchedEffect(offlineError) { offlineError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }

    if (isLoading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
    } else if (anime == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Failed to load show details.",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { viewModel.loadAnimeDetails(aniListId) }) {
                    Text("Retry")
                }
            }
        }
    } else {
        val currentAnime = anime!!
        val scrollState = rememberScrollState()

        // Locate adjacent seasons in the ordered sisters list
        val currentIdx = sisterSeasons.indexOfFirst { it.aniListId == currentAnime.aniListId }
        val prevSeason = if (currentIdx > 0) sisterSeasons[currentIdx - 1] else null
        val nextSeason = if (currentIdx != -1 && currentIdx < sisterSeasons.size - 1) sisterSeasons[currentIdx + 1] else null

        Scaffold(
            topBar = {
                DetailsTopBar(
                    title = currentAnime.displayTitle,
                    onBack = onBack
                )
            },
            modifier = modifier.fillMaxSize()
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(scrollState)
            ) {
                // Banner & Cover Image Overlay
                BannerHeader(currentAnime)

                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth()
                ) {
                    // Meta Details Grid
                    MetadataGrid(currentAnime)

                    Spacer(modifier = Modifier.height(16.dp))

                    // Anime Summary Description Block
                    Text(
                        text = "Synopsis",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    Text(
                        text = currentAnime.description ?: "No description provided.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("anime_details_description")
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    // Episode Progress Control Panel
                    var showProgressDialog by remember { mutableStateOf(false) }
                    ProgressControlPanel(
                        anime = currentAnime,
                        onIncrement = { viewModel.incrementEpisode(currentAnime) },
                        onDecrement = { viewModel.decrementEpisode(currentAnime) },
                        onSetProgress = { showProgressDialog = true }
                    )
                    if (showProgressDialog) {
                        ProgressDialog(
                            anime = currentAnime,
                            onDismiss = { showProgressDialog = false },
                            onConfirm = { watched, status ->
                                viewModel.setProgress(currentAnime, watched, status)
                                showProgressDialog = false
                            }
                        )
                    }

                    // Episodes on the PC (Video Capture): ⬇ marks, Download on PC, Play from PC
                    if (pcState.linked) {
                        Spacer(modifier = Modifier.height(20.dp))
                        PcEpisodesSection(
                            anime = currentAnime,
                            state = pcState,
                            busy = pcBusy,
                            onPlay = { ep ->
                                viewModel.pcPlayIntent(context, currentAnime, ep)?.let { context.openSafely(it) }
                            },
                            onDownload = { eps, season -> viewModel.downloadOnPc(currentAnime, eps, season) },
                            onRetry = { viewModel.refreshPc() },
                            onWatchOnline = { ep -> viewModel.watchOnAniplus(context, currentAnime, ep) },
                            saved = offlineSaved[currentAnime.aniListId]?.keys.orEmpty(),
                            copying = offlineCopying.filterKeys { it.first == currentAnime.aniListId }
                                .map { (k, c) -> k.second to (if (c.total > 0) (c.done * 100 / c.total).toInt() else 0) }.toMap(),
                            onSave = { eps -> viewModel.saveToPhone(context, currentAnime, eps) },
                            onDeleteSaved = { ep -> viewModel.deleteFromPhone(context, currentAnime, ep) }
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Tracking Status Selection Chips
                    StatusDropdown(
                        currentStatus = currentAnime.watchStatus,
                        onStatusSelected = { status -> viewModel.updateStatus(currentAnime, status) }
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    // Horizontal Season Chips
                    SeasonSelector(
                        currentAnime = currentAnime,
                        sisterSeasons = sisterSeasons,
                        onSeasonSelected = { clicked -> onNavigateToDetails(clicked.aniListId) }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Franchise previous / next season navigator buttons
                    FranchiseNavigatorSection(
                        prevSeason = prevSeason,
                        nextSeason = nextSeason,
                        onNavigate = { id -> onNavigateToDetails(id) }
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // Watch URL section (AniPlus automatic or helper matching)
                    WatchLinkSection(
                        anime = currentAnime,
                        potentialLink = potentialLink,
                        onConfirmLink = { url, conf -> 
                            viewModel.confirmWatchUrl(url, conf)
                            Toast.makeText(context, "Confirmed watch link!", Toast.LENGTH_SHORT).show()
                        },
                        onDeclineLink = { viewModel.declineWatchUrl() },
                        onUpdateCustomUrls = { watchUrl, episodeUrl ->
                            viewModel.updateCustomWatchUrls(watchUrl, episodeUrl)
                            Toast.makeText(context, "Saved stream configurations!", Toast.LENGTH_SHORT).show()
                        }
                    )

                    Spacer(modifier = Modifier.height(48.dp))
                }
            }
        }
    }
}

@Composable
fun DetailsTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("details_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun BannerHeader(anime: Anime) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .testTag("banner_header")
    ) {
        // Banner Image
        if (anime.bannerImageUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(anime.bannerImageUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = "Banner",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Gradient Backup Panel
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.secondaryContainer
                            )
                        )
                    )
            )
        }

        // Tint shader overlay
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                    )
                )
        )

        // Overlay Cover artwork
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(16.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(anime.coverImageUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = anime.displayTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 90.dp, height = 130.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.DarkGray)
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column {
                Text(
                    text = anime.displayTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (anime.titleEnglish != null && anime.titleEnglish != anime.titleRomaji) {
                    Text(
                        text = anime.titleRomaji,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun MetadataGrid(anime: Anime) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Released",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${anime.season} ${anime.seasonYear ?: "?"}".lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Rating",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = anime.averageScore?.let { "$it%" } ?: "None",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Episodes",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = anime.episodes?.toString() ?: "Unknown",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Status",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = anime.watchStatus?.getDisplayName() ?: "Unsaved",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = if (anime.watchStatus != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ProgressControlPanel(
    anime: Anime,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onSetProgress: () -> Unit = {}
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("progress_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Tap the numbers to type "watched up to episode N"
            Column(modifier = Modifier.clickable(onClick = onSetProgress)) {
                Text(
                    text = "Your Progress (tap to set)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = anime.watchedEpisodes.toString(),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("watched_episodes_text")
                    )
                    Text(
                        text = " / ${anime.episodes ?: "?"}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }

            // Buttons row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onDecrement,
                    enabled = anime.watchedEpisodes > 0,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (anime.watchedEpisodes > 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .testTag("episode_decrement_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Decrement",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                IconButton(
                    onClick = onIncrement,
                    enabled = anime.episodes == null || anime.watchedEpisodes < anime.episodes,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (anime.episodes == null || anime.watchedEpisodes < anime.episodes) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .testTag("episode_increment_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Increment",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun FranchiseNavigatorSection(
    prevSeason: Anime?,
    nextSeason: Anime?,
    onNavigate: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .testTag("franchise_navigator")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Previous Season Button
            if (prevSeason != null) {
                OutlinedButton(
                    onClick = { onNavigate(prevSeason.aniListId) },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("previous_season_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                        contentDescription = "Previous Season"
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "Prev Season",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            text = prevSeason.getSeasonLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                // Friendly status for first season
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "First Season in Group",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Next Season Button
            if (nextSeason != null) {
                Button(
                    onClick = { onNavigate(nextSeason.aniListId) },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("next_season_button")
                ) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Next Season",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                        )
                        Text(
                            text = nextSeason.getSeasonLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                        contentDescription = "Next Season"
                    )
                }
            } else {
                // Friendly status for last season
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Latest Season Released",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
