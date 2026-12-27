package dev.stan.yotsuba.data

import dev.stan.yotsuba.data.net.FourChanApi
import dev.stan.yotsuba.domain.model.ArchiveSource
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.NetworkError
import java.net.UnknownHostException
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageboardTest {
    private val asked = mutableListOf<String>()

    /** A 4chan and archives that answer with [answer]: a status code and a body. */
    private fun board(answer: (HttpUrl) -> Pair<Int, String>) = Imageboard(
        FourChanApi(
            OkHttpClient.Builder().addInterceptor { chain ->
                val url = chain.request().url
                asked += url.host
                val (code, body) = answer(url)
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("").body(body.toResponseBody()).build()
            }.build(),
        ),
    )

    private val found = 200 to """{"1":{"op":{"num":"1","timestamp":"0","op":"1","comment":"hi"},"posts":{}}}"""
    private val missing = 200 to """{"error":"Thread not found."}"""

    // /vr/ is carried by desuarchive, then archived.moe, then warosu, which has no API.

    @Test fun `a miss at the first archive moves on to the next`() = runTest {
        val r = board { if (it.host == "archived.moe") found else missing }.archivedThread("vr", 1) as DataResult.Success
        assertEquals(ArchiveSource.ARCHIVED_MOE, r.value.archive)
        assertEquals(listOf("desuarchive.org", "archived.moe"), asked)
    }

    @Test fun `a failed request moves on too`() = runTest {
        val r = board { if (it.host == "desuarchive.org") throw UnknownHostException() else found }.archivedThread("vr", 1)
        assertEquals(ArchiveSource.ARCHIVED_MOE, (r as DataResult.Success).value.archive)
    }

    @Test fun `a rate limit stops the chain`() = runTest {
        assertEquals(DataResult.Failure(NetworkError.RateLimited), board { 429 to "" }.archivedThread("vr", 1))
        assertEquals(listOf("desuarchive.org"), asked)
    }

    @Test fun `a miss everywhere is not found`() = runTest {
        assertEquals(DataResult.Failure(NetworkError.NotFound), board { missing }.archivedThread("vr", 1))
        assertEquals(listOf("desuarchive.org", "archived.moe"), asked)
    }

    @Test fun `a board nobody archives is not found without a request`() = runTest {
        assertEquals(DataResult.Failure(NetworkError.NotFound), board { found }.archivedThread("zzz", 1))
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun `the board list is asked for once, and without flash`() = runTest {
        val board = board { 200 to """{"boards":[{"board":"f","title":"Flash"},{"board":"g","title":"Technology"}]}""" }
        assertEquals(listOf("g"), (board.boards() as DataResult.Success).value.map { it.code })
        assertEquals("Technology", board.board("g")?.title)
        assertEquals(1, asked.size)
        board.boards(fresh = true)
        assertEquals(2, asked.size)
    }

    @Test fun `failures become something to tell the user`() = runTest {
        suspend fun error(code: Int) = (board { code to "" }.thread("g", 1) as DataResult.Failure).error
        assertEquals(NetworkError.NotFound, error(404))
        assertEquals(NetworkError.RateLimited, error(429))
        assertEquals(NetworkError.Server(503), error(503))
        assertEquals(NetworkError.Offline, error(504))
        assertEquals(DataResult.Failure(NetworkError.Offline), board { throw UnknownHostException() }.catalog("g"))
    }
}
