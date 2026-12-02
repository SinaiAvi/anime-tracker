package com.example.animetracker.player

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.animetracker.AnimeTrackerApp
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.launch

/**
 * "Play from PC": streams a downloaded episode from the PC app (HTTP range requests, so seeking works),
 * remembers where you stopped, and marks the episode watched on your list at 85 %.
 */
@OptIn(UnstableApi::class)
class PcPlayerActivity : ComponentActivity() {

    companion object {
        private const val URL = "url"
        private const val TOKEN = "token"
        private const val ID = "id"
        private const val EP = "ep"
        private const val TITLE = "title"
        const val WATCHED_AT = 0.85

        fun intent(context: Context, url: String, token: String, aniListId: Int, episode: Int, title: String) =
            Intent(context, PcPlayerActivity::class.java)
                .putExtra(URL, url).putExtra(TOKEN, token).putExtra(ID, aniListId).putExtra(EP, episode)
                .putExtra(TITLE, title)

        /**
         * Where to start: the newer of this phone's stop ([localMs] at [localAt] ms) and the PC's ([pcPosSec] at
         * [pcUpdatedSec] s, from the PC's player, VLC & co. or this phone before). 0 = from the start.
         */
        fun startAt(localMs: Long, localAt: Long, pcPosSec: Double?, pcUpdatedSec: Long?, pcWatched: Boolean = false): Long {
            if (pcPosSec == null || pcUpdatedSec == null || pcUpdatedSec * 1000 <= localAt) return localMs
            return if (pcWatched) 0L else (pcPosSec * 1000).toLong()
        }

        /** Watched once 85 % is played (a few-minute clip doesn't count). */
        fun isWatched(positionMs: Long, durationMs: Long): Boolean =
            durationMs >= 60_000L && positionMs >= durationMs * WATCHED_AT
    }

    private var player: ExoPlayer? = null
    private var marked = false
    private var lastSent = 0L
    /** TV: who's watching ("Avi", "Dana", "Avi+Dana") - goes to the PC with the position (its watch log). */
    private var who = ""
    private val pcLink by lazy { (application as AnimeTrackerApp).container.pcLink }
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("pc_player", MODE_PRIVATE) }
    private val key by lazy { "${intent.getIntExtra(ID, 0)}:${intent.getIntExtra(EP, 0)}" }

    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            if (ticks++ % 5 == 0) check()
            overlay()
            updateStats()
            handler.postDelayed(this, 1_000L)
        }
    }

    // ---- Skip intro / Next episode (intro times from AniSkip through the PC; next episode if it's on the PC)
    private var segments: List<com.example.animetracker.data.pclink.PcSegment> = emptyList()
    private var segmentsAsked = false
    private lateinit var skipButton: android.widget.Button
    private var playerView: PlayerView? = null
    private var statsView: android.widget.TextView? = null
    private var decoderName = ""
    private var playingUrl = ""
    private var lastFrames = -1
    private var lastFramesAt = 0L
    private var measuredFps = 0.0

    // ---- Version (original or one of the PC's 4K copies) and the stats panel, like the PC player's "I"
    private val versionNames = mapOf("original" to "Original (the download)", "fast" to "4K Fast (Anime4K)",
        "best" to "4K Best (Real-ESRGAN)", "smooth" to "4K 144 smooth (RIFE + Anime4K)",
        "smooth_best" to "4K 144 Best (RIFE + Real-ESRGAN)")

    private fun versionOf(u: String): String = when {
        u.startsWith("file:") -> "saved"
        "original=1" in u || "copy=original" in u -> "original"
        else -> Regex("[?&]copy=([a-z_]+)").find(u)?.groupValues?.get(1) ?: "auto"
    }

    private fun versionLabel(v: String) = when (v) {
        "saved" -> "Saved on this device"
        "auto" -> "Chosen by the PC"
        else -> versionNames[v] ?: v
    }

    private fun chooseVersion() {
        val p = player ?: return
        val id = intent.getIntExtra(ID, 0)
        val ep = intent.getIntExtra(EP, 0)
        if (playingUrl.startsWith("file:")) {
            Toast.makeText(this, "This is the copy saved on this device.", Toast.LENGTH_SHORT).show()
            return
        }
        val vs = pcLink.versions(id, ep)
        val cur = versionOf(playingUrl)
        val sizes = pcLink.state.value.downloaded[id]?.get(ep)
        val labels = vs.map { v ->
            val mb = (if (v == "original") sizes?.size else sizes?.copies?.get(v))?.let { " · ${it / 1_000_000} MB" } ?: ""
            versionLabel(v) + mb
        }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(if (vs.size > 1) "Play which version?" else "No 4K copy of this episode yet (make one on the PC)")
            .setSingleChoiceItems(labels, vs.indexOf(cur).coerceAtLeast(0)) { d, i ->
                d.dismiss()
                if (vs[i] == cur) return@setSingleChoiceItems
                val u = pcLink.fileUrl(id, ep, original = vs[i] == "original", copy = vs[i]) ?: return@setSingleChoiceItems
                val at = p.currentPosition
                playingUrl = u
                p.setMediaItem(MediaItem.Builder().setUri(u).setMediaId(key).build(), at)
                p.prepare()
                p.play()
                Toast.makeText(this, versionLabel(vs[i]), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toggleStats() {
        val v = statsView ?: return
        v.visibility = if (v.visibility == android.view.View.VISIBLE) android.view.View.GONE else android.view.View.VISIBLE
        updateStats()
    }

    /** Version, video size / codec / frame rate / bit rate, decoder, the screen's mode, frames shown and dropped. */
    private fun updateStats() {
        val v = statsView ?: return
        val p = player ?: return
        if (v.visibility != android.view.View.VISIBLE) return
        val f = p.videoFormat
        val c = p.videoDecoderCounters?.also { it.ensureUpdated() }
        // frames shown per second, measured (some files don't say their frame rate)
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (c != null && p.isPlaying) {
            if (lastFrames >= 0 && nowMs > lastFramesAt) measuredFps =
                (c.renderedOutputBufferCount - lastFrames) * 1000.0 / (nowMs - lastFramesAt)
            lastFrames = c.renderedOutputBufferCount
            lastFramesAt = nowMs
        } else lastFrames = -1
        val id = intent.getIntExtra(ID, 0)
        val ep = intent.getIntExtra(EP, 0)
        val ver = versionOf(playingUrl)
        val file = pcLink.state.value.downloaded[id]?.get(ep)
        val bytes = when (ver) {
            "original" -> file?.size
            "saved" -> runCatching { java.io.File(android.net.Uri.parse(playingUrl).path!!).length() }.getOrNull()
            else -> file?.copies?.get(ver)
        }
        val mbps = if (bytes != null && p.duration > 0) bytes * 8.0 / (p.duration / 1000.0) / 1e6 else null
        val mode = if (android.os.Build.VERSION.SDK_INT >= 30) display?.mode else null
        val rates = if (android.os.Build.VERSION.SDK_INT >= 30)
            display?.supportedModes?.map { it.refreshRate.toInt() }?.distinct()?.sorted() else null
        val codec = f?.sampleMimeType?.substringAfter('/')?.uppercase()?.replace("AVC", "H.264")?.replace("HEVC", "HEVC (H.265)")
        val hw = decoderName.isNotEmpty() && !decoderName.startsWith("c2.android") && !decoderName.startsWith("OMX.google")
        v.text = buildString {
            appendLine("Version   ${versionLabel(ver)}")
            if (f != null) appendLine("Video     ${f.width}×${f.height} · ${codec ?: "?"} · " +
                (if (f.frameRate > 0) "%.3f fps".format(f.frameRate) else "fps not in the file") +
                (mbps?.let { " · %.1f Mb/s".format(it) } ?: ""))
            if (decoderName.isNotEmpty()) appendLine("Decoder   $decoderName (${if (hw) "hardware" else "software"})")
            if (mode != null) appendLine("Screen    ${mode.physicalWidth}×${mode.physicalHeight} @ %.0f Hz".format(mode.refreshRate) +
                (rates?.let { " (can do ${it.joinToString("/")} Hz)" } ?: ""))
            if (c != null) appendLine("Frames    ${c.renderedOutputBufferCount} shown · ${c.droppedBufferCount} dropped" +
                (if (measuredFps > 0) " · %.1f a second now".format(measuredFps) else "") +
                " (max ${c.maxConsecutiveDroppedBufferCount} in a row)")
            appendLine("Buffer    ${p.totalBufferedDuration / 1000} s ahead" +
                (if (playingUrl.startsWith("http")) " · from ${android.net.Uri.parse(playingUrl).host}" else ""))
            append("Info: OK on \"Info\" or the remote's Info key")
        }
    }

    /**
     * Remote control (TV): OK presses "Skip intro" / "Episode N+1" while one shows and the controls are hidden;
     * any other key opens the controls as usual.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_UP) when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_INFO, android.view.KeyEvent.KEYCODE_TV_DATA_SERVICE -> { toggleStats(); return true }
            android.view.KeyEvent.KEYCODE_MENU -> { chooseVersion(); return true }
        }
        val ok = event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
            event.keyCode == android.view.KeyEvent.KEYCODE_ENTER || event.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
        val controls = playerView?.isControllerFullyVisible == true
        if (ok && !controls && ::skipButton.isInitialized) {
            val target = listOf(skipButton, nextButton).firstOrNull { it.visibility == android.view.View.VISIBLE }
            if (target != null) {
                if (event.action == android.view.KeyEvent.ACTION_UP) target.performClick()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
    private lateinit var nextButton: android.widget.Button
    private lateinit var cancelButton: android.widget.Button
    private var countdown = -1          // seconds to the next episode; -1 = not counting
    private var nextCancelled = false

    private fun nextEpisode(): Int? {
        val id = intent.getIntExtra(ID, 0)
        val ep = intent.getIntExtra(EP, 0) + 1
        val saved = (application as AnimeTrackerApp).container.offline.file(id, ep) != null
        return if (saved || pcLink.state.value.downloaded[id]?.containsKey(ep) == true) ep else null
    }

    private fun playNext() {
        val ep = nextEpisode() ?: return
        val id = intent.getIntExtra(ID, 0)
        val url = (application as AnimeTrackerApp).container.offline.file(id, ep)
            ?.let { android.net.Uri.fromFile(it).toString() } ?: pcLink.fileUrl(id, ep) ?: return
        check(final = true)
        startActivity(intent(this, url, intent.getStringExtra(TOKEN) ?: return, id, ep,
            intent.getStringExtra(TITLE) ?: ""))
        finish()
    }

    private fun overlay() {
        val p = player ?: return
        val dur = p.duration
        if (dur <= 0) return
        if (!segmentsAsked) {
            segmentsAsked = true
            lifecycleScope.launch(com.example.animetracker.CrashLog.guard(this, "player")) {
                segments = pcLink.intro(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), dur / 1000.0)
            }
        }
        val t = p.currentPosition / 1000.0
        val seg = segments.firstOrNull { t >= it.start && t < it.end - 2 }
        val credits = seg?.type == "credits" || dur - p.currentPosition < 30_000L
        if (seg != null && seg.type != "credits") {
            skipButton.text = if (seg.type == "recap") "Skip recap" else "Skip intro"
            skipButton.tag = seg.end
            skipButton.visibility = android.view.View.VISIBLE
        } else skipButton.visibility = android.view.View.GONE
        val next = nextEpisode()
        if (credits && next != null && !nextCancelled && p.isPlaying) {
            if (countdown < 0) countdown = 10 else countdown--
            if (countdown <= 0) { playNext(); return }
            nextButton.text = "Episode $next in $countdown s ▶"
            nextButton.visibility = android.view.View.VISIBLE
            cancelButton.visibility = android.view.View.VISIBLE
        } else {
            if (!credits) { countdown = -1; nextCancelled = false }
            nextButton.visibility = android.view.View.GONE
            cancelButton.visibility = android.view.View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val firstUrl = intent.getStringExtra(URL)
        val token = intent.getStringExtra(TOKEN)
        if (firstUrl == null || token == null) {
            finish()
            return
        }
        var url: String = firstUrl
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val view = PlayerView(this).also { playerView = it }.apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
            setShowSubtitleButton(true)
        }
        val root = android.widget.FrameLayout(this)
        root.addView(view)
        fun button(text: String, gravity: Int, onClick: () -> Unit) = android.widget.Button(this).apply {
            this.text = text
            visibility = android.view.View.GONE
            setOnClickListener { onClick() }
            root.addView(this, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, gravity).apply { setMargins(48, 48, 48, 160) })
        }
        skipButton = button("Skip intro", android.view.Gravity.BOTTOM or android.view.Gravity.END) {
            (skipButton.tag as? Double)?.let { player?.seekTo((it * 1000).toLong()) }
            skipButton.visibility = android.view.View.GONE
        }
        nextButton = button("Next episode", android.view.Gravity.BOTTOM or android.view.Gravity.END) { playNext() }
        cancelButton = button("Cancel", android.view.Gravity.BOTTOM or android.view.Gravity.START) {
            nextCancelled = true
            countdown = -1
            nextButton.visibility = android.view.View.GONE
            cancelButton.visibility = android.view.View.GONE
        }
        statsView = android.widget.TextView(this).apply {
            visibility = android.view.View.GONE
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setBackgroundColor(0xB0000000.toInt())
            setPadding(24, 16, 24, 16)
            root.addView(this, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP or android.view.Gravity.START)
                .apply { setMargins(32, 32, 32, 32) })
        }
        // "Version" and "Info" next to the player's own buttons (reachable with the remote like them)
        view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_basic_controls)?.let { bar ->
            fun add(label: String, onClick: () -> Unit) = bar.addView(android.widget.Button(this,
                null, android.R.attr.borderlessButtonStyle).apply {
                text = label
                setTextColor(Color.WHITE)
                isAllCaps = false
                setOnClickListener { onClick() }
            }, 0)
            add("Info") { toggleStats() }
            add("Version") { chooseVersion() }
        }
        setContentView(root)
        askWhoIsWatching()

        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $token"))
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(false)
        val p = ExoPlayer.Builder(this)
            // file:// = the phone's own copy (Save to phone), http = streamed from the PC
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(this, http)))
            .build()
        player = p
        view.player = p
        playingUrl = url
        p.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                                   decoderName: String, initializedTimestampMs: Long,
                                                   initializationDurationMs: Long) {
                this@PcPlayerActivity.decoderName = decoderName
            }
        })
        p.setMediaItem(MediaItem.Builder().setUri(url).setMediaId(key).build())
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (playingUrl.startsWith("http") && versionOf(playingUrl) != "original" && error.errorCode in 4001..4005) {
                    // the 4K copy is too much for this device: the original, same spot
                    url = pcLink.fileUrl(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), original = true)
                        ?: (playingUrl + "&original=1")
                    playingUrl = url
                    val at = p.currentPosition
                    p.setMediaItem(MediaItem.Builder().setUri(url).setMediaId(key).build(), at)
                    p.prepare()
                    p.play()
                    Toast.makeText(this@PcPlayerActivity, "This phone can't play the 4K copy - playing the original.",
                        Toast.LENGTH_LONG).show()
                    return
                }
                Toast.makeText(this@PcPlayerActivity,
                    "Can't play from the PC: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase()
                        .replace('_', ' ')}. Is the PC on and reachable?", Toast.LENGTH_LONG).show()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    if (!nextCancelled && nextEpisode() != null) handler.post { playNext() }
                    check()
                    pcLink.sendPosition(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), p.duration, p.duration, true,
                        who)
                    prefs.edit().remove(key).apply()
                }
            }
        })
        // resume where it was stopped last - here or on the PC (asked first, ~3 s at most)
        val localMs = prefs.getLong(key, 0L)
        val localAt = prefs.getLong("$key:t", 0L)
        lifecycleScope.launch(com.example.animetracker.CrashLog.guard(this, "player")) {
            val pc = kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                pcLink.position(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0))
            }
            val start = startAt(localMs, localAt, pc?.posSec, pc?.updated, pc?.watched == true)
            if (start > 5_000L) {
                p.seekTo(start)
                Toast.makeText(this@PcPlayerActivity, "Resuming at ${start / 60_000}:${"%02d".format(start / 1000 % 60)}" +
                    if (pc != null && start != localMs) " (where you stopped on the PC)" else "", Toast.LENGTH_SHORT).show()
            }
            p.prepare()
            p.playWhenReady = true
        }
        title = intent.getStringExtra(TITLE)
        Toast.makeText(this, "${intent.getStringExtra(TITLE)} - episode ${intent.getIntExtra(EP, 0)}",
            Toast.LENGTH_SHORT).show()
    }

    /** Saves the spot here and tells the PC (every 15 s while playing, and when stopped: [final]). */
    private fun check(final: Boolean = false) {
        val p = player ?: return
        val pos = p.currentPosition
        val dur = p.duration
        if (dur > 0 && p.playbackState != Player.STATE_ENDED && pos > 0) {
            if (dur - pos > 30_000L) prefs.edit().putLong(key, pos).putLong("$key:t", System.currentTimeMillis()).apply()
            else prefs.edit().remove(key).putLong("$key:t", System.currentTimeMillis()).apply()
            val now = System.currentTimeMillis()
            if (pos > 5_000L && (final || (p.isPlaying && now - lastSent >= 15_000L))) {
                lastSent = now
                pcLink.sendPosition(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), pos, dur, final, who)
            }
        }
        if (!marked && dur > 0 && isWatched(pos, dur)) {
            marked = true
            markWatched(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0))
        }
    }

    /**
     * TV only: "Who's watching?" - the household's names (the PC's Netflix profiles) and "Together". The last choice
     * is ready under OK, so one press goes on; the video already plays meanwhile.
     */
    private fun askWhoIsWatching() {
        if (!com.example.animetracker.ui.Tv.isTv(this)) return
        lifecycleScope.launch(com.example.animetracker.CrashLog.guard(this, "who")) {
            val names = pcLink.profiles()
            who = pcLink.watcher()
            if (names.isEmpty() || isFinishing) return@launch
            val choices = names + if (names.size > 1) listOf("Together") else emptyList()
            val values = names + if (names.size > 1) listOf(names.joinToString("+")) else emptyList()
            val current = values.indexOf(who).coerceAtLeast(0)
            android.app.AlertDialog.Builder(this@PcPlayerActivity)
                .setTitle("Who's watching?")
                .setSingleChoiceItems(choices.toTypedArray(), current) { d, i ->
                    who = values[i]
                    lifecycleScope.launch { pcLink.setWatcher(who) }
                    d.dismiss()
                }
                .setOnCancelListener { lifecycleScope.launch { pcLink.setWatcher(who.ifEmpty { values[current] }) } }
                .show()
            if (who.isEmpty()) who = values[current]
        }
    }

    private fun markWatched(aniListId: Int, episode: Int) {
        if (aniListId <= 0 || episode <= 0) return
        val repo = (application as AnimeTrackerApp).container.repository
        lifecycleScope.launch(com.example.animetracker.CrashLog.guard(this, "player")) {
            val anime = repo.getLocalAnime(aniListId) ?: return@launch
            if (anime.watchedEpisodes >= episode) return@launch
            repo.updateUserState(anime, prune = false) { cur ->
                val total = cur.episodes
                val count = maxOf(cur.watchedEpisodes, episode).coerceAtMost(total ?: Int.MAX_VALUE)
                cur.copy(
                    watchedEpisodes = count,
                    watchStatus = if (total != null && count >= total) WatchStatus.COMPLETED else WatchStatus.WATCHING
                )
            }
            Toast.makeText(this@PcPlayerActivity, "Episode $episode marked as watched", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
    }

    override fun onStop() {
        check(final = true)
        handler.removeCallbacks(tick)
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        // a saved (offline) copy watched to the end is deleted - it was only for watching away from the PC
        if (marked && intent.getStringExtra(URL)?.startsWith("file:") == true) {
            (application as AnimeTrackerApp).container.offline.delete(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0))
        }
        super.onDestroy()
    }
}
