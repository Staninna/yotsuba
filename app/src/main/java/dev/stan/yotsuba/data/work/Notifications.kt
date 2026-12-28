package dev.stan.yotsuba.data.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import dev.stan.yotsuba.MainActivity
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.RefreshSummary
import dev.stan.yotsuba.data.cloud.SyncProgress
import dev.stan.yotsuba.domain.text.Urls
import java.util.UUID

class Notifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(REPLIES, context.getString(R.string.channel_replies), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(PROGRESS, context.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    /** One notification for the whole refresh; it opens the thread when only one has news. */
    fun newReplies(summary: RefreshSummary) {
        if (!manager.areNotificationsEnabled()) return
        val replies = context.resources.getQuantityString(R.plurals.replies_new, summary.newUnread, summary.newUnread)
        val thread = summary.onlyThread
        val text = thread?.displayTitle
            ?: context.resources.getQuantityString(R.plurals.in_threads, summary.threadsWithNew, summary.threadsWithNew)
        val open = Intent(context, MainActivity::class.java)
        if (thread != null) {
            open.setAction(Intent.ACTION_VIEW).setData(Uri.parse(Urls.threadWebUrl(thread.board, thread.threadNo)))
        } else {
            open.putExtra(MainActivity.OPEN_WATCHING, true)
        }
        manager.notify(
            REPLIES_ID,
            NotificationCompat.Builder(context, REPLIES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(replies)
                .setContentText(text)
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
                .setAutoCancel(true)
                .build(),
        )
    }

    fun describe(progress: SyncProgress): String = context.getString(
        when (progress.phase) {
            SyncProgress.Phase.COMPARING -> R.string.sync_comparing
            SyncProgress.Phase.UPLOADING -> R.string.sync_uploading
            SyncProgress.Phase.DOWNLOADING -> R.string.sync_downloading
            SyncProgress.Phase.MAKING_ROOM -> R.string.sync_making_room
        },
    )

    fun importing(): String = context.getString(R.string.import_running)

    fun progress(work: UUID, text: String, done: Int, total: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(context, PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentText(if (total > 0) context.getString(R.string.progress_of, done, total) else null)
            .setProgress(total, done, total == 0)
            .setContentIntent(
                PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .addAction(0, context.getString(R.string.stop), WorkManager.getInstance(context).createCancelPendingIntent(work))
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private companion object {
        const val REPLIES = "bookmarks"
        const val PROGRESS = "progress"
        const val REPLIES_ID = 4001
        const val PROGRESS_ID = 4002
    }
}
