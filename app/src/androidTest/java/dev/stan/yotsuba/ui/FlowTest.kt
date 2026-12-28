package dev.stan.yotsuba.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.MainActivity
import dev.stan.yotsuba.YotsubaApp
import dev.stan.yotsuba.data.net.Connectivity
import dev.stan.yotsuba.data.net.Posting
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.domain.model.Filter
import dev.stan.yotsuba.domain.model.FilterField
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.memoryDatabase
import dev.stan.yotsuba.testApp
import dev.stan.yotsuba.testDir
import dev.stan.yotsuba.testPreferences
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The app as it ships, from the first tap to the last, with a scripted internet behind it. */
@OptIn(ExperimentalTestApi::class)
class FlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val dir = testDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val yotsuba = testApp as YotsubaApp
    private val real = yotsuba.container
    private val preferences = scope.testPreferences(dir, "settings")

    /** Made by [open], once the settings it starts with are written. */
    private val app by lazy {
        AppContainer(
            context = testApp,
            connectivity = object : Connectivity {
                override fun current() = NetworkStatus.Unmetered
                override val status = flowOf(NetworkStatus.Unmetered)
            },
            http = web.client,
            db = memoryDatabase(),
            preferences = preferences,
            cloudPreferences = scope.testPreferences(dir, "cloud"),
            vaultDir = File(dir, "vault"),
            posting = Posting(web.client, userAgent = { "test" }),
        )
    }
    private var activity: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        // The system's question would lie over the app the first time something is watched.
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(testApp.packageName, Manifest.permission.POST_NOTIFICATIONS)
        web.boards("""{"boards":[{"board":"n","title":"Transportation","ws_board":1},{"board":"g","title":"Technology","ws_board":1}]}""")
        val opening = post(100, "Which chain lasts?", subject = "Bicycles", file = "cassette")
        web.catalog("n", opening.copy(replies = 1, images = 1), post(200, "Late again", subject = "Trains"))
        web.thread("n", opening, post(101, "Wax your chain", op = 100, file = "chainring"))
        web.thread("n", post(200, "Late again", subject = "Trains"))
        web.catalog("g", post(300, "Which editor?", subject = "Editors"))
    }

    @After fun tearDown() {
        activity?.close()
        yotsuba.container = real
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun open(
        intent: Intent = Intent(testApp, MainActivity::class.java),
        settings: Settings = Settings(favouriteBoards = linkedSetOf("n", "g")),
    ) {
        runBlocking { SettingsStore(preferences).update { settings } }
        yotsuba.container = app
        activity = ActivityScenario.launch(intent)
    }

    private fun link(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setClass(testApp, MainActivity::class.java)

    private fun labelled(label: String): SemanticsMatcher = hasText(label) or hasContentDescription(label)

    private fun see(text: String) = compose.waitUntilAtLeastOneExists(labelled(text) or hasText(text, substring = true), WAIT)

    private fun gone(text: String) = compose.waitUntilDoesNotExist(labelled(text), WAIT)

    private fun tap(label: String) {
        val target = labelled(label) and hasClickAction()
        compose.waitUntilAtLeastOneExists(target, WAIT)
        compose.onAllNodes(target).onFirst().performClick()
    }

    private fun hold(label: String) {
        val target = labelled(label) and hasClickAction()
        compose.waitUntilAtLeastOneExists(target, WAIT)
        compose.onAllNodes(target).onFirst().performTouchInput { longClick() }
    }

    private fun swipe(label: String, gesture: TouchInjectionScope.() -> Unit) {
        compose.waitUntilAtLeastOneExists(labelled(label), WAIT)
        compose.onAllNodes(labelled(label)).onFirst().performTouchInput(gesture)
    }

    private fun type(text: String) {
        compose.waitUntilAtLeastOneExists(hasSetTextAction(), WAIT)
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(text)
    }

    private fun back() {
        activity!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun aStarredBoardBecomesATab() {
        open(settings = Settings())
        see("Transportation")
        tap("Add to favourites")
        tap("Done")
        assertEquals(1, runBlocking { app.settings.settings.first() }.favouriteBoards.size)
        see("All boards")
    }

    @Test fun aWatchedThreadIsOneTapAway() {
        open()
        tap("Bicycles")
        see("Wax your chain")
        tap("Watch this thread")
        see("Stop watching")
        back()
        tap("Watching")
        tap("Bicycles")
        see("Wax your chain")
    }

    @Test fun aHeldPictureLandsInTheVaultAndCanBeThrownAwayAndPutBack() {
        open()
        tap("Bicycles")
        hold("chainring.png, 64×48")
        see("Saved")
        back()
        tap("Vault")
        hold("chainring.png")
        see("1 selected")
        tap("Delete")
        gone("chainring.png")
        tap("Undo")
        see("chainring.png")
    }

    @Test fun aSwipeAcrossAPictureGoesBackAndDoesNotOpenIt() {
        open()
        tap("Bicycles")
        tap("chainring.png, 64×48")
        swipe("chainring.png") { swipeLeft(startX = width * 0.8f) }
        see(">>101")
        swipe("chainring.png, 64×48") { swipeRight() }
        gone(">>101")
        back()
        see("Wax your chain")
    }

    @Test fun aSwipeThatJustMissesTheBackStripStillGoesBack() {
        open()
        tap("Bicycles")
        tap("chainring.png, 64×48")
        // Beside the strip Android keeps for itself, on the side where a swipe inwards points left.
        swipe("chainring.png") { swipeLeft(startX = width - 36.dp.toPx()) }
        gone("chainring.png")
        see("Wax your chain")
    }

    @Test fun aSavedThreadIsFoundAndReadAfter4chanDroppedIt() {
        open()
        tap("Bicycles")
        see("Wax your chain")
        tap("Watch this thread")
        see("Stop watching")
        back()
        web.pruned("n", 100)
        tap("Vault")
        type("wax")
        tap("Wax your chain")
        see("Saved copy")
        see("Which chain lasts?")
        // Back brings the results, not an empty vault.
        back()
        see("Wax your chain")
    }

    @Test fun aThreadThatWasReadIsInTheHistory() {
        open()
        tap("Trains")
        see("Late again")
        back()
        tap("Watching")
        tap("History")
        tap("Trains")
        see("Late again")
    }

    @Test fun aLinkOpensItsThreadAndSoDoesSharedText() {
        open(link("https://boards.4chan.org/n/thread/100#p101"))
        see("Wax your chain")
        activity!!.onActivity {
            it.startActivity(
                Intent(Intent.ACTION_SEND).setClass(it, MainActivity::class.java).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "look: https://boards.4chan.org/n/thread/200/trains nice")
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        see("Late again")
        back()
        see("Wax your chain")
    }

    @Test fun aFilterKeepsAThreadOutOfTheCatalog() {
        open(settings = Settings(favouriteBoards = setOf("n"), filters = listOf(Filter("1", "trains", field = FilterField.SUBJECT))))
        see("Bicycles")
        gone("Trains")
        see("1 filtered")
    }

    @Test fun aReplyIsStillThereAfterLeavingItAndTakesAQuote() {
        open()
        tap("Bicycles")
        see("Wax your chain")
        tap("Reply")
        see("Reply on /n/")
        type("Oil is fine")
        back()
        // The number of a post quotes it under what was already written.
        tap("101")
        see("Oil is fine\n>>101\n")
        // This internet has no captcha, and without one nothing goes out.
        tap("Post")
        see("Solve the captcha first.")
    }

    @Test fun aNewThreadStartsFromItsBoard() {
        open()
        see("Trains")
        tap("New thread")
        see("New thread on /n/")
        see("Subject")
        tap("Post")
        see("A new thread here needs a file.")
    }

    @Test fun aSwitchInTheSettingsIsKept() {
        open()
        tap("Settings")
        tap("Pure black")
        compose.waitUntil(WAIT) { runBlocking { app.settings.settings.first() }.pureBlack }
        back()
        see("Bicycles")
    }

    @Test fun theLockShowsNothingOfTheApp() {
        open(settings = Settings(favouriteBoards = setOf("n"), appLock = true))
        see("Yotsuba is locked")
        // The emulator has no screen lock, so there is nothing to unlock with yet.
        see("Set a screen lock")
        gone("Bicycles")
        gone("Vault")
        activity!!.onActivity { app.lock.unlock() }
        see("Bicycles")
    }

    @Test fun turningThePhoneKeepsThePlace() {
        open()
        tap("Bicycles")
        see("Wax your chain")
        activity!!.recreate()
        see("Wax your chain")
        back()
        see("Trains")
    }

    private companion object {
        /** Generous: the emulator is slow when it has just started. */
        const val WAIT = 10_000L

        /** Shared, because the picture loader keeps the first client it was given. */
        val web = FakeWeb()
    }
}
