package dev.stan.yotsuba.data.cloud

import dev.stan.yotsuba.data.net.HttpException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NextcloudTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private val base get() = server.url("/").toString().trimEnd('/')
    private fun answer(code: Int, body: String = "") = server.enqueue(MockResponse(code = code, body = body))

    // Signing in.

    @Test fun `a login is opened in the browser and asked after until the user approves it`() = runTest {
        val login = NextcloudLogin(http)
        answer(200, """{"poll":{"token":"tok","endpoint":"$base/login/v2/poll"},"login":"$base/login/v2/flow/abc"}""")
        val pending = login.begin(server.url("/"))
        assertEquals("$base/login/v2/flow/abc", pending.url)
        assertEquals("/index.php/login/v2", server.takeRequest().target)

        answer(404, "[]")
        assertNull(login.poll(pending))
        assertEquals("token=tok", server.takeRequest().body?.utf8())

        answer(200, """{"server":"$base/","loginName":"me@example.com","appPassword":"secret"}""")
        // The password comes only once, so one bad answer after it is asked again.
        answer(503)
        answer(200, """{"ocs":{"meta":{},"data":{"id":"user1","email":null}}}""")
        assertEquals(NextcloudAccount(base, "me@example.com", "user1", "secret"), login.poll(pending))
        repeat(2) { server.takeRequest() }
        val whoAmI = server.takeRequest()
        assertEquals(Credentials.basic("me@example.com", "secret"), whoAmI.headers["Authorization"])
        assertEquals("true", whoAmI.headers["OCS-APIRequest"])
    }

    @Test fun `a server that is no Nextcloud says so with its code`() = runTest {
        answer(500)
        val thrown = runCatching { NextcloudLogin(http).begin(server.url("/")) }.exceptionOrNull()
        assertEquals(500, (thrown as HttpException).code)
    }

    @Test fun `a server address is taken the way people type it`() {
        fun url(typed: String) = NextcloudLogin.serverUrl(typed)?.toString()
        assertEquals("https://cloud.example.com/", url("cloud.example.com"))
        assertEquals("https://cloud.example.com/", url(" https://cloud.example.com/ "))
        assertEquals("https://example.com/nextcloud", url("example.com/nextcloud/index.php"))
        assertEquals("https://example.com:8443/", url("example.com:8443"))
        assertNull(url(""))
        assertNull(url("my cloud"))
        // The password would travel in the clear.
        assertNull(url("http://cloud.example.com"))
        assertEquals("http://10.0.2.2:8080/", NextcloudLogin.serverUrl("http://10.0.2.2:8080", allowHttp = true)?.toString())
    }

    // The folder.

    private fun folder() = NextcloudFolder(http, NextcloudAccount(base, "me", "user 1", "secret"))
    private val root = "/remote.php/dav/files/user%201/yotsuba-vault"

    @Test fun `the folders are made once and may be there already`() = runTest {
        answer(201)
        repeat(3) { answer(405) }
        folder().prepare()
        val made = List(4) { server.takeRequest() }
        assertEquals(listOf(root, "$root/m", "$root/t", "$root/s"), made.map { it.target })
        assertTrue(made.all { it.method == "MKCOL" && it.headers["Authorization"] == Credentials.basic("me", "secret") })
        answer(507)
        assertEquals(CloudError.SERVER_FULL, runCatching { folder().prepare() }.exceptionOrNull()?.toCloudError())
    }

    @Test fun `a login page that says 200 is not a folder that was made`() = runTest {
        answer(200, "<html>Log in</html>")
        assertEquals(CloudError.SERVER, runCatching { folder().prepare() }.exceptionOrNull()?.toCloudError())
    }

    @Test fun `a file goes up with its length and comes down as it was`() = runTest {
        answer(201)
        folder().put("m/abc", 5) { it.write("hello".encodeToByteArray()) }
        val put = server.takeRequest()
        assertEquals("PUT $root/m/abc 5 hello", "${put.method} ${put.target} ${put.headers["Content-Length"]} ${put.body?.utf8()}")
        answer(200, "hello")
        assertEquals("hello", folder().get("m/abc") { it.readBytes().decodeToString() })
    }

    @Test fun `deleting what is gone is fine, and only files pass through the server's trash`() = runTest {
        answer(204)
        answer(404)
        folder().delete("m/abc")
        folder().delete("s/abc")
        assertNull(server.takeRequest().headers["X-NC-Skip-Trashbin"])
        assertEquals("true", server.takeRequest().headers["X-NC-Skip-Trashbin"])
    }

    @Test fun `errors are told apart`() {
        assertEquals(CloudError.SIGNED_OUT, HttpException(401).toCloudError())
        assertEquals(CloudError.SERVER_FULL, HttpException(507).toCloudError())
        assertEquals(CloudError.SERVER, HttpException(503).toCloudError())
        assertEquals(CloudError.OFFLINE, IOException().toCloudError())
        assertEquals(CloudError.SERVER, IllegalStateException().toCloudError())
    }
}
