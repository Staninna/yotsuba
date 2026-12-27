package dev.stan.yotsuba

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.SingletonImageLoader
import dev.stan.yotsuba.data.Imageboard
import dev.stan.yotsuba.data.Library
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.data.cloud.CloudStore
import dev.stan.yotsuba.data.cloud.CloudSync
import dev.stan.yotsuba.data.cloud.NextcloudFolder
import dev.stan.yotsuba.data.cloud.NextcloudLogin
import dev.stan.yotsuba.data.db.YotsubaDatabase
import dev.stan.yotsuba.data.lock.AppLock
import dev.stan.yotsuba.data.media.MediaExport
import dev.stan.yotsuba.data.media.MediaSource
import dev.stan.yotsuba.data.media.VideoCache
import dev.stan.yotsuba.data.net.Connectivity
import dev.stan.yotsuba.data.net.FourChanApi
import dev.stan.yotsuba.data.net.LinkPreview
import dev.stan.yotsuba.data.net.NetworkMonitor
import dev.stan.yotsuba.data.vault.LegacyImport
import dev.stan.yotsuba.data.vault.ThreadArchive
import dev.stan.yotsuba.data.vault.Vault
import dev.stan.yotsuba.data.vault.VaultFiles
import dev.stan.yotsuba.data.work.Notifications
import dev.stan.yotsuba.data.work.WorkScheduler
import dev.stan.yotsuba.domain.model.NetworkStatus
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Every part of the app, wired by hand in the order it is needed. Tests put their own in
 * [YotsubaApp.container], with a scripted network and a database in memory.
 */
class AppContainer(
    val context: Application,
    val connectivity: Connectivity = NetworkMonitor(context),
    /** For 4chan, the archives and pictures. */
    val http: OkHttpClient = FourChanApi.client(
        cacheDir = context.cacheDir,
        userAgent = USER_AGENT,
        isOffline = { connectivity.current() == NetworkStatus.Offline },
    ),
    private val db: YotsubaDatabase = YotsubaDatabase.open(context),
    preferences: DataStore<Preferences> = context.preferences("user_preferences"),
    cloudPreferences: DataStore<Preferences> = context.preferences("cloud"),
    vaultDir: File = File(context.filesDir, "vault"),
    cloudHttp: OkHttpClient = NextcloudLogin.client(USER_AGENT),
) {
    /** Lives as long as the process: saves and marks must outlive the screen that asked for them. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsStore(preferences)
    val imageboard = Imageboard(FourChanApi(http))
    val linkPreview = LinkPreview(http)
    val work = WorkScheduler(context)
    val notifications = Notifications(context)
    val media = MediaSource(context, http)
    val export = MediaExport(context)
    val lock = AppLock(settings.settings, scope)

    private val files = VaultFiles(vaultDir)
    val archive = ThreadArchive(db.threads(), db.cloud())
    val vault = Vault(
        dao = db.media(),
        cloud = db.cloud(),
        files = files,
        archive = archive,
        fetch = media::copy,
        isOffline = { connectivity.current() == NetworkStatus.Offline },
        scope = scope,
        scheduleFetch = { work.fetchSaves() },
    )
    val library = Library(db.library(), imageboard, archive, vault, settings.settings)

    val cloud = CloudStore(cloudPreferences)
    val login = NextcloudLogin(cloudHttp)
    val sync = CloudSync(db, files, archive, settings, cloud, folderFor = { NextcloudFolder(cloudHttp, it) })
    val pendingSync = db.cloud().pending()

    val legacyVault = db.cloud().legacyVault()
    val legacyImport = LegacyImport(db.media(), db.cloud(), files, archive)

    /** What runs on its own from the moment the app starts. */
    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            sync.checkFiles()
            vault.purgeExpired()
            vault.fetchPending()
        }
        scope.launch { work.keepScheduled(this@AppContainer) }
        scope.launch {
            // A burst of saves becomes one sync. The count matters, not just whether there is
            // any: a new file must get its turn even while an older one keeps being refused.
            combine(cloud.record, pendingSync) { record, pending -> if (record.ready) pending.total else 0 }
                .distinctUntilChanged()
                .debounce(SYNC_DELAY)
                .collect { if (it > 0) syncNow(asked = false) }
        }
    }

    suspend fun syncNow(asked: Boolean = true) {
        work.sync(onMobileData = settings.settings.first().syncOnMobileData, now = asked)
    }

    suspend fun clearCaches() = withContext(Dispatchers.IO) {
        VideoCache.clear(context)
        SingletonImageLoader.get(context).run {
            memoryCache?.clear()
            diskCache?.clear()
        }
        http.cache?.evictAll()
    }

    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) {
        context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        const val REPOSITORY = "https://github.com/Staninna/yotsuba"

        /** Without the repository's address: that would put its owner's name in every request. */
        private const val USER_AGENT = "Yotsuba/${BuildConfig.VERSION_NAME}"
        private val SYNC_DELAY = 10.seconds

        private fun Context.preferences(name: String): DataStore<Preferences> =
            PreferenceDataStoreFactory.create { preferencesDataStoreFile(name) }
    }
}
