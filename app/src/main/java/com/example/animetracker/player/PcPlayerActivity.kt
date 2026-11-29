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
    private val pcLink by lazy { (application as AnimeTrackerApp).container.pcLink }
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("pc_player", MODE_PRIVATE) }
    private val key by lazy { "${intent.getIntExtra(ID, 0)}:${intent.getIntExtra(EP, 0)}" }

    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            if (ticks++ % 5 == 0) check()
            overlay()
            handler.postDelayed(this, 1_000L)
        }
    }

    // ---- Skip intro / Next episode (intro times from AniSkip through the PC; next episode if it's on the PC)
    private var segments: List<com.example.animetracker.data.pclink.PcSegment> = emptyList()
    private var segmentsAsked = false
    private lateinit var skipButton: android.widget.Button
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
            lifecycleScope.launch {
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
        val view = PlayerView(this).apply {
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
        setContentView(root)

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
        p.setMediaItem(MediaItem.Builder().setUri(url).setMediaId(key).build())
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (url.startsWith("http") && "original=1" !in url && error.errorCode in 4001..4005) {
                    url = url + (if ('?' in url) "&" else "?") + "original=1"   // the 4K copy is too much: the original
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
                    pcLink.sendPosition(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), p.duration, p.duration, true)
                    prefs.edit().remove(key).apply()
                }
            }
        })
        // resume where it was stopped last - here or on the PC (asked first, ~3 s at most)
        val localMs = prefs.getLong(key, 0L)
        val localAt = prefs.getLong("$key:t", 0L)
        lifecycleScope.launch {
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
                pcLink.sendPosition(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0), pos, dur, final)
            }
        }
        if (!marked && dur > 0 && isWatched(pos, dur)) {
            marked = true
            markWatched(intent.getIntExtra(ID, 0), intent.getIntExtra(EP, 0))
        }
    }

    private fun markWatched(aniListId: Int, episode: Int) {
        if (aniListId <= 0 || episode <= 0) return
        val repo = (application as AnimeTrackerApp).container.repository
        lifecycleScope.launch {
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
