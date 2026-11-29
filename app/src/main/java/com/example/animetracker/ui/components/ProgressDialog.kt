package com.example.animetracker.ui.components

import com.example.animetracker.ui.rememberTvField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus

/**
 * "I watched up to episode N" — for entering past viewing in one step instead of tapping +1.
 * [onConfirm] gets the episode count and the chosen status (null = decide automatically).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ProgressDialog(
    anime: Anime,
    onDismiss: () -> Unit,
    onConfirm: (watched: Int, status: WatchStatus?) -> Unit
) {
    val total = anime.episodes
    var count by remember { mutableIntStateOf(anime.watchedEpisodes) }
    var text by remember { mutableStateOf(anime.watchedEpisodes.toString()) }
    var status by remember { mutableStateOf<WatchStatus?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watched up to…") },
        text = {
            Column {
                Text(anime.displayTitle, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val tvf1 = rememberTvField()
                    OutlinedTextField(readOnly = tvf1.readOnly, 
                        value = text,
                        onValueChange = { new ->
                            val digits = new.filter { it.isDigit() }.take(4)
                            text = digits
                            digits.toIntOrNull()?.let { count = it.coerceIn(0, total ?: 9999) }
                        },
                        label = { Text("Episode") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.then(tvf1.modifier)
                            .width(120.dp)
                            .testTag("progress_dialog_input")
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("of ${total ?: "?"}", style = MaterialTheme.typography.bodyLarge)
                }
                if (total != null && total > 1) {
                    Slider(
                        value = count.toFloat(),
                        onValueChange = {
                            count = it.toInt()
                            text = count.toString()
                        },
                        valueRange = 0f..total.toFloat(),
                        steps = (total - 1).coerceIn(0, 200),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("Status (optional)", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(WatchStatus.WATCHING, WatchStatus.COMPLETED, WatchStatus.PAUSED, WatchStatus.DROPPED)
                        .forEach { s ->
                            FilterChip(
                                selected = status == s,
                                onClick = { status = if (status == s) null else s },
                                label = { Text(s.getDisplayName()) }
                            )
                        }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(count, status) },
                modifier = Modifier.testTag("progress_dialog_save")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
