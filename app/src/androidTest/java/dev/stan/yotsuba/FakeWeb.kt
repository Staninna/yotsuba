package dev.stan.yotsuba

import android.graphics.Bitmap
import android.graphics.Color
import dev.stan.yotsuba.data.net.dto.CatalogPageDto
import dev.stan.yotsuba.data.net.dto.PostDto
import dev.stan.yotsuba.data.net.dto.ThreadDto
import java.io.ByteArrayOutputStream
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** The internet as far as a test needs it: answers by URL, and 404 for everything else. */
class FakeWeb : Interceptor {
    private val pages = ConcurrentHashMap<String, ByteArray>()
    val asked = CopyOnWriteArrayList<String>()

    @Volatile var offline = false

    /** One address whose host is gone while the network is fine. */
    @Volatile var unreachable: String? = null

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url.toString()
        asked += url
        if (offline || url == unreachable) throw UnknownHostException("offline")
        val body = pages[url]
        return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (body == null) 404 else 200).message("").body((body ?: ByteArray(0)).toResponseBody()).build()
    }

    fun page(url: String, body: ByteArray) {
        pages[url] = body
    }

    fun gone(url: String) {
        pages -= url
    }

    fun boards(json: String) = page("${API}boards.json", json.encodeToByteArray())

    fun catalog(board: String, vararg threads: PostDto) =
        page("$API$board/catalog.json", Json.encodeToString(listOf(CatalogPageDto(1, threads.toList()))).encodeToByteArray())

    /** A thread as 4chan has it now, with a picture behind every file in it. */
    fun thread(board: String, vararg posts: PostDto) {
        page(threadUrl(board, posts.first().no), Json.encodeToString(ThreadDto(posts.toList())).encodeToByteArray())
        posts.filter { it.tim != null }.forEach {
            page(fileUrl(board, it), PICTURE)
            page("https://i.4cdn.org/$board/${it.tim}s.jpg", PICTURE)
        }
    }

    fun pruned(board: String, no: Long) = gone(threadUrl(board, no))

    companion object {
        private const val API = "https://a.4cdn.org/"

        fun threadUrl(board: String, no: Long) = "$API$board/thread/$no.json"
        fun fileUrl(board: String, post: PostDto) = "https://i.4cdn.org/$board/${post.tim}${post.ext}"

        /** A real picture, so whatever decodes it has something to show. */
        val PICTURE: ByteArray = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120, 153, 34)) }
                .compress(Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()

        /** A post the way 4chan writes one. With [file] it carries a picture of that name. */
        fun post(no: Long, text: String = "post $no", subject: String? = null, file: String? = null, op: Long = 0) = PostDto(
            no = no, resto = op, time = 1_700_000_000 + no, name = "Anonymous", com = text, sub = subject,
            tim = file?.let { 1_700_000_000_000 + no }, filename = file, ext = file?.let { ".png" },
            w = file?.let { 64 }, h = file?.let { 48 }, fsize = file?.let { PICTURE.size.toLong() },
        )
    }
}
