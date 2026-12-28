package dev.stan.yotsuba.data.net

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cache
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NetworkLayerTest {
    @get:Rule val cacheDir = TemporaryFolder()
    private val server = MockWebServer()
    private var offline = false

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun client(rateLimitHost: String = "a.4cdn.org"): OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(cacheDir.root, 10L * 1024 * 1024))
        .addInterceptor(StaleIfOfflineInterceptor { offline })
        .addNetworkInterceptor(RateLimitInterceptor(host = rateLimitHost, minIntervalMs = 200))
        .addNetworkInterceptor(CachePolicyInterceptor())
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    private fun api() = FourChanApi(client(), server.url("/").toString())

    private fun answer(body: String, code: Int = 200, vararg headers: String) =
        server.enqueue(MockResponse(code, headersOf(*headers), body))

    private fun <T> OkHttpClient.get(path: String, read: (Response) -> T): T =
        newCall(Request.Builder().url(server.url(path)).build()).execute().use(read)

    @Test fun `a reply is parsed and asked for by its address`() = runTest {
        answer("""{"boards":[{"board":"g","title":"Technology"}]}""")
        answer("""{"posts":[{"no":1,"time":1}]}""")
        val api = api()
        assertEquals("g", api.boards().boards.single().board)
        assertEquals(1L, api.thread("g", 1).posts.single().no)
        assertEquals("/boards.json", server.takeRequest().target)
        assertEquals("/g/thread/1.json", server.takeRequest().target)
    }

    @Test fun `anything but success surfaces with its code`() = runTest {
        val api = api()
        for (code in listOf(404, 500)) {
            answer("no", code)
            assertEquals(code, (runCatching { api.thread("g", 1) }.exceptionOrNull() as HttpException).code)
        }
    }

    @Test fun `asking for a fresh reply goes past the cache`() = runTest {
        repeat(2) { answer("""{"boards":[]}""") }
        val api = api()
        api.boards()
        api.boards()
        assertEquals(1, server.requestCount)
        api.boards(fresh = true)
        assertEquals(2, server.requestCount)
    }

    @Test fun `boards are cached for a day whatever the server says`() {
        answer("""{"boards":[]}""", 200, "Cache-Control", "max-age=5, stale-while-revalidate=10")
        val client = client()
        client.get("/boards.json") { assertEquals("public, max-age=86400", it.header("Cache-Control")) }
        client.get("/boards.json") { }
        assertEquals(1, server.requestCount)
    }

    @Test fun `threads always revalidate`() {
        val date = "Wed, 21 Oct 2015 07:28:00 GMT"
        answer("""{"posts":[]}""", 200, "Cache-Control", "max-age=5", "Last-Modified", date)
        answer("", 304)
        val client = client()
        client.get("/g/thread/1.json") { assertEquals("public, max-age=0", it.header("Cache-Control")) }
        client.get("/g/thread/1.json") { assertEquals(200, it.code) }
        assertNull(server.takeRequest().headers["If-Modified-Since"])
        assertEquals(date, server.takeRequest().headers["If-Modified-Since"])
    }

    @Test fun `offline serves what the cache has, whatever its age`() {
        val paths = listOf("/boards.json", "/g/catalog.json", "/g/thread/1.json")
        val client = client()
        paths.forEach { path ->
            answer("""{"posts":[{"no":1,"time":1}]}""", 200, "Cache-Control", "max-age=5")
            client.get(path) { it.body.string() }
        }
        offline = true
        paths.forEach { path -> client.get(path) { assertTrue("$path: ${it.code}", it.body.string().contains("\"no\":1")) } }
        client.get("/a/catalog.json") { assertEquals(504, it.code) }
        assertEquals(paths.size, server.requestCount)
    }

    @Test fun `the rate limiter spaces requests to its host and no other`() {
        var now = 0L
        val slept = mutableListOf<Long>()
        fun client(host: String) = OkHttpClient.Builder()
            .addNetworkInterceptor(RateLimitInterceptor(host, 1_000, { now }, { slept += it }))
            .build()
        repeat(5) { answer("{}") }
        val limited = client(server.url("/").host)
        limited.get("/") { }
        limited.get("/") { }
        now = 1_500
        limited.get("/") { }
        assertEquals(listOf(1_000L, 500L), slept)
        val other = client("a.4cdn.org")
        repeat(2) { other.get("/") { } }
        assertEquals(2, slept.size)
    }

    @Test fun `the API gets the app's user agent, other hosts keep OkHttp's`() {
        repeat(2) { answer("{}") }
        val agent = "Yotsuba/1.2.3"
        for (host in listOf(server.url("/").host, "a.4cdn.org")) {
            OkHttpClient.Builder().addInterceptor(UserAgentInterceptor(agent, setOf(host))).build().get("/") { }
        }
        assertEquals(agent, server.takeRequest().headers["User-Agent"])
        assertTrue(server.takeRequest().headers["User-Agent"].orEmpty().startsWith("okhttp/"))
    }
}
