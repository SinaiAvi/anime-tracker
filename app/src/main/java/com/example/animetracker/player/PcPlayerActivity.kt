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

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(URL)
        val token = intent.getStringExtra(TOKEN)
        if (url == null || token == null) {
            finish()
            return
        }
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
        setContentView(view)

        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf("Authorization" to "Bearer $token"))
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(false)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .build()
        player = p
        view.player = p
        p.setMediaItem(MediaItem.Builder().setUri(url).setMediaId(key).build())
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@PcPlayerActivity,
                    "Can't play from the PC: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase()
                        .replace('_', ' ')}. Is the PC on and reachable?", Toast.LENGTH_LONG).show()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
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
        super.onDestroy()
    }
}
