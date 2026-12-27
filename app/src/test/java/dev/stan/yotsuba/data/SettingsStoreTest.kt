package dev.stan.yotsuba.data

import dev.stan.yotsuba.domain.model.CatalogLayout
import dev.stan.yotsuba.domain.model.CatalogSort
import dev.stan.yotsuba.domain.model.Filter
import dev.stan.yotsuba.domain.model.FilterAction
import dev.stan.yotsuba.domain.model.FilterField
import dev.stan.yotsuba.domain.model.FontSize
import dev.stan.yotsuba.domain.model.SeekStep
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsStoreTest {

    @Test fun `the settings of 2-4-0 carry over and what 3-0 dropped is ignored`() {
        val old = """{"themeMode":"DARK","dynamicColor":false,"catalogLayout":"LIST","revealAllSpoilers":true,
            "saveRepliesWithMedia":true,"snapshotWatchedThreads":true,"pruneDeadSidecars":false,"confirmVaultDelete":false,
            "favouriteBoards":["wg","g"],"hiddenBoards":["b"],"hiddenCategories":[],
            "filters":[{"id":"1","pattern":"spam","isRegex":false,"field":"SUBJECT","boards":["g"],"action":"STUB","enabled":true}],
            "fontSize":"LARGE","localSearchMethod":"TEMP_HOST","confirmTemporaryHost":true,"translatePosts":true,
            "boardProfiles":{"g":{"fontSize":"SMALL"}},"catalogSorts":{"g":"REPLY_COUNT"},"appLock":true,"appLockDelaySeconds":30}"""
        assertEquals(
            Settings(
                themeMode = ThemeMode.DARK, dynamicColor = false,
                catalogLayout = CatalogLayout.LIST, revealAllSpoilers = true,
                favouriteBoards = setOf("wg", "g"), hiddenBoards = setOf("b"),
                filters = listOf(Filter("1", "spam", field = FilterField.SUBJECT, boards = setOf("g"), action = FilterAction.STUB)),
                fontSize = FontSize.LARGE, catalogSorts = mapOf("g" to CatalogSort.REPLY_COUNT),
                appLock = true, appLockDelaySeconds = 30,
            ),
            SettingsStore.decode(old),
        )
    }

    @Test fun `favourites keep the order the user gave them`() {
        val settings = Settings(favouriteBoards = linkedSetOf("wg", "a", "g"))
        assertEquals(listOf("wg", "a", "g"), SettingsStore.decode(SettingsStore.json.encodeToString(settings)).favouriteBoards.toList())
    }

    @Test fun `nothing, nonsense and unknown names become the defaults`() {
        assertEquals(Settings(), SettingsStore.decode(null))
        assertEquals(Settings(), SettingsStore.decode("not json"))
        assertEquals(Settings(themeMode = ThemeMode.DARK, seekStep = SeekStep.TEN), SettingsStore.decode("""{"seekStep":"TWELVE","themeMode":"DARK"}"""))
    }
}
