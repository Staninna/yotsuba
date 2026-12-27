package dev.stan.yotsuba.data.work

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.YotsubaApp
import dev.stan.yotsuba.data.cloud.CloudSync
import dev.stan.yotsuba.data.vault.PickedFolder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The app's parts, or null while the system runs a backup or restore: the process then holds
 * a bare Application, and there is no database to open.
 */
private val CoroutineWorker.app: AppContainer?
    get() = (applicationContext as? YotsubaApp)?.container()

/** Asks to keep running for as long as it takes. Refused from the background, which is fine: the job goes on in turns. */
private suspend fun CoroutineWorker.goForeground(notifications: Notifications, text: String, done: Int, total: Int) {
    try {
        setForeground(notifications.progress(id, text, done, total))
    } catch (e: ForegroundServiceStartNotAllowedException) {
        Log.i("Workers", "Running without a foreground service", e)
    } catch (e: IllegalStateException) {
        Log.i("Workers", "Running without a foreground service", e)
    }
}

/** Every so often: new posts in watched threads, files that failed before, and the trash. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = app ?: return Result.success()
        val summary = app.library.refreshAll()
        val settings = app.settings.settings.first()
        // The refresh runs whatever the notification switch says; only the notification is gated.
        if (summary.newUnread > 0 && settings.bookmarkNotifications) app.notifications.newReplies(summary)
        app.library.trimHistory(settings.historyRetention)
        app.vault.purgeExpired()
        app.vault.retryFailed()
        return Result.success()
    }
}

/** Finishes the save queue when the app was closed before it could. */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = app ?: return Result.success()
        return if (app.vault.fetchPending()) Result.success() else Result.retry()
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = coroutineScope {
        val app = app ?: return@coroutineScope Result.success()
        val watcher = launch {
            app.sync.progress.collect { p ->
                // A handful of files needs no notification.
                if (p != null && p.total >= NOTIFY_FROM && p.done % NOTIFY_STEP == 0) {
                    goForeground(app.notifications, app.notifications.describe(p), p.done, p.total)
                }
            }
        }
        val outcome = app.sync.run()
        watcher.cancel()
        when (outcome) {
            CloudSync.Outcome.DONE, CloudSync.Outcome.NEEDS_USER -> Result.success()
            CloudSync.Outcome.RETRY -> Result.retry()
        }
    }

    private companion object {
        const val NOTIFY_FROM = 20
        const val NOTIFY_STEP = 4
    }
}

/** Moves the old folder in. Started by the user, so the app is on screen when it begins. */
class ImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = app ?: return Result.success()
        val tree = Uri.parse(inputData.getString(TREE) ?: return Result.failure())
        val total = app.legacyVault.first()?.files ?: 0
        goForeground(app.notifications, app.notifications.importing(), 0, total)
        val result = app.legacyImport.run(PickedFolder(applicationContext.contentResolver, tree)) { moved ->
            if (moved % PROGRESS_STEP == 0) {
                setProgress(workDataOf(MOVED to moved))
                goForeground(app.notifications, app.notifications.importing(), moved, total)
            }
        }
        return Result.success(workDataOf(MOVED to result.moved, FAILED to result.failed))
    }

    companion object {
        const val TREE = "tree"
        const val MOVED = "moved"
        const val FAILED = "failed"
        private const val PROGRESS_STEP = 10
    }
}

/** Puts the work in the system's hands. */
class WorkScheduler(private val context: Context) {
    private val manager get() = WorkManager.getInstance(context)

    fun fetchSaves() = manager.enqueueUniqueWork(
        SAVES, ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<SaveWorker>().setConstraints(on(NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
    )

    /**
     * Syncs as soon as the allowed network is there. [now] is the user's own request: it
     * does not wait out an earlier failure's delay.
     */
    fun sync(onMobileData: Boolean, now: Boolean = false) = manager.enqueueUniqueWork(
        SYNC, if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(on(syncNetwork(onMobileData)))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build(),
    )

    fun cancelSync() {
        manager.cancelUniqueWork(SYNC)
        manager.cancelUniqueWork(DAILY_SYNC)
    }

    fun import(tree: Uri) = manager.enqueueUniqueWork(
        IMPORT, ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<ImportWorker>().setInputData(workDataOf(ImportWorker.TREE to tree.toString())).build(),
    )

    /** The import's state, for the card that started it. */
    val import: Flow<WorkInfo?> get() = manager.getWorkInfosForUniqueWorkFlow(IMPORT).map { it.lastOrNull() }

    /** Follows the settings for as long as the app lives; UPDATE re-times work without restarting it. */
    suspend fun keepScheduled(app: AppContainer): Unit = coroutineScope {
        manager.cancelUniqueWork(OLD_SYNC)
        launch {
            app.settings.settings.map { it.bookmarkRefreshMinutes }.distinctUntilChanged().collect { minutes ->
                manager.enqueueUniquePeriodicWork(
                    REFRESH, ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<RefreshWorker>(minutes.toLong(), TimeUnit.MINUTES)
                        .setConstraints(on(NetworkType.CONNECTED)).build(),
                )
            }
        }
        launch {
            combine(app.cloud.record.map { it.ready }, app.settings.settings.map { it.syncOnMobileData }, ::Pair)
                .distinctUntilChanged().collect { (ready, mobile) ->
                    if (ready) {
                        manager.enqueueUniquePeriodicWork(
                            DAILY_SYNC, ExistingPeriodicWorkPolicy.UPDATE,
                            PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS)
                                .setConstraints(on(syncNetwork(mobile))).build(),
                        )
                    } else {
                        cancelSync()
                    }
                }
        }
    }

    private fun on(network: NetworkType) = Constraints(requiredNetworkType = network)

    private fun syncNetwork(onMobileData: Boolean) = if (onMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED

    private companion object {
        /** 2.x's name for it, so the update re-times that job instead of leaving a dead one behind. */
        const val REFRESH = "bookmark-refresh"

        /** 2.x's second job, whose class is gone. */
        const val OLD_SYNC = "vault-sync"
        const val SAVES = "saves"
        const val SYNC = "sync"
        const val DAILY_SYNC = "daily-sync"
        const val IMPORT = "import"
    }
}
