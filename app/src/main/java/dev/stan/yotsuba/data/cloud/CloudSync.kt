package dev.stan.yotsuba.data.cloud

import android.util.Log
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.data.db.BookmarkEntity
import dev.stan.yotsuba.data.db.ClaimedPostEntity
import dev.stan.yotsuba.data.db.HiddenThreadEntity
import dev.stan.yotsuba.data.db.HistoryEntity
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.db.YotsubaDatabase
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.data.vault.StoredThread
import dev.stan.yotsuba.data.vault.ThreadArchive
import dev.stan.yotsuba.data.vault.VaultFiles
import dev.stan.yotsuba.data.vault.markOnPhone
import dev.stan.yotsuba.domain.model.Settings
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a media object says about its file, in front of the file's own bytes. */
@Serializable
data class MediaHeader(
    val sourceUrl: String? = null,
    val board: String,
    val threadNo: Long,
    val postNo: Long? = null,
    val subject: String? = null,
    val filename: String,
    val ext: String,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0,
    val thumbnailUrl: String? = null,
    val savedAt: Long,
    val durationMs: Long? = null,
    val hasAudio: Boolean? = null,
    val soundUrl: String? = null,
    val spoiler: Boolean = false,
)

/** Everything besides files and threads that a new phone needs. */
@Serializable
data class LibraryState(
    val savedAt: Long,
    val settings: Settings,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val hidden: List<HiddenThreadEntity> = emptyList(),
    val claimed: List<ClaimedPostEntity> = emptyList(),
)

/** How far a running sync is; [total] grows when more turns up. */
data class SyncProgress(val phase: Phase, val done: Int = 0, val total: Int = 0) {
    enum class Phase { COMPARING, UPLOADING, DOWNLOADING }
}

/**
 * Keeps the vault's encrypted copy on Nextcloud: what is new here goes up, what the trash let
 * go of is deleted there, and after a restore what is only there comes down. Objects are
 * written once and never changed. A new version is a new object, so there is nothing for two
 * sides to disagree about.
 */
class CloudSync(
    private val db: YotsubaDatabase,
    private val files: VaultFiles,
    private val archive: ThreadArchive,
    private val settings: SettingsStore,
    private val store: CloudStore,
    private val folderFor: (NextcloudAccount) -> RemoteFolder,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Outcome {
        DONE,
        /** Worth another try by itself, later. */
        RETRY,
        /** Only the user can help: sign in, make room, type the code. */
        NEEDS_USER,
    }

    private val media = db.media()
    private val cloud = db.cloud()
    private val json = Json { ignoreUnknownKeys = true }
    private val running = Mutex()

    private val _progress = MutableStateFlow<SyncProgress?>(null)

    /** Null while no sync runs. */
    val progress: StateFlow<SyncProgress?> = _progress.asStateFlow()

    /**
     * Takes a fresh login into use. An empty server gets this phone's key, or a new one whose
     * code the user must then write down. A vault that is already there needs its own code,
     * unless this phone still has it.
     */
    suspend fun connect(account: NextcloudAccount) = running.withLock {
        val folder = folderFor(account)
        folder.prepare()
        val sample = smallest(folder)
        val old = store.now()
        when {
            sample == null -> {
                cloud.forgetUploads()
                cloud.forgetThreadUploads()
                cloud.forgetDeletes()
                // A key this phone has is never thrown away: the server can look empty because the
                // wrong user logged in, and the vault behind the right one still needs it.
                val code = old.code ?: RecoveryCode.format(RecoveryCode.newSecret())
                store.update { CloudRecord(account, code, codeSaved = old.code != null && it.codeSaved) }
            }
            old.code != null && opens(folder, sample, old.code) ->
                store.update { it.copy(account = account, error = null, auditedAt = 0) }
            else -> store.update { it.withoutAccount().copy(account = account) }
        }
    }

    /** True when [typed] is the code of the vault on the server, which is then taken into use. */
    suspend fun enterCode(typed: String): Boolean = running.withLock {
        val account = store.now().account ?: return false
        val secret = RecoveryCode.parse(typed) ?: return false
        val folder = folderFor(account)
        val sample = smallest(folder)
        val code = RecoveryCode.format(secret)
        if (sample != null && !opens(folder, sample, code)) return false
        store.update { it.copy(code = code, codeSaved = true, auditedAt = 0, error = null) }
        true
    }

    suspend fun codeSaved() = store.update { it.copy(codeSaved = true) }

    /** Lets go of the server; its copy stays, and so does everything on the phone. */
    suspend fun disconnect() = store.update { it.withoutAccount() }

    /** Which library the server has from this phone stays known, or the next login would take it for news. */
    private fun CloudRecord.withoutAccount() = CloudRecord(stateId = stateId, stateHash = stateHash, stateAt = stateAt)

    /** Any object will do to test a code; a small one tests it quickest. */
    private suspend fun smallest(folder: RemoteFolder): String? =
        listOf(RemoteFolder.STATE, RemoteFolder.THREADS, RemoteFolder.MEDIA).firstNotNullOfOrNull { name ->
            folder.list(name).entries.filter { it.value > 0 }.minByOrNull { it.value }?.let { "$name/${it.key}" }
        }

    private suspend fun opens(folder: RemoteFolder, path: String, code: String): Boolean {
        val cipher = VaultCipher(RecoveryCode.parse(code) ?: return false)
        return try {
            folder.get(path) { raw -> cipher.decrypt(path, raw).read() }
            true
        } catch (_: DamagedObject) {
            false
        }
    }

    /**
     * After a restore the database lists files the backup left out. Marking them missing is
     * what brings them back: from the server, or from where they were saved.
     */
    suspend fun checkFiles() =
        cloud.expectedFiles().filterNot { files.media(it.id, it.ext).isFile }.forEach { cloud.markMissing(it.id) }

    /** Runs until nothing is left to do. Never throws for what a server or a network can do. */
    suspend fun run(): Outcome = running.withLock {
        val record = store.now()
        val account = record.account ?: return Outcome.DONE
        val secret = record.code?.let(RecoveryCode::parse) ?: return Outcome.NEEDS_USER
        val session = Session(folderFor(account), VaultCipher(secret))
        try {
            session.run(record)
            val refused = session.refused
            store.update { it.copy(syncedAt = clock(), error = CloudError.REFUSED.takeIf { refused > 0 }) }
            Outcome.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("CloudSync", "Sync stopped", e)
            val error = e.toCloudError()
            store.update { it.copy(error = error) }
            when (error) {
                CloudError.OFFLINE, CloudError.SERVER, CloudError.REFUSED -> Outcome.RETRY
                CloudError.SIGNED_OUT, CloudError.SERVER_FULL, CloudError.DAMAGED -> Outcome.NEEDS_USER
            }
        } finally {
            _progress.value = null
        }
    }

    /** One run against one server with one key. */
    private inner class Session(private val folder: RemoteFolder, private val cipher: VaultCipher) {
        /** Files the server would not take, or that would not open; the rest went on without them. */
        var refused = 0

        suspend fun run(record: CloudRecord) {
            checkFiles()
            folder.prepare()
            deletePending()
            val restoring = record.auditedAt == 0L
            if (clock() - record.auditedAt > DAY) {
                _progress.value = SyncProgress(SyncProgress.Phase.COMPARING)
                adoptState()
                compare()
                store.update { it.copy(auditedAt = clock()) }
            }
            if (restoring) download()
            upload()
            uploadThreads()
            uploadState()
            download()
            deletePending()
        }

        private suspend fun deletePending() = cloud.pendingDeletes().forEach { path ->
            oneOf(path) {
                folder.delete(path)
                cloud.deleteDone(path)
            }
        }

        private suspend fun compare() {
            val plan = planSync(
                media = cloud.mediaIndex(),
                remoteMedia = folder.list(RemoteFolder.MEDIA),
                threadIds = cloud.threadIds().toSet(),
                remoteThreads = folder.list(RemoteFolder.THREADS).keys,
                deleting = cloud.pendingDeletes().toSet(),
            )
            plan.uploadAgain.forEach { cloud.markUploaded(it, null) }
            plan.confirmUploaded.forEach { cloud.markUploaded(it, clock()) }
            plan.threadsToUploadAgain.forEach { cloud.forgetThreadUpload(it) }
            // Descriptions first, all of them: the vault fills in at once and the files follow.
            each(SyncProgress.Phase.COMPARING, plan.threadsToAdopt) { id ->
                archive.keep(StoredThread.decode(open("${RemoteFolder.THREADS}/$id") { it.readBytes() }), remoteId = id)
            }
            each(SyncProgress.Phase.COMPARING, plan.adopt) { id ->
                adopt(open("${RemoteFolder.MEDIA}/$id", ::readHeader).toRow(id))
            }
        }

        private suspend fun adopt(row: MediaEntity) {
            if (media.insert(row) != -1L) return
            // The same file is here under another name. One that is still waiting to be
            // fetched steps aside; otherwise this phone's copy is the one to keep.
            val local = row.sourceUrl?.let { media.byUrl(it) } ?: return
            if (!local.onPhone && local.uploadedAt == null) {
                media.delete(local.id)
                media.insert(row)
            } else {
                cloud.queueDelete(RemoteDeleteEntity("${RemoteFolder.MEDIA}/${row.id}"))
            }
        }

        private suspend fun upload() = each(SyncProgress.Phase.UPLOADING, cloud.toUpload()) { id ->
            val row = media.byId(id) ?: return@each
            val file = files.media(row.id, row.ext)
            val header = json.encodeToString(row.toHeader()).encodeToByteArray()
            write("${RemoteFolder.MEDIA}/$id", Int.SIZE_BYTES + header.size + file.length()) { out ->
                out.writeInt(header.size)
                out.write(header)
                file.inputStream().use { it.copyTo(out) }
            }
            cloud.markUploaded(id, clock())
        }

        private suspend fun download() = each(SyncProgress.Phase.DOWNLOADING, cloud.toRestore()) { id ->
            val row = media.byId(id) ?: return@each
            try {
                val probe = files.store(id, row.ext) { target ->
                    open("${RemoteFolder.MEDIA}/$id") { input ->
                        readHeader(input)
                        target.outputStream().use { input.copyTo(it) }
                    }
                }
                media.markOnPhone(id, files.media(id, row.ext).length(), row, probe)
            } catch (e: HttpException) {
                // Not there after all. Forgetting the upload puts the file back in line to be
                // fetched from where it first came from.
                if (e.code == 404) cloud.markUploaded(id, null) else throw e
            }
        }

        private suspend fun uploadThreads() {
            cloud.threadsToUpload(before = clock() - DAY).forEach { ref ->
                val row = db.threads().get(ref.board, ref.threadNo) ?: return@forEach
                val path = "${RemoteFolder.THREADS}/${VaultFiles.newId()}"
                oneOf(path) {
                    write(path, row.posts.size.toLong()) { it.write(row.posts) }
                    val kept = cloud.markThreadUploaded(row.board, row.threadNo, path.substringAfter('/'), row.takenAt, clock())
                    // Deleted here while it went up: then it has no business there either.
                    if (kept == 0) cloud.queueDelete(RemoteDeleteEntity(path))
                    row.remoteId?.let { cloud.queueDelete(RemoteDeleteEntity("${RemoteFolder.THREADS}/$it")) }
                }
            }
        }

        /** Bookmarks, history and settings change with every thread read, so at most once an hour. */
        private suspend fun uploadState() {
            if (clock() - store.now().stateAt < HOUR) return
            // What the server has may be newer than this phone's, and is about to be replaced.
            adoptState()
            val record = store.now()
            val library = db.library()
            val state = LibraryState(
                savedAt = 0,
                settings = settings.settings.first(),
                bookmarks = library.allBookmarks(),
                history = library.allHistory(),
                hidden = library.allHidden(),
                claimed = library.allClaimed(),
            )
            val hash = json.encodeToString(state).encodeToByteArray().sha256()
            if (hash == record.stateHash) return
            val bytes = json.encodeToString(state.copy(savedAt = clock())).encodeToByteArray()
            val id = VaultFiles.newId()
            write("${RemoteFolder.STATE}/$id", bytes.size.toLong()) { it.write(bytes) }
            store.update { it.copy(stateId = id, stateHash = hash, stateAt = clock()) }
            // Whatever else lies there is an older version, also one a crash left behind.
            folder.list(RemoteFolder.STATE).keys.filter { it != id }.forEach { folder.delete("${RemoteFolder.STATE}/$it") }
        }

        /**
         * Takes over the newest library on the server, unless this phone is where it came from.
         * It comes from elsewhere on a new phone, and after a backup older than the last sync.
         */
        private suspend fun adoptState() {
            val there = folder.list(RemoteFolder.STATE).keys
            if (store.now().stateId in there) return
            val newest = there.map { id ->
                id to json.decodeFromString<LibraryState>(open("${RemoteFolder.STATE}/$id") { it.readBytes().decodeToString() })
            }.maxByOrNull { it.second.savedAt } ?: return
            val (id, state) = newest
            val library = db.library()
            library.addMissingBookmarks(state.bookmarks)
            library.addMissingHistory(state.history)
            library.hide(state.hidden)
            library.claim(state.claimed)
            // A lock that is on stays on, whatever the older settings say.
            settings.update { state.settings.copy(appLock = it.appLock || state.settings.appLock) }
            store.update { it.copy(stateId = id, stateHash = null) }
        }

        /** A few at a time: most of an upload's time is waiting for the server. */
        private suspend fun each(phase: SyncProgress.Phase, ids: List<String>, work: suspend (String) -> Unit) {
            var done = 0
            ids.chunked(PARALLEL).forEach { batch ->
                _progress.value = SyncProgress(phase, done, ids.size)
                coroutineScope {
                    batch.map { async { oneOf(it, work) } }.awaitAll()
                }
                done += batch.size
            }
        }

        /** One file the server refuses must not hold up the thousands behind it. */
        private suspend fun oneOf(id: String, work: suspend (String) -> Unit) = try {
            work(id)
        } catch (e: HttpException) {
            if (e.code !in PER_FILE) throw e
            Log.w("CloudSync", "The server refused a file", e)
            refused++
        } catch (e: DamagedObject) {
            Log.w("CloudSync", "A file on the server does not open", e)
            refused++
        }

        private suspend fun write(path: String, size: Long, content: (DataOutputStream) -> Unit) =
            folder.put(path, cipher.encryptedSize(size)) { raw ->
                DataOutputStream(cipher.encrypt(path, raw)).use(content)
            }

        private suspend fun <T> open(path: String, read: (InputStream) -> T): T =
            folder.get(path) { raw -> read(cipher.decrypt(path, raw)) }

        private fun readHeader(input: InputStream): MediaHeader {
            val data = DataInputStream(input)
            val bytes = ByteArray(data.readInt().coerceIn(0, MAX_HEADER)).also(data::readFully)
            return json.decodeFromString(bytes.decodeToString())
        }
    }

    private fun MediaEntity.toHeader() = MediaHeader(
        sourceUrl, board, threadNo, postNo, subject, filename, ext, width, height, sizeBytes,
        thumbnailUrl, savedAt, durationMs, hasAudio, soundUrl, spoiler,
    )

    private fun MediaHeader.toRow(id: String) = MediaEntity(
        id = id,
        sourceUrl = sourceUrl,
        board = board,
        threadNo = threadNo,
        postNo = postNo,
        subject = subject,
        filename = filename,
        ext = ext,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        thumbnailUrl = thumbnailUrl,
        savedAt = savedAt,
        durationMs = durationMs,
        hasAudio = hasAudio,
        soundUrl = soundUrl,
        spoiler = spoiler,
        onPhone = false,
        uploadedAt = clock(),
    )

    private fun ByteArray.sha256(): String =
        MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val PARALLEL = 4
        const val MAX_HEADER = 1 shl 20

        /** Replies about one file rather than about the server: bad name, forbidden, too large, locked. */
        val PER_FILE = setOf(400, 403, 413, 415, 423)
    }
}
