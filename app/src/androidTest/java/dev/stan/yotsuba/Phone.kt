package dev.stan.yotsuba

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.stan.yotsuba.data.Imageboard
import dev.stan.yotsuba.data.Library
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.data.cloud.CloudStore
import dev.stan.yotsuba.data.cloud.CloudSync
import dev.stan.yotsuba.data.cloud.NextcloudAccount
import dev.stan.yotsuba.data.cloud.RemoteFolder
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.data.db.YotsubaDatabase
import dev.stan.yotsuba.data.net.FourChanApi
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.data.vault.LegacyImport
import dev.stan.yotsuba.data.vault.ThreadArchive
import dev.stan.yotsuba.data.vault.Vault
import dev.stan.yotsuba.data.vault.VaultFiles
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.ThreadDetails
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import okhttp3.Request

val testApp: Application get() = ApplicationProvider.getApplicationContext()

/** A folder of its own for one test, in the app's cache. */
fun testDir(): File = File(testApp.cacheDir, "test/${VaultFiles.newId()}").apply { mkdirs() }

fun memoryDatabase(): YotsubaDatabase = Room.inMemoryDatabaseBuilder(testApp, YotsubaDatabase::class.java).build()

fun CoroutineScope.testPreferences(dir: File, name: String): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(scope = this) { File(dir, "$name.preferences_pb") }

/**
 * A phone without a screen: the app's own data layer over a database in memory, a scripted
 * internet and a clock the test moves.
 */
class Phone(val web: FakeWeb = FakeWeb(), server: MemoryServer = MemoryServer()) : AutoCloseable {
    private val dir = testDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val vaultWork = SupervisorJob(scope.coroutineContext.job)

    @Volatile var now = 1_800_000_000_000L

    val db = memoryDatabase()
    val files = VaultFiles(File(dir, "vault"))
    val archive = ThreadArchive(db.threads(), db.cloud(), clock = { now })
    val settings = SettingsStore(scope.testPreferences(dir, "settings"))
    val vault = Vault(
        db.media(), db.cloud(), files, archive,
        fetch = { url, to -> download(url, to) },
        isOffline = { web.offline },
        scope = scope + vaultWork,
        clock = { now },
    )

    /** The vault's flows, which run as long as the vault does. */
    private val standing = vaultWork.children.toSet()
    private val imageboard = Imageboard(FourChanApi(web.client))
    val library = Library(db.library(), imageboard, archive, vault, settings.settings, clock = { now })
    val import = LegacyImport(db.media(), db.cloud(), files, archive)
    val cloud = CloudStore(scope.testPreferences(dir, "cloud"))
    val sync = CloudSync(db, vault, archive, settings, cloud, folderFor = { server }, scope = scope, clock = { now })

    suspend fun read(board: String, no: Long): ThreadDetails =
        (imageboard.thread(board, no, fresh = true) as DataResult.Success).value

    /** Every row of the vault, the trash too. */
    suspend fun media(): List<MediaEntity> = db.media().byIds(db.media().ids())

    fun has(row: MediaEntity) = files.media(row.id, row.ext).isFile

    /** Waits for the fetching that saving starts by itself. */
    suspend fun settle() = (vaultWork.children.toSet() - standing).forEach { it.join() }

    private fun download(url: String, to: File) {
        web.client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw HttpException(it.code)
            to.writeBytes(it.body.bytes())
        }
    }

    override fun close() {
        // Waits for the work in the background: a query on a closed database takes the process down.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
        dir.deleteRecursively()
    }

    companion object {
        val ACCOUNT = NextcloudAccount("https://cloud.example.com", "me", "me", "secret")
    }
}

/** What a server stores, and nothing else. [refuse] answers instead of it when set. */
class MemoryServer : RemoteFolder {
    val objects = ConcurrentHashMap<String, ByteArray>()

    /** Everything ever written, to prove that nothing is written twice. */
    val written = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** Every object fetched since a test last cleared this. */
    val read = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Volatile var refuse: (path: String) -> Exception? = { null }

    override suspend fun prepare() = check("")

    override suspend fun put(path: String, size: Long, write: (OutputStream) -> Unit) {
        check(path)
        val bytes = ByteArrayOutputStream().also(write).toByteArray()
        check(bytes.size.toLong() == size) { "$path announced $size bytes and sent ${bytes.size}" }
        written += path
        objects[path] = bytes
    }

    override suspend fun <T> get(path: String, read: (InputStream) -> T): T {
        check(path)
        this.read += path
        return read(ByteArrayInputStream(objects[path] ?: throw HttpException(404)))
    }

    override suspend fun delete(path: String) {
        check(path)
        objects -= path
    }

    override suspend fun list(folder: String): Map<String, Long> {
        check(folder)
        return objects.filterKeys { it.startsWith("$folder/") }.map { (k, v) -> k.substringAfter('/') to v.size.toLong() }.toMap()
    }

    private fun check(path: String) {
        refuse(path)?.let { throw it }
    }
}
