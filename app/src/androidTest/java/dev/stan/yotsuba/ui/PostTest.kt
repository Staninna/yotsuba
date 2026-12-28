package dev.stan.yotsuba.ui

import android.util.Base64
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.data.net.Posting
import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.PostAnswer
import dev.stan.yotsuba.memoryDatabase
import dev.stan.yotsuba.testApp
import dev.stan.yotsuba.testDir
import dev.stan.yotsuba.testPreferences
import dev.stan.yotsuba.ui.post.CaptchaView
import dev.stan.yotsuba.ui.post.PostNotice
import dev.stan.yotsuba.ui.post.PostState
import dev.stan.yotsuba.ui.post.PostStep
import dev.stan.yotsuba.ui.post.PostViewModel
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** From a solved captcha to a post in the thread, with a scripted 4chan. */
class PostTest {
    @get:Rule val compose = createComposeRule()

    private val dir = testDir()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val web = FakeWeb()
    private val app = AppContainer(
        context = testApp,
        http = web.client,
        db = memoryDatabase(),
        preferences = scope.testPreferences(dir, "settings"),
        cloudPreferences = scope.testPreferences(dir, "cloud"),
        vaultDir = File(dir, "vault"),
        posting = Posting(web.client, userAgent = { "test" }),
    )
    private val opening = post(100, "Which chain lasts?", subject = "Bicycles")

    @Before fun setUp() {
        web.boards("""{"boards":[{"board":"n","title":"Transportation","ws_board":1,"max_comment_chars":2000,"max_filesize":4194304}]}""")
        web.thread("n", opening)
    }

    @After fun tearDown() {
        app.scope.cancel()
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun PostViewModel.until(ready: (PostState) -> Boolean): PostState =
        runBlocking { withTimeout(20.seconds) { state.first(ready) } }

    /** A reply that only waits to be sent. */
    private fun written(): PostViewModel {
        runBlocking { app.drafts.keep(Draft("n", 100, comment = "Wax it")) }
        val model = onMain { PostViewModel(app, "n", 100) }
        model.until { it.ready && it.board != null }
        onMain { model.onCaptcha(Captcha("challenge", "answer")) }
        return model
    }

    @Test fun aPostThatIsInIsMineAndItsThreadIsWatched() = runBlocking {
        val model = written()
        web.page(SEND, """{"tid":100,"pid":102}""".encodeToByteArray())
        web.thread("n", opening, post(102, "Wax it", op = 100))
        onMain { model.send() }
        assertEquals(PostAnswer.Posted(100, 102), model.until { it.posted != null }.posted)
        assertEquals(setOf(102L), app.library.claimed("n", 100).first())
        assertNotNull(app.library.watched("n", 100).first())
        assertEquals(Draft("n", 100), app.drafts.get("n", 100))
        assertEquals(1, web.asked.count { it == SEND })
    }

    @Test fun aRefusalIsShownAndKeepsTheText() = runBlocking {
        val model = written()
        web.page(SEND, """{"error":"Error: You seem to have <b>mistyped<\/b> the CAPTCHA."}""".encodeToByteArray())
        onMain { model.send() }
        val state = model.until { it.notice != null }
        assertEquals(PostNotice.Refused("Error: You seem to have mistyped the CAPTCHA."), state.notice)
        assertEquals(PostStep.WRITING, state.step)
        // That captcha is used up, so a new one is on its way.
        assertNull(state.captcha)
        assertEquals(1, state.round)
        assertEquals("Wax it", app.drafts.get("n", 100).comment)
        assertEquals(emptySet<Long>(), app.library.claimed("n", 100).first())
    }

    @Test fun withoutANetworkNothingWasSentAndWithoutAnAnswerThatIsNotSaid() {
        val model = written()
        web.offline = true
        onMain { model.send() }
        assertTrue(model.until { it.notice != null }.notice is PostNotice.NotSent)

        web.offline = false
        web.page(SEND, "<html>who knows</html>".encodeToByteArray())
        onMain {
            model.onCaptcha(Captcha("challenge", "answer"))
            model.send()
        }
        assertEquals(PostNotice.Unclear, model.until { it.step == PostStep.WRITING && it.notice == PostNotice.Unclear }.notice)
    }

    /** With a stand-in for 4chan's script that has the same parts, and takes two steps to solve. */
    @Test fun theCaptchaPageTellsWhenItIsSolvedAndNotBefore() {
        val answers = CopyOnWriteArrayList<Captcha?>()
        val script = "data:text/javascript;base64," + Base64.encodeToString(STAND_IN.encodeToByteArray(), Base64.NO_WRAP)
        compose.setContent { CaptchaView(script, "n", 100, round = 0) { answers += it } }
        compose.waitUntil(20_000) { answers.size >= 2 }
        assertEquals(listOf(Captcha("n/100", "ab"), null), answers.take(2))
    }

    private companion object {
        const val SEND = "https://sys.4chan.org/n/post"

        val STAND_IN = """
            var TCaptcha = {
              challengeIdNode: null, respNode: null, tasks: null, taskId: 0,
              setErrorCb: function() {},
              init: function(root, board, thread) {
                var me = this;
                me.challengeIdNode = {value: ''}; me.respNode = {value: ''};
                setTimeout(function() { me.challengeIdNode.value = board + '/' + thread; me.tasks = [1, 2]; me.respNode.value = 'a'; }, 300);
                setTimeout(function() { me.taskId = 2; me.respNode.value = 'ab'; }, 1200);
                setTimeout(function() { me.challengeIdNode.value = ''; }, 2400);
              }
            };
        """.trimIndent()
    }
}
