package com.example.animetracker.ui.components

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.animetracker.data.sync.AniListAccount
import com.example.animetracker.data.sync.SyncState

/** Sign-in prompt when signed out; account + sync status when signed in. */
@Composable
fun AccountCard(
    account: AniListAccount?,
    syncState: SyncState,
    lastSyncAt: Long,
    signInUrl: String?,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    /** Linked to the PC: sign in with the PC's AniList account (a TV has no browser for the sign-in page). */
    onSignInFromPc: (() -> Unit)? = null
) {
    val context = LocalContext.current
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("account_card")
    ) {
        if (account == null) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    "Sync with AniList",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Keep your list the same on your phone, your PC and the AniList website.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (syncState is SyncState.Error) {
                    Spacer(Modifier.size(6.dp))
                    Text(syncState.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.size(10.dp))
                Button(
                    onClick = {
                        if (signInUrl == null) {
                            Toast.makeText(
                                context,
                                "AniList is not set up in this build: add ANILIST_CLIENT_ID to the .env file.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(signInUrl)))
                            } catch (e: android.content.ActivityNotFoundException) {
                                Toast.makeText(context, "No web browser here - link the PC (Settings), then use " +
                                    "\"Sign in with the PC's account\".", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier.testTag("anilist_sign_in_button")
                ) { Text("Sign in with AniList") }
                if (onSignInFromPc != null) {
                    Spacer(Modifier.size(6.dp))
                    androidx.compose.material3.OutlinedButton(onClick = onSignInFromPc,
                        modifier = Modifier.testTag("anilist_from_pc_button")) { Text("Sign in with the PC's account") }
                }
            }
            return@Card
        }

        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (account.avatarUrl != null) {
                AsyncImage(
                    model = account.avatarUrl,
                    contentDescription = "AniList avatar",
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                )
            } else {
                Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(40.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    account.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val status = when (syncState) {
                    SyncState.Syncing -> "Syncing…"
                    is SyncState.Error -> syncState.message
                    SyncState.Idle -> if (lastSyncAt > 0) {
                        "Synced " + DateUtils.getRelativeTimeSpanString(
                            lastSyncAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                        )
                    } else {
                        "Not synced yet"
                    }
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (syncState is SyncState.Error) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("sync_status_text")
                )
            }
            Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (syncState == SyncState.Syncing) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onSyncNow, modifier = Modifier.testTag("sync_now_button")) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync now")
                    }
                }
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Account options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Sign out") },
                        onClick = {
                            menuOpen = false
                            onSignOut()
                        }
                    )
                }
            }
        }
    }
}
