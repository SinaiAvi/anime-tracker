package com.example.animetracker.data.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.animetracker.MainActivity
import com.example.animetracker.data.pclink.Requested

/** "Episode N is on your PC" and "New episode out" notifications. Tapping one opens the show. */
object Notifier {
    const val CHANNEL_PC = "pc_downloads"
    const val CHANNEL_AIRING = "new_episodes"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_PC, "Downloaded on the PC",
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "An episode you asked the PC to download is ready"
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_AIRING, "New episodes",
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "A new episode of a show you're watching is out"
        })
    }

    fun allowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context,
            Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Opens the show's page in the app (animetracker://anime/<id>). */
    private fun open(context: Context, aniListId: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("animetracker://anime/$aniListId"), context,
            MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, aniListId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun post(context: Context, id: Int, channel: String, title: String, text: String, aniListId: Int) {
        if (!allowed(context)) return
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(context, aniListId))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            // permission withdrawn meanwhile
        }
    }

    /** One notification per show: "Episode 3 is on your PC" / "Episodes 3, 4 are on your PC". */
    fun pcDownloaded(context: Context, done: List<Requested>) {
        done.groupBy { it.aniListId }.forEach { (id, eps) ->
            val nums = eps.map { it.episode }.sorted()
            val text = if (nums.size == 1) "Episode ${nums[0]} is downloaded on your PC."
                       else "Episodes ${nums.joinToString(", ")} are downloaded on your PC."
            post(context, 100_000 + id % 900_000, CHANNEL_PC, eps.first().title.ifBlank { "Downloaded" }, text, id)
        }
    }

    fun offlineSaved(context: Context, aniListId: Int, label: String) =
        post(context, 3_500_000 + aniListId % 100_000, CHANNEL_PC, "Saved on the phone",
            "$label - you can watch it without the PC.", aniListId)

    fun newEpisode(context: Context, aniListId: Int, title: String, episode: Int) {
        val text = "Episode $episode is out."
        post(context, 2_000_000 + (aniListId % 1_000_000), CHANNEL_AIRING, title, text, aniListId)
    }
}
