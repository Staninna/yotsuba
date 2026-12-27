package dev.stan.yotsuba.data.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The connection to Nextcloud and how the last sync went. */
@Serializable
data class CloudRecord(
    val account: NextcloudAccount? = null,
    /** The vault's key, as its recovery code. Null while a vault on the server waits for it. */
    val code: String? = null,
    /** The user has seen the code and said it is written down. */
    val codeSaved: Boolean = false,
    /** The last upload of bookmarks, history and settings: which object, of what, and when. */
    val stateId: String? = null,
    val stateHash: String? = null,
    val stateAt: Long = 0,
    /** When the phone's list was last compared with the server's; 0 asks for it now. */
    val auditedAt: Long = 0,
    val syncedAt: Long = 0,
    val error: CloudError? = null,
) {
    val ready: Boolean get() = account != null && code != null
}

/**
 * Kept as plain text in private storage, on purpose. Android's keystore would lock the login
 * and the key to this one phone, and the backup has to bring them to the next.
 */
class CloudStore(private val store: DataStore<Preferences>) {
    val record: Flow<CloudRecord> = store.data.map { decode(it[KEY]) }.distinctUntilChanged()

    suspend fun now(): CloudRecord = record.first()

    suspend fun update(transform: (CloudRecord) -> CloudRecord) {
        store.edit { it[KEY] = json.encodeToString(transform(decode(it[KEY]))) }
    }

    private fun decode(raw: String?): CloudRecord =
        raw?.let { runCatching { json.decodeFromString<CloudRecord>(it) }.getOrNull() } ?: CloudRecord()

    private companion object {
        val KEY = stringPreferencesKey("nextcloud")
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
