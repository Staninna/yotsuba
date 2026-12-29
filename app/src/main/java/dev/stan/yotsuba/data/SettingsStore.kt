package dev.stan.yotsuba.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.text.Urls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/**
 * Settings live in one preference: a JSON blob of [Settings]. Adding a field means adding it
 * to the data class with a default and nothing else.
 */
class SettingsStore(private val store: DataStore<Preferences>) {

    val settings: Flow<Settings> = store.data.map { decode(it[KEY]) }.distinctUntilChanged()

    suspend fun update(transform: (Settings) -> Settings) {
        store.edit { it[KEY] = json.encodeToString(transform(decode(it[KEY]))) }
    }

    /** From now on, links to the site of [url] open without a question. */
    suspend fun trust(url: String) {
        val domain = Urls.domainOf(url) ?: return
        update { it.copy(trustedDomains = it.trustedDomains + domain) }
    }

    companion object {
        private val KEY = stringPreferencesKey("settings")

        /**
         * The only place a missing or unrecognised value becomes a default. `coerceInputValues`
         * covers unknown enum names as well as nulls; `ignoreUnknownKeys` covers dropped fields.
         */
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        fun decode(raw: String?): Settings =
            raw?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings()
    }
}
