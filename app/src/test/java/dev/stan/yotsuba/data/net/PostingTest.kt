package dev.stan.yotsuba.data.net

import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.DraftFile
import dev.stan.yotsuba.domain.model.PostAnswer
import java.io.File
import java.net.ConnectException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PostingTest {
    private val server = MockWebServer()
    private val reply = Draft("g", 100, comment = ">>101\nyes", options = "sage")
    private val thread = Draft("g", Draft.NEW_THREAD, subject = "Editors", comment = "Which?")
    private val solved = Captcha("c1", "123")
    private val posting by lazy {
        val base = server.url("").toString().trimEnd('/')
        Posting(Posting.client(BrowserCookies), userAgent = { "WebView" }, site = base, sys = base)
    }

    /** What the WebView has by the time someone posts. */
    private object BrowserCookies : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
        override fun loadForRequest(url: HttpUrl) = listOf(Cookie.parse(url, "cf_clearance=abc")!!)
    }

    @Before fun start() = server.start()

    @After fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse(code = code, body = body))

    @Test fun `a reply goes out as the form on the page would send it`() = runTest {
        answer("""{"tid":100,"pid":105}""")
        assertEquals(PostAnswer.Posted(100, 105), posting.send(reply, solved))
        val sent = server.takeRequest()
        assertEquals("/g/post", sent.target)
        assertEquals("WebView", sent.headers["User-Agent"])
        assertEquals("cf_clearance=abc", sent.headers["Cookie"])
        assertTrue(sent.headers["Referer"]!!.endsWith("/g/thread/100"))
        val fields = fields(sent.body!!.utf8())
        assertEquals("regist", fields["mode"])
        assertEquals("100", fields["resto"])
        assertEquals("sage", fields["email"])
        assertEquals(">>101\nyes", fields["com"])
        assertEquals("c1", fields["t-challenge"])
        assertEquals("123", fields["t-response"])
        assertFalse("sub" in fields)
        assertFalse("upfile" in fields)
    }

    @Test fun `a new thread has a subject, a file and no thread to answer`() = runTest {
        val file = File.createTempFile("post", ".png").apply { writeText("picture") }
        answer("<!-- thread:0,no:200 -->")
        val draft = thread.copy(file = DraftFile(file.path, "cat", ".png", file.length(), spoiler = true))
        assertEquals(PostAnswer.Posted(200, 200), posting.send(draft, solved))
        val body = server.takeRequest().body!!.utf8()
        val fields = fields(body)
        assertEquals("Editors", fields["sub"])
        assertEquals("on", fields["spoiler"])
        assertEquals("picture", fields["upfile"])
        assertTrue("filename=\"cat.png\"" in body)
        assertFalse("resto" in fields)
        file.delete()
    }

    @Test fun `4chan's reasons are read from both kinds of answer`() = runTest {
        answer("""{"error":"Error: You seem to have mistyped the CAPTCHA.<br>Please try again."}""")
        assertEquals(PostAnswer.Refused("Error: You seem to have mistyped the CAPTCHA.\nPlease try again."), posting.send(reply, solved))
        answer("""<html><span id="errmsg" style="color: red;">Error: Thread is closed.</span></html>""")
        assertEquals(PostAnswer.Refused("Error: Thread is closed."), posting.send(reply, solved))
    }

    @Test fun `an answer that says neither is never taken for a yes or a no`() = runTest {
        answer("<html>Just a moment...</html>")
        assertEquals(PostAnswer.Unclear(null), posting.send(reply, solved))
        answer("", code = 503)
        assertTrue(posting.send(reply, solved) is PostAnswer.Unclear)
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        assertTrue(posting.send(reply, solved) is PostAnswer.Unclear)
        assertEquals("nothing is sent twice", 3, server.requestCount)
    }

    @Test fun `without a connection nothing was sent`() {
        val port = server.port
        server.close()
        val nobody = Posting(Posting.client(BrowserCookies), { "WebView" }, "http://localhost:$port", "http://localhost:$port")
        assertThrows(ConnectException::class.java) { runBlocking { nobody.send(reply, solved) } }
    }

    @Test fun `the captcha script is looked up once`() = runTest {
        answer("""<script src="//s.4cdn.org/js/tcaptcha.min.7.js"></script><script src="//s.4cdn.org/js/core.min.1.js"></script>""")
        repeat(2) { assertEquals("https://s.4cdn.org/js/tcaptcha.min.7.js", posting.captchaScript("g")) }
        assertEquals(1, server.requestCount)
    }

    private fun fields(body: String): Map<String, String> {
        val boundary = body.lineSequence().first().trim()
        return body.split(boundary).mapNotNull { part ->
            val name = Regex("name=\"([^\"]+)\"").find(part)?.groupValues?.get(1) ?: return@mapNotNull null
            name to part.substringAfter("\r\n\r\n").removeSuffix("\r\n")
        }.toMap()
    }
}
