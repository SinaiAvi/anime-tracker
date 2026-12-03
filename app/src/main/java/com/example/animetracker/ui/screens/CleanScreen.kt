package com.example.animetracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.animetracker.data.pclink.PcClean
import com.example.animetracker.data.pclink.PcCleanItem
import com.example.animetracker.viewmodel.AnimeViewModel

/** Deletes watched videos on the PC, from anywhere the PC can be reached. Nothing is ticked at the start. */
@Composable
fun CleanScreen(viewModel: AnimeViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val list by viewModel.cleanList.collectAsState()
    val busy by viewModel.cleanBusy.collectAsState()
    val note by viewModel.cleanNote.collectAsState()
    var ticked by remember { mutableStateOf(setOf<String>()) }
    var everything by remember { mutableStateOf(false) }
    var onlyCopies by remember { mutableStateOf(false) }
    var forever by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.loadClean() }

    val all = list?.items.orEmpty()
    val shown = all.filter { (everything || it.watched) && it.frees(onlyCopies) > 0 }
    val free = shown.filter { !it.busy }
    val chosen = free.filter { it.id in ticked }     // only what is on screen can be deleted
    val size = PcClean.gb(chosen.sumOf { it.frees(onlyCopies) })
    fun pick(days: Int = 0, keep: Int = 0) {
        ticked = PcClean.watched(all, System.currentTimeMillis() / 1000, days, keep)
    }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("clean_screen")) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Column(Modifier.weight(1f)) {
                Text("Clean space on the PC", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(note ?: list?.drives.orEmpty().joinToString("   ") { "${it.name} ${PcClean.gb(it.free)} free" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { ticked = free.map { it.id }.toSet() }, label = { Text("Select all") })
            AssistChip(onClick = { ticked = emptySet() }, label = { Text("None") })
            AssistChip(onClick = { ticked = free.map { it.id }.toSet() - ticked }, label = { Text("Invert") })
            AssistChip(onClick = { pick(days = 7) }, label = { Text("Watched over a week ago") })
            AssistChip(onClick = { pick(days = 30) }, label = { Text("Over a month ago") })
            AssistChip(onClick = { pick(keep = 2) }, label = { Text("All but the last 2 of each show") })
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(everything, onClick = { everything = !everything }, label = { Text("Show unwatched too") })
            FilterChip(onlyCopies, onClick = { onlyCopies = !onlyCopies }, label = { Text("Only the 4K copies") })
            FilterChip(forever, onClick = { forever = !forever }, label = { Text("Skip the Recycle Bin") })
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (list != null && shown.isEmpty()) item {
                Text("Nothing to clean here.", Modifier.padding(16.dp))
            }
            shown.groupBy { it.show }.forEach { (show, eps) ->
                val ids = eps.filter { !it.busy }.map { it.id }.toSet()
                item(key = "show:$show") {
                    Line(show, PcClean.gb(eps.sumOf { it.frees(onlyCopies) }), ids.isNotEmpty() && ticked.containsAll(ids),
                        ids.isNotEmpty(), bold = true) { on -> ticked = if (on) ticked + ids else ticked - ids }
                }
                items(eps, key = { it.id }) { x ->
                    Line(x.label + detail(x), PcClean.gb(x.frees(onlyCopies)), x.id in ticked && !x.busy, !x.busy) { on ->
                        ticked = if (on) ticked + x.id else ticked - x.id
                    }
                }
            }
        }
        Button(onClick = { ask = true }, enabled = chosen.isNotEmpty() && !busy,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("clean_delete")) {
            Text(if (chosen.isEmpty()) "Nothing selected" else "Delete ${chosen.size}  ·  $size")
        }
    }

    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(if (forever) "Delete for good?" else "Move to the PC's Recycle Bin?") },
        text = {
            val unseen = chosen.count { !it.watched }
            Text((if (onlyCopies) "The 4K copies of " else "") + "${chosen.size} video(s), $size." +
                (if (unseen > 0) "\n\n$unseen of them you haven't watched yet." else "") +
                (if (forever) "\n\nThis can't be undone."
                 else "\n\nYou can put them back on the PC. The space comes free when its Recycle Bin is emptied."))
        },
        confirmButton = {
            TextButton(onClick = {
                ask = false
                viewModel.cleanPc(chosen.map { it.id }, onlyCopies, forever)
                ticked = emptySet()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancel") } }
    )
}

private fun detail(x: PcCleanItem): String =
    if (x.busy) "   in use now" else if (!x.watched) "   not watched" else if (x.copies > 0) "   + 4K copy" else ""

@Composable
private fun Line(text: String, size: String, on: Boolean, enabled: Boolean, bold: Boolean = false,
                 onChange: (Boolean) -> Unit) {
    // the whole row is the button (a remote has one thing to focus, not two)
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!on) }
        .padding(start = if (bold) 0.dp else 20.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
        Text(text, Modifier.weight(1f), fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Text(size, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
