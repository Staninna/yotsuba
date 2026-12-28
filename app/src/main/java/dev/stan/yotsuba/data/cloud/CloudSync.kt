package dev.stan.yotsuba.data.cloud

import android.util.Log
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.data.db.BookmarkEntity
import dev.stan.yotsuba.data.db.ClaimedPostEntity
import dev.stan.yotsuba.data.db.CloudDao
import dev.stan.yotsuba.data.db.HiddenThreadEntity
import dev.stan.yotsuba.data.db.HistoryEntity
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.db.YotsubaDatabase
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.data.vault.StoredThread
import dev.stan.yotsuba.data.vault.ThreadArchive
import dev.stan.yotsuba.data.vault.Vault
import dev.stan.yotsuba.data.vault.VaultFiles
import dev.stan.yotsuba.data.vault.markOnPhone
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.StoredFile
import dev.stan.yotsuba.domain.model.phoneStorage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    /** A small picture in Base64, so a phone can show the file without fetching all of it. 3.0 wrote none. */
    val preview: String? = null,
)

/** What the user said about one file. Its own object can't tell, as that never changes. */
@Serializable
data class FileMark(val trashedAt: Long? = null, val keep: Boolean? = null)

/** Everything besides files and threads that a new phone needs. */
@Serializable
data class LibraryState(
    val savedAt: Long,
    val settings: Settings,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
    val hidden: List<HiddenThreadEntity> = emptyList(),
    val claimed: List<ClaimedPostEntity> = emptyList(),
    /**
     * By the file's ID; only files there is something to say about, so a file that is not in
     * it is neither thrown away nor kept. Null in what 3.0 wrote, which says nothing of that.
     */
    val marks: Map<String, FileMark>? = null,
)

/** How far a running sync is; [total] grows when more turns up. */
data class SyncProgress(val phase: Phase, val done: Int = 0, val total: Int = 0) {
    enum class Phase { COMPARING, UPLOADING, DOWNLOADING, MAKING_ROOM }
}

/**
 * Keeps the vault's encrypted copy on Nextcloud: what is new here goes up, what the trash let
 * go of is deleted there, and after a restore what is only there comes down. When the settings
 * say so, files leave the phone once they are there. Objects are written once and never
 * changed. A new version is a new object, so there is nothing for two sides to disagree about.
 */
class CloudSync(
    private val db: YotsubaDatabase,
    private val vault: Vault,
    private val archive: ThreadArchive,
    private val settings: SettingsStore,
    private val store: CloudStore,
    private val folderFor: (NextcloudAccount) -> RemoteFolder,
    /** For downloads that must not end with the screen that asked for them. */
    private val scope: CoroutineScope,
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
    private val files = vault.files
    private val json = Json { ignoreUnknownKeys = true }
    private val running = Mutex()

    private val _progress = MutableStateFlow<SyncProgress?>(null)

    /** Null while no sync runs. */
    val progress: StateFlow<SyncProgress?> = _progress.asStateFlow()

    /** Files were thrown away, put back or kept, and the server has not heard so yet. */
    val unsentMarks: Flow<Boolean> =
        combine(cloud.marks().map { it.hash() }, store.record.map { it.marksHash }) { here, there -> here != there }.distinctUntilChanged()

    private val bringing = HashMap<String, Deferred<Unit>>()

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
                store.update {
                    CloudRecord(account, code, codeSaved = old.code != null && it.codeSaved, libraryAt = it.libraryAt)
                }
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
    private fun CloudRecord.withoutAccount() = CloudRecord(
        stateId = stateId, stateHash = stateHash, stateAt = stateAt, marksHash = marksHash,
        libraryAt = libraryAt, restored = restored,
    )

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
     * what brings them back: from the server, or from where they were saved. The same goes for
     * the previews of files that are not here.
     */
    suspend fun checkFiles() {
        cloud.expectedFiles().filterNot { files.media(it.id, it.ext).isFile }.forEach { cloud.markMissing(it.id) }
        cloud.expectedPreviews().filterNot { files.still(it).isFile }.forEach { cloud.markExpected(it) }
    }

    /**
     * Fetches a file that only the server has, for someone waiting to see it. It does not wait
     * for a sync that is running, and whoever asks for the same file waits for the same
     * download. Throws when it can't be had.
     */
    suspend fun bring(id: String) {
        val download = synchronized(bringing) {
            bringing.getOrPut(id) {
                scope.async {
                    try {
                        bringNow(id)
                    } finally {
                        synchronized(bringing) { bringing.remove(id) }
                    }
                }
            }
        }
        download.await()
    }

    private suspend fun bringNow(id: String) {
        // Before anything else, so a sync that is making room leaves this one alone.
        media.markUsed(id, clock(), since = clock())
        val row = media.byId(id)?.takeIf { !it.onPhone } ?: return
        val record = store.now()
        val secret = record.code?.let(RecoveryCode::parse)
        if (record.account == null || secret == null) throw HttpException(401)
        if (!Session(folderFor(record.account), VaultCipher(secret)).fetch(row)) throw HttpException(404)
    }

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
            adoptState()
            val restoring = record.auditedAt == 0L
            if (store.now().restored || clock() - record.auditedAt > DAY) {
                _progress.value = SyncProgress(SyncProgress.Phase.COMPARING)
                compare()
            }
            // Only now: a phone back from a backup may hold a file for trash that was taken out since.
            vault.purgeExpired()
            if (restoring) download()
            upload()
            uploadThreads()
            deletePending()
            uploadState()
            makeRoom()
            download()
        }

        private suspend fun deletePending() = cloud.pendingDeletes().forEach { path ->
            oneOf(path) {
                folder.delete(path)
                // Calls for a new library, even one that says the same: that is how a phone
                // back from an older backup finds out that files may have been deleted since.
                if (path.startsWith(RemoteFolder.MEDIA)) store.update { it.copy(stateHash = null, stateAt = 0) }
                cloud.deleteDone(path)
            }
        }

        private suspend fun compare() {
            val restored = store.now().restored
            val plan = planSync(
                media = cloud.mediaIndex(),
                remoteMedia = folder.list(RemoteFolder.MEDIA),
                threadIds = cloud.threadIds().toSet(),
                remoteThreads = folder.list(RemoteFolder.THREADS).keys,
                deleting = cloud.pendingDeletes().toSet(),
                restored = restored,
            )
            // Only here. Should the server have one after all, the next comparison brings it back.
            plan.gone.mapNotNull { media.byId(it) }.forEach { row ->
                media.delete(row.id)
                files.delete(row.id, row.ext)
            }
            plan.uploadAgain.forEach { cloud.markUploaded(it, null) }
            plan.confirmUploaded.forEach { cloud.markUploaded(it, clock()) }
            plan.threadsToUploadAgain.forEach { cloud.forgetThreadUpload(it) }
            // Descriptions first, all of them: the vault fills in at once and the files follow.
            each(SyncProgress.Phase.COMPARING, plan.threadsToAdopt) { id ->
                archive.keep(StoredThread.decode(open("${RemoteFolder.THREADS}/$id") { it.readBytes() }), remoteId = id)
            }
            // From the server rather than from this phone: a sync that was cut short has taken
            // over the library already, and these files not yet.
            val library = if (restored || plan.adopt.isNotEmpty()) newestState()?.second else null
            val marks = library?.marks.orEmpty()
            each(SyncProgress.Phase.COMPARING, plan.adopt) { id ->
                val header = open("${RemoteFolder.MEDIA}/$id", ::readHeader)
                header.picture()?.let { files.storePreview(id, it) }
                adopt(header.toRow(id, marks[id]))
                dropIfUnknown(id, header.ext)
            }
            if (restored) {
                library?.marks?.let { cloud.takeOverMarks(it, library.savedAt) }
                // Neither side knows all of it: a file may have been taken out on this phone a
                // moment ago, or by 3.0, which wrote no marks. So nothing is deleted right away.
                cloud.restartTrash(clock())
            }
            val unread = plan.adopt.toSet() - media.ids().toSet()
            store.update { it.copy(auditedAt = clock(), restored = false, unread = marks.filterKeys(unread::contains)) }
        }

        /** What came in for a file that was deleted for good meanwhile must not stay behind. */
        private suspend fun dropIfUnknown(id: String, ext: String) {
            if (media.byId(id) == null) files.delete(id, ext)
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
            val header = json.encodeToString(row.toHeader(files.preview(row.id, row.ext))).encodeToByteArray()
            write("${RemoteFolder.MEDIA}/$id", Int.SIZE_BYTES + header.size + file.length()) { out ->
                out.writeInt(header.size)
                out.write(header)
                file.inputStream().use { it.copyTo(out) }
            }
            cloud.markUploaded(id, clock())
        }

        /** Brings back what belongs on this phone. Of anything else only the preview has to be here. */
        private suspend fun download() {
            val all = cloud.storedFiles()
            val staying = staying(all)
            val missing = all.filter { it.uploaded && !it.onPhone && (it.id in staying || !it.away) }
            missing.filter { it.away }.forEach { cloud.markExpected(it.id) }
            each(SyncProgress.Phase.DOWNLOADING, missing.map { it.id }) { id ->
                val row = media.byId(id) ?: return@each
                when {
                    // The viewer was quicker.
                    row.onPhone -> {}
                    id in staying -> fetch(row)
                    else -> fetchPreview(row)
                }
            }
        }

        /** Brings one file into the vault; false when the server does not have it. */
        suspend fun fetch(row: MediaEntity): Boolean {
            try {
                val probe = files.store(row.id, row.ext) { target ->
                    open("${RemoteFolder.MEDIA}/${row.id}") { input ->
                        readHeader(input)
                        target.outputStream().use { input.copyTo(it) }
                    }
                }
                media.markOnPhone(row.id, files.media(row.id, row.ext).length(), row, probe)
                dropIfUnknown(row.id, row.ext)
                return true
            } catch (e: HttpException) {
                if (e.code != 404) throw e
                // Not there after all. Forgetting the upload puts the file back in line to be
                // fetched from where it first came from.
                cloud.markUploaded(row.id, null)
                return false
            }
        }

        private suspend fun fetchPreview(row: MediaEntity) {
            if (!files.still(row.id).isFile) {
                val picture = open("${RemoteFolder.MEDIA}/${row.id}", ::readHeader).picture()
                if (picture != null) {
                    files.storePreview(row.id, picture)
                } else {
                    // Uploaded by 3.0, or a file nothing can draw: all of it has to come over once.
                    if (!fetch(row)) return
                    files.letGo(row.id, row.ext)
                }
            }
            cloud.markAway(row.id)
            dropIfUnknown(row.id, row.ext)
        }

        /** Lets go of what does not belong on this phone, each file only once the server is seen to have it. */
        private suspend fun makeRoom() {
            val all = cloud.storedFiles()
            val staying = staying(all)
            val leaving = all.filter { it.onPhone && it.id !in staying }.associateBy { it.id }
            if (leaving.isEmpty()) return
            val there = folder.list(RemoteFolder.MEDIA)
            each(SyncProgress.Phase.MAKING_ROOM, leaving.keys.toList()) { id ->
                val row = media.byId(id) ?: return@each
                val listed = leaving.getValue(id)
                // Opened, or kept after all, while the others were leaving.
                if (row.usedAt != listed.usedAt || row.keep != listed.keep) return@each
                if (holdsAll(id, there[id], files.media(id, row.ext).length())) {
                    // In this order, or a process that dies in between leaves a file nobody knows of.
                    files.letGo(id, row.ext)
                    cloud.markAway(id)
                    dropIfUnknown(id, row.ext)
                } else {
                    cloud.markUploaded(id, null)
                }
            }
        }

        /**
         * Whether the object [listed] with that size has all of a file in it. Its beginning is
         * read to know: it says how long the whole must be, and that this phone's key opens it.
         */
        private suspend fun holdsAll(id: String, listed: Long?, fileSize: Long): Boolean {
            if (listed == null) return false
            val header = try {
                open("${RemoteFolder.MEDIA}/$id") { DataInputStream(it).readInt() }
            } catch (e: DamagedObject) {
                Log.w("CloudSync", "A file on the server does not open", e)
                return false
            }
            return listed == cipher.encryptedSize(Int.SIZE_BYTES + header + fileSize)
        }

        private suspend fun staying(all: List<StoredFile>): Set<String> =
            if (store.now().filesMayLeave) settings.settings.first().phoneStorage.staying(all, clock())
            else all.mapTo(HashSet()) { it.id }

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

        /**
         * Bookmarks, history and settings change with every thread read, so at most once an
         * hour. A file thrown away does not wait: a new phone would bring it back.
         */
        private suspend fun uploadState() {
            val record = store.now()
            if (clock() - record.stateAt < HOUR && !unsentMarks.first()) return
            val library = db.library()
            val marks = cloud.marks().first()
            val state = LibraryState(
                savedAt = 0,
                settings = settings.settings.first(),
                bookmarks = library.allBookmarks(),
                history = library.allHistory(),
                hidden = library.allHidden(),
                claimed = library.allClaimed(),
                marks = record.unread + marks.associate { it.id to FileMark(it.trashedAt, it.keep) },
            )
            val hash = json.encodeToString(state).encodeToByteArray().sha256()
            if (hash == record.stateHash) return
            val now = clock()
            val bytes = json.encodeToString(state.copy(savedAt = now)).encodeToByteArray()
            val id = VaultFiles.newId()
            write("${RemoteFolder.STATE}/$id", bytes.size.toLong()) { it.write(bytes) }
            store.update { it.copy(stateId = id, stateHash = hash, stateAt = now, marksHash = marks.hash(), libraryAt = now) }
            // Whatever else lies there is an older version, also one a crash left behind.
            folder.list(RemoteFolder.STATE).keys.filter { it != id }.forEach { folder.delete("${RemoteFolder.STATE}/$it") }
        }

        /**
         * Takes over the newest library on the server, unless this phone is where it came from.
         * It comes from elsewhere on a new phone, and after a backup older than the last sync.
         * What it says about files waits for [compare], which finds out which of them are there.
         */
        private suspend fun adoptState() {
            val there = folder.list(RemoteFolder.STATE).keys
            if (store.now().stateId in there) return
            val (id, state) = newestState(there) ?: return
            val library = db.library()
            library.addMissingBookmarks(state.bookmarks)
            library.addMissingHistory(state.history)
            library.hide(state.hidden)
            library.claim(state.claimed)
            // A lock that is on stays on, whatever the older settings say.
            settings.update { state.settings.copy(appLock = it.appLock || state.settings.appLock) }
            store.update {
                it.copy(
                    stateId = id, stateHash = null,
                    restored = it.restored || state.savedAt > it.libraryAt, libraryAt = maxOf(it.libraryAt, state.savedAt),
                )
            }
        }

        private suspend fun newestState(there: Set<String>? = null): Pair<String, LibraryState>? =
            (there ?: folder.list(RemoteFolder.STATE).keys).map { id ->
                id to json.decodeFromString<LibraryState>(open("${RemoteFolder.STATE}/$id") { it.readBytes().decodeToString() })
            }.maxByOrNull { it.second.savedAt }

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

    private fun MediaEntity.toHeader(preview: ByteArray?) = MediaHeader(
        sourceUrl, board, threadNo, postNo, subject, filename, ext, width, height, sizeBytes,
        thumbnailUrl, savedAt, durationMs, hasAudio, soundUrl, spoiler, preview?.let(Base64::encode),
    )

    private fun MediaHeader.picture(): ByteArray? = preview?.let(Base64::decode)

    private fun List<CloudDao.MarkedFile>.hash(): String? =
        if (isEmpty()) null else joinToString { "${it.id} ${it.trashedAt} ${it.keep}" }.encodeToByteArray().sha256()

    private fun MediaHeader.toRow(id: String, mark: FileMark?) = MediaEntity(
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
        trashedAt = mark?.trashedAt,
        keep = mark?.keep,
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
