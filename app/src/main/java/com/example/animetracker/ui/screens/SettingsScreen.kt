package com.example.animetracker.ui.screens

import com.example.animetracker.openSafely
import com.example.animetracker.ui.rememberTvField
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.animetracker.data.notify.Notifier
import com.example.animetracker.data.pclink.PcLinkConfig
import com.example.animetracker.data.pclink.PcLinkState
import com.example.animetracker.viewmodel.AnimeViewModel
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

@Composable
fun SettingsScreen(viewModel: AnimeViewModel, modifier: Modifier = Modifier, onClean: () -> Unit = {}) {
    val pc by viewModel.pcState.collectAsState()
    val busy by viewModel.pcBusy.collectAsState()
    LaunchedEffect(pc.linked) { if (pc.linked) viewModel.refreshPc() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        PcLinkCard(pc, busy, viewModel)
        if (pc.linked) PcDownloadsCard(pc)
        if (pc.linked) SectionCard(Icons.Default.Computer, "Space on the PC") {
            Muted("Delete episodes and movies you watched from the PC, also when you're away from home.")
            OutlinedButton(onClick = onClean, modifier = Modifier.testTag("open_clean")) { Text("Clean space…") }
        }
        if (pc.linked) SendLinkCard(viewModel)
        if (pc.linked) OfflineCard(viewModel)
        TailscaleCard()
        NotificationsCard(viewModel)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionCard(icon: ImageVector, title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PcLinkCard(pc: PcLinkState, busy: Boolean, viewModel: AnimeViewModel) {
    val context = LocalContext.current
    var typing by rememberSaveable { mutableStateOf(false) }

    fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { viewModel.pairPcFromText(it.rawValue) }
            .addOnFailureListener {
                android.widget.Toast.makeText(context, "The scanner isn't available - point the phone's camera at " +
                    "the QR code instead, or type it in.", android.widget.Toast.LENGTH_LONG).show()
            }
    }

    SectionCard(Icons.Default.Computer, "PC link (Video Capture)") {
        val cfg = pc.config
        if (cfg == null) {
            Muted((if (viewModel.isTv) "Link this TV" else "Link this phone") + " to the Video Capture app on your PC: see which episodes are downloaded there (⬇), " +
                "ask the PC to download an episode or a whole season, play PC files here, and get a " +
                "notification when they're ready. No cloud: your PC is the server.")
            val find by viewModel.pcFind.collectAsState()
            if (viewModel.isTv) Muted("On the PC: Settings → Phone → tick \"Let the Anime Tracker phone app connect\". " +
                "Then find the PC here and click Allow on the PC.")
            else Muted("On the PC: Settings → Phone → tick \"Let the Anime Tracker phone app connect\". Then scan the QR " +
                "code shown there - with the button below or simply with the phone's camera - or find the PC on " +
                "this Wi-Fi and click Allow on the PC.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!viewModel.isTv) Button(onClick = { scan() }, enabled = !busy, modifier = Modifier.testTag("pc_scan_button")) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan QR code")
                }
                val findButton: @Composable () -> Unit = {
                    Text(if (find.searching) "Looking…" else if (find.found != null) "Search again" else "Find the PC")
                }
                // stays enabled while looking: a disabled button loses the remote's focus (findPcs ignores repeats)
                if (viewModel.isTv) Button(onClick = { viewModel.findPcs() },
                    modifier = Modifier.testTag("pc_find_button")) { findButton() }
                else OutlinedButton(onClick = { viewModel.findPcs() },
                    modifier = Modifier.testTag("pc_find_button")) { findButton() }
                OutlinedButton(onClick = { typing = !typing }) { Text("Type it in") }
            }
            if (find.searching) Muted("Looking for Video Capture on this network…")
            find.found?.forEach { found ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(found.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Muted(if (find.asking == found) "Click Allow on the PC…" else "${found.host} · port ${found.port}")
                    }
                    Button(onClick = { viewModel.pairByAsking(found) },
                        modifier = Modifier.testTag("pc_found_link")) { Text("Link") }
                }
            }
            if (busy) CircularProgressIndicator(modifier = Modifier.size(24.dp))
            if (typing) ManualEntry(onLink = { viewModel.pairPc(it) })
        } else {
            val via = pc.host?.let { if (PcLinkConfig.isTailscale(it)) "$it (Tailscale)" else "$it (home network)" }
            Text(cfg.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            when {
                pc.checking && !pc.connected -> Muted("Connecting…")
                pc.connected -> {
                    val eps = pc.downloaded.values.sumOf { it.size }
                    Text("Connected via $via · $eps episodes of ${pc.downloaded.size} shows on the PC",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                else -> Text(pc.error ?: "Not connected", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            if (pc.requested.isNotEmpty()) Muted("Waiting for ${pc.requested.size} episode(s) you asked for.")
            Muted("Addresses: " + cfg.hosts.joinToString(", ") { if (PcLinkConfig.isTailscale(it)) "$it (Tailscale)" else it } +
                " · port ${cfg.port}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.refreshPc() }, enabled = !busy) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Check")
                }
                if (!viewModel.isTv) OutlinedButton(onClick = { scan() }, enabled = !busy) { Text("Scan again") }
                TextButton(onClick = { viewModel.unlinkPc() }) { Text("Unlink") }
            }
        }
    }
}

@Composable
private fun ManualEntry(onLink: (PcLinkConfig) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf(PcLinkConfig.DEFAULT_PORT.toString()) }
    var code by rememberSaveable { mutableStateOf("") }
    val cfg = remember(address, port, code) { PcLinkConfig.manual(address, port, code) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val tvf5 = rememberTvField()
        OutlinedTextField(address, { address = it }, label = { Text("PC address (e.g. 192.168.1.20, 100.x.y.z)") },
            singleLine = true, modifier = Modifier.then(tvf5.modifier).fillMaxWidth(), readOnly = tvf5.readOnly)
        val tvf6 = rememberTvField()
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.then(tvf6.modifier).fillMaxWidth(), readOnly = tvf6.readOnly)
        val tvf7 = rememberTvField()
        OutlinedTextField(code, { code = it.trim() }, label = { Text("Code") }, singleLine = true,
            modifier = Modifier.then(tvf7.modifier).fillMaxWidth(), readOnly = tvf7.readOnly)
        Button(onClick = { cfg?.let(onLink) }, enabled = cfg != null) { Text("Link") }
    }
}

@Composable
private fun PcDownloadsCard(pc: PcLinkState) {
    val st = pc.status ?: return
    SectionCard(Icons.Default.Computer, "Downloads on the PC") {
        val chrome = st.chromeSeenAgo
        Muted(buildString {
            append(if (st.paused) "Auto-download is paused on the PC. " else "Auto-download is on. ")
            append(when {
                chrome == null -> "Chrome with the Video Capture extension hasn't checked in - open Chrome on the PC."
                chrome < 120 -> "Chrome is connected."
                else -> "Chrome last checked in ${chrome / 60} min ago - is it open on the PC?"
            })
        })
        if (st.inChrome.isNotEmpty()) {
            Text("Trying servers now", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            st.inChrome.forEach { Muted("• $it") }
        }
        if (st.line.isNotEmpty()) {
            Text("In line (${st.line.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            st.line.take(8).forEach { Muted("• $it") }
            if (st.line.size > 8) Muted("… and ${st.line.size - 8} more")
        }
        val downloading = pc.busy.values.filter { it.state == "downloading" }
        if (downloading.isNotEmpty()) {
            Text("Downloading", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Muted("${downloading.size} episode(s)" + downloading.mapNotNull { it.progress }
                .takeIf { it.isNotEmpty() }?.let { p -> " · " + p.joinToString(", ") { "${(it * 100).toInt()}%" } }.orEmpty())
        }
        if (st.history.isNotEmpty()) {
            HorizontalDivider()
            Text("Recent", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            st.history.take(6).forEach { h -> Muted((if (h.ok) "✓ " else "✗ ") + "${h.label}: ${h.text}") }
        }
    }
}

@Composable
private fun SendLinkCard(viewModel: AnimeViewModel) {
    var link by rememberSaveable { mutableStateOf("") }
    SectionCard(Icons.Default.Computer, "Download a torrent on the PC") {
        Muted("Films that are free to share (Internet Archive, Blender). The PC checks the link and downloads it.")
        val tvf = rememberTvField()
        OutlinedTextField(link, { link = it }, label = { Text("Magnet or page link") }, singleLine = true,
            modifier = Modifier.then(tvf.modifier).fillMaxWidth(), readOnly = tvf.readOnly)
        OutlinedButton(onClick = { viewModel.sendLinkToPc(link); link = "" }, enabled = link.isNotBlank()) { Text("Send to the PC") }
    }
}

@Composable
private fun OfflineCard(viewModel: AnimeViewModel) {
    val saved by viewModel.offlineSaved.collectAsState()
    val count = saved.values.sumOf { it.size }
    SectionCard(Icons.Default.Computer, if (viewModel.isTv) "Saved on the TV" else "Saved on the phone") {
        Muted("Save episodes from the PC to watch without the PC or internet (show page → On your PC → 📱). A saved " +
            "episode is deleted after you watch it.")
        Muted("$count episode(s) · ${viewModel.offlineUsedBytes() / 1_048_576} MB")
        if (count > 0) OutlinedButton(onClick = { viewModel.deleteAllFromPhone() }) { Text("Delete all from the phone") }
    }
}

@Composable
private fun TailscaleCard() {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    SectionCard(Icons.Default.VpnLock, "Away from home (Tailscale, free)") {
        Muted("At home the phone reaches the PC over your Wi-Fi. Away from home it can reach it through Tailscale - " +
            "free for personal use, encrypted, no router setup and no cloud storage.")
        if (open) {
            Muted("1. On the PC: install Tailscale from tailscale.com/download and sign in.\n" +
                "2. On this phone: install Tailscale from the Play Store and sign in with the same account.\n" +
                "3. The PC gets an address like 100.x.y.z. In Video Capture → Settings → Phone it now appears under " +
                "the QR code - scan the code again so this phone knows it.\n" +
                "4. Keep Tailscale switched on on the phone (it shows as a VPN). The PC must be on with Video Capture " +
                "running (it can sit in the tray).\n" +
                "If the phone still can't connect, allow Video Capture in Windows Firewall for public networks too.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    context.openSafely(Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=com.tailscale.ipn")),
                        "No Play Store here - search for Tailscale in this device's app store.")
                }) { Text("Tailscale on Play Store") }
            }
        }
        TextButton(onClick = { open = !open }) { Text(if (open) "Hide steps" else "How to set it up") }
    }
}

@Composable
private fun NotificationsCard(viewModel: AnimeViewModel) {
    val context = LocalContext.current
    val downloads by viewModel.notifyDownloads.collectAsState()
    val episodes by viewModel.notifyEpisodes.collectAsState()
    var allowed by remember { mutableStateOf(Notifier.allowed(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = Notifier.allowed(context)
    }
    SectionCard(Icons.Default.Notifications, "Notifications") {
        SwitchRow("Episode downloaded on the PC", "For episodes you asked the PC to download from this phone.",
            downloads) { viewModel.setNotifyDownloads(it) }
        SwitchRow("New episode out", "Shows you're watching, from AniList's airing schedule - announced twice a day, at 08:00 and 20:00.",
            episodes) { viewModel.setNotifyEpisodes(it) }
        var exact by remember { mutableStateOf(com.example.animetracker.data.notify.BackgroundChecks.exactAllowed(context)) }
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            exact = com.example.animetracker.data.notify.BackgroundChecks.exactAllowed(context)
            allowed = Notifier.allowed(context)
            onPauseOrDispose { }
        }
        if (episodes && !exact && Build.VERSION.SDK_INT >= 31) {
            Muted("Android may announce new episodes up to an hour after 08:00 / 20:00. To get them on time, allow " +
                "\"Alarms & reminders\" for this app.")
            OutlinedButton(onClick = {
                context.openSafely(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + context.packageName)),
                    "This device has no \"Alarms & reminders\" setting - new episodes are announced within the hour.")
            }) { Text("Allow alarms & reminders") }
        }
        if (!allowed) {
            Text("Notifications are off for this app.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else context.openSafely(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    "Open the device's Settings → Apps → Anime Tracker → Notifications.")
            }) { Text("Allow notifications") }
        }
    }
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Muted(text)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
