package dev.stan.yotsuba.data.net

import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.PostAnswer
import dev.stan.yotsuba.domain.model.mimeOf
import dev.stan.yotsuba.domain.text.PostHtmlParser
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

/**
 * Sends posts to 4chan the way its own page does. A captcha belongs to the browser it was solved
 * in, so [client] carries the WebView's cookies and [userAgent] is the WebView's name.
 */
class Posting(
    private val client: OkHttpClient,
    private val userAgent: () -> String,
    private val site: String = "https://boards.4chan.org",
    private val sys: String = "https://sys.4chan.org",
) {
    /**
     * The address of 4chan's captcha script. It has a version in it, so the board's own page is
     * asked, once for as long as the app runs.
     */
    suspend fun captchaScript(board: String): String = script ?: runInterruptible(Dispatchers.IO) {
        val page = Request.Builder().url("$site/$board/").header("User-Agent", userAgent()).build()
        client.newCall(page).execute().use { reply ->
            if (!reply.isSuccessful) throw HttpException(reply.code)
            val found = SCRIPT.find(reply.body.string()) ?: throw IOException("the board's page has no captcha script")
            "https:" + found.groupValues[1]
        }
    }.also { script = it }

    @Volatile private var script: String? = null

    /** Never tries twice by itself: a second try could be a second post. */
    suspend fun send(draft: Draft, captcha: Captcha): PostAnswer {
        val request = Request.Builder()
            .url("$sys/${draft.board}/post")
            .header("User-Agent", userAgent())
            .header("Accept", "application/json")
            .header("Origin", site)
            .header("Referer", if (draft.isThread) "$site/${draft.board}/" else "$site/${draft.board}/thread/${draft.threadNo}")
            .post(form(draft, captcha))
            .build()
        return try {
            runInterruptible(Dispatchers.IO) {
                client.newCall(request).execute().use { reply ->
                    if (reply.isSuccessful) read(reply.body.string(), draft) else PostAnswer.Unclear(HttpException(reply.code).toNetworkError())
                }
            }
        } catch (e: IOException) {
            // Without a connection nothing was sent. Any other failure may have come after 4chan had it all.
            if (e is UnknownHostException || e is ConnectException) throw e
            PostAnswer.Unclear(e.toNetworkError())
        }
    }

    private fun form(draft: Draft, captcha: Captcha) = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
        addFormDataPart("mode", "regist")
        addFormDataPart("pwd", password())
        if (!draft.isThread) addFormDataPart("resto", draft.threadNo.toString())
        addFormDataPart("name", draft.name)
        addFormDataPart("email", draft.options)
        if (draft.isThread) addFormDataPart("sub", draft.subject)
        addFormDataPart("com", draft.comment)
        addFormDataPart("t-challenge", captcha.challenge)
        addFormDataPart("t-response", captcha.response)
        draft.file?.let { file ->
            addFormDataPart("upfile", file.name + file.ext, File(file.path).asRequestBody(mimeOf(file.ext).toMediaType()))
            if (file.spoiler) addFormDataPart("spoiler", "on")
        }
    }.build()

    companion object {
        private val SCRIPT = Regex("""src="(//s\.4cdn\.org/js/tcaptcha[^"]+\.js)"""")
        private val ERROR = Regex(""""errmsg"[^>]*>(.*?)</span""", RegexOption.DOT_MATCHES_ALL)
        private val POSTED = Regex("""<!-- thread:([0-9]+),no:([0-9]+) -->""")
        private val random = SecureRandom()

        /** For 4chan's own "delete this post", which this app does not offer. */
        private fun password() = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

        /**
         * JSON as asked, or a page as some errors still are. 4chan answers 200 to both, and
         * writes its reasons as HTML in either.
         */
        internal fun read(body: String, draft: Draft): PostAnswer {
            val json = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: SerializationException) {
                null
            }
            val reason = json?.get("error")?.jsonPrimitive?.contentOrNull ?: ERROR.find(body)?.groupValues?.get(1)
            if (reason != null) return PostAnswer.Refused(PostHtmlParser.parse(reason).plainText.trim())
            val page = POSTED.find(body)
            val thread = json?.get("tid")?.jsonPrimitive?.longOrNull ?: page?.groupValues?.get(1)?.toLong() ?: 0
            val post = json?.get("pid")?.jsonPrimitive?.longOrNull ?: page?.groupValues?.get(2)?.toLong() ?: 0
            return when {
                // A thread is its first post, and 4chan leaves one of the two at zero.
                draft.isThread && maxOf(thread, post) > 0 -> maxOf(thread, post).let { PostAnswer.Posted(it, it) }
                !draft.isThread && post > 0 -> PostAnswer.Posted(draft.threadNo, post)
                else -> PostAnswer.Unclear(null)
            }
        }

        /** [cookies] are the WebView's. A slow upload of a few megabytes has to fit in the time. */
        fun client(cookies: CookieJar): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(cookies)
            .retryOnConnectionFailure(false)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
