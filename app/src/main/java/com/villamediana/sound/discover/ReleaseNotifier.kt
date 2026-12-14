package com.villamediana.sound.discover

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.villamediana.sound.MainActivity
import com.villamediana.sound.Notifications
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import coil3.toBitmap
import java.util.concurrent.TimeUnit

/** "Música nova de Anitta": one notice per release (its cover, a tap opens it), or one summing up many. */
object ReleaseNotifier {
    /** More than this at once (the first look after a long time offline): one notice for all. */
    const val MAX_SINGLE = 3

    @SuppressLint("MissingPermission")
    suspend fun post(context: Context, releases: List<NewRelease>) {
        if (releases.isEmpty()) return
        val manager = NotificationManagerCompat.from(context)
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed || !manager.areNotificationsEnabled()) return
        Notifications.createChannels(context)
        if (releases.size > MAX_SINGLE) {
            val lines = releases.map { "${it.artist} · ${it.release.title}" }
            val style = NotificationCompat.InboxStyle()
            lines.take(6).forEach(style::addLine)
            if (lines.size > 6) style.setSummaryText(context.getString(R.string.releases_notif_more, lines.size - 6))
            manager.notify(
                Notifications.ID_RELEASES,
                builder(context, open(context, null, Notifications.ID_RELEASES))
                    .setContentTitle(context.getString(R.string.releases_notif_many_title))
                    .setContentText(lines.joinToString(", "))
                    .setStyle(style)
                    .build(),
            )
            return
        }
        for (r in releases) {
            val id = Notifications.ID_RELEASE + (r.release.url.hashCode() and 0xffff)
            val title = context.getString(if (r.release.single) R.string.releases_notif_song else R.string.releases_notif_album, r.artist)
            val cover = r.release.thumbnailUrl?.let { cover(context, it) }
            manager.notify(
                id,
                builder(context, open(context, r.release.url, id))
                    .setContentTitle(title)
                    .setContentText(r.release.title)
                    .apply { if (cover != null) setLargeIcon(cover) }
                    .build(),
            )
        }
    }

    private fun builder(context: Context, tap: PendingIntent) =
        NotificationCompat.Builder(context, Notifications.CHANNEL_RELEASES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)

    /** The release's page in the app (the same path as a shared link); null: just the app. */
    private fun open(context: Context, url: String?, id: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (url != null) { action = Intent.ACTION_VIEW; data = Uri.parse(url) } }
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private suspend fun cover(context: Context, url: String): Bitmap? = runCatching {
        val request = coil3.request.ImageRequest.Builder(context).data(url).size(COVER_PX).build()
        val image = coil3.SingletonImageLoader.get(context).execute(request).image ?: return@runCatching null
        image.toBitmap()
    }.getOrNull()

    private const val COVER_PX = 256
}

/** Once a day, with internet: the followed artists' pages, and a notice for what came out. */
class NewReleasesWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val graph = SoundApplication.graph
        if (!graph.settings.current().releaseAlerts) return Result.success()
        val found = runCatching { graph.newReleases.check() }.getOrElse { return Result.retry() }
        ReleaseNotifier.post(applicationContext, found)
        return Result.success()
    }

    companion object {
        private const val NAME = "new-releases"

        /** On: a look a day (with internet, battery not low). Off: nothing scheduled. */
        fun sync(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            wm.enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<NewReleasesWorker>(1, TimeUnit.DAYS).setConstraints(constraints).build(),
            )
        }
    }
}
