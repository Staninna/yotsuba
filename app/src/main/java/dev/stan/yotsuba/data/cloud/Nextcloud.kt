package dev.stan.yotsuba.data.cloud

import android.util.Xml
import dev.stan.yotsuba.data.net.HttpException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.xmlpull.v1.XmlPullParser

/** A signed-in Nextcloud: an app password the user can revoke on the server at any time. */
@Serializable
data class NextcloudAccount(
    val server: String,
    val loginName: String,
    /** What WebDAV paths use; not always what the user signs in with. */
    val userId: String,
    val appPassword: String,
)

/** A login the user is finishing in the browser. */
data class PendingLogin(val url: String, val pollUrl: String, val token: String)

/** Signing in and out (Login Flow v2: the password itself never passes through the app). */
class NextcloudLogin(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class FlowReply(val poll: Poll, val login: String) {
        @Serializable
        data class Poll(val token: String, val endpoint: String)
    }

    @Serializable
    private data class LoginReply(val server: String, val loginName: String, val appPassword: String)

    @Serializable
    private data class UserReply(val ocs: Ocs) {
        @Serializable
        data class Ocs(val data: Data)

        @Serializable
        data class Data(val id: String)
    }

    suspend fun begin(server: HttpUrl): PendingLogin {
        val body = send(Request.Builder().url("${server.base()}/index.php/login/v2").post(EMPTY))
        val reply = json.decodeFromString<FlowReply>(body)
        return PendingLogin(
            url = reply.login.asSafeAs(server),
            pollUrl = reply.poll.endpoint.asSafeAs(server),
            token = reply.poll.token,
        )
    }

    /** A server behind a proxy may call itself http. When https reached it, https it stays. */
    private fun String.asSafeAs(typed: HttpUrl): String =
        if (typed.isHttps && startsWith("http://")) "https://" + removePrefix("http://") else this

    /** The account once the user has approved it in the browser; null while they have not. */
    suspend fun poll(login: PendingLogin): NextcloudAccount? {
        val form = FormBody.Builder().add("token", login.token).build()
        val body = try {
            send(Request.Builder().url(login.pollUrl).post(form))
        } catch (e: HttpException) {
            if (e.code == 404) return null else throw e
        }
        val reply = json.decodeFromString<LoginReply>(body)
        val server = reply.server.trimEnd('/').asSafeAs(login.pollUrl.toHttpUrl())
        return NextcloudAccount(server, reply.loginName, userId(server, reply), reply.appPassword)
    }

    /** The server hands out the password only once, so a hiccup right after it must not cost the login. */
    private suspend fun userId(server: String, login: LoginReply): String {
        var triesLeft = 3
        while (true) {
            try {
                val user = send(
                    Request.Builder().url("$server/ocs/v2.php/cloud/user?format=json")
                        .header("Authorization", Credentials.basic(login.loginName, login.appPassword))
                        .header("OCS-APIRequest", "true"),
                )
                return json.decodeFromString<UserReply>(user).ocs.data.id
            } catch (e: IOException) {
                if (--triesLeft == 0) throw e
                delay(1.seconds)
            }
        }
    }

    /** Takes the app password back on the server, so a lost phone can't use it. */
    suspend fun signOut(account: NextcloudAccount) {
        send(
            Request.Builder().url("${account.server}/ocs/v2.php/core/apppassword").delete()
                .header("Authorization", Credentials.basic(account.loginName, account.appPassword))
                .header("OCS-APIRequest", "true"),
        )
    }

    private suspend fun send(request: Request.Builder): String = runInterruptible(Dispatchers.IO) {
        http.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpException(response.code)
            response.body.string()
        }
    }

    companion object {
        private val EMPTY = ByteArray(0).toRequestBody()

        /** What the user typed as a server address, or null when it can't be one. */
        fun serverUrl(typed: String, allowHttp: Boolean = false): HttpUrl? {
            val text = typed.trim().trimEnd('/').removeSuffix("/index.php")
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null
            val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: return null
            return url.takeIf { it.isHttps || allowHttp }
        }

        private fun HttpUrl.base() = toString().trimEnd('/')

        /** Whether [host] is on a home network, which Android 17 guards with a permission. */
        suspend fun isLocal(host: String): Boolean = runInterruptible(Dispatchers.IO) {
            runCatching { InetAddress.getAllByName(host).any { it.isPrivate() } }.getOrDefault(false)
        }

        private fun InetAddress.isPrivate(): Boolean =
            isSiteLocalAddress || isLinkLocalAddress || (address.size == 16 && address[0].toInt() and 0xFE == 0xFC)

        /** Uploads can be slow at home; OkHttp's default ten seconds is not. */
        fun client(userAgent: String): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .writeTimeout(2, TimeUnit.MINUTES)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build()) }
            .build()
    }
}

/** The vault's folder on a server, as little of one as the sync needs. */
interface RemoteFolder {
    /** Creates the folders; fine when they are there already. */
    suspend fun prepare()

    suspend fun put(path: String, size: Long, write: (OutputStream) -> Unit)

    suspend fun <T> get(path: String, read: (InputStream) -> T): T

    /** Fine when it is gone already. */
    suspend fun delete(path: String)

    /** Names and sizes in one of the folders; empty when the folder does not exist. */
    suspend fun list(folder: String): Map<String, Long>

    companion object {
        const val MEDIA = "m"
        const val THREADS = "t"
        const val STATE = "s"
        val FOLDERS = listOf(MEDIA, THREADS, STATE)
    }
}

/** [RemoteFolder] over WebDAV: `yotsuba-vault` in the user's own files. */
class NextcloudFolder(http: OkHttpClient, private val account: NextcloudAccount) : RemoteFolder {
    /** A redirect is a failure: followed to some login page, a write would look as if it had worked. */
    private val http = http.newBuilder().followRedirects(false).build()
    private val root: HttpUrl = account.server.toHttpUrl().newBuilder()
        .addPathSegments("remote.php/dav/files").addPathSegment(account.userId).addPathSegment(NAME).build()

    override suspend fun prepare() {
        makeFolder(root)
        RemoteFolder.FOLDERS.forEach { makeFolder(url(it)) }
    }

    private suspend fun makeFolder(url: HttpUrl) = send(request(url).method("MKCOL", null)) {
        // 405: it exists. Any other answer, 200 too, is not from a Nextcloud: a login page in
        // front of it would say 200 to every delete as well.
        if (it.code != 201 && it.code != 405) throw HttpException(it.code)
    }

    override suspend fun put(path: String, size: Long, write: (OutputStream) -> Unit) {
        val body = object : RequestBody() {
            override fun contentType(): MediaType = BINARY
            override fun contentLength(): Long = size
            override fun writeTo(sink: BufferedSink) = write(sink.outputStream())
        }
        send(request(url(path)).put(body)) { if (!it.isSuccessful) throw HttpException(it.code) }
    }

    override suspend fun <T> get(path: String, read: (InputStream) -> T): T = send(request(url(path))) {
        if (!it.isSuccessful) throw HttpException(it.code)
        read(TaggedInput(it.body.byteStream(), ::ConnectionLost))
    }

    override suspend fun delete(path: String) = send(
        request(url(path)).delete().apply {
            // Superseded versions of a text would only fill the server's trash. A deleted
            // file does pass through it: one more place to find it back.
            if (!path.startsWith(RemoteFolder.MEDIA)) header("X-NC-Skip-Trashbin", "true")
        },
    ) {
        if (!it.isSuccessful && it.code != 404) throw HttpException(it.code)
    }

    override suspend fun list(folder: String): Map<String, Long> {
        val request = request(url(folder)).header("Depth", "1").method("PROPFIND", PROPS.toRequestBody(XML))
        return send(request) {
            when {
                it.code == 404 -> emptyMap()
                !it.isSuccessful -> throw HttpException(it.code)
                else -> parseListing(it.body.byteStream())
            }
        }
    }

    private fun url(path: String): HttpUrl = root.newBuilder().addPathSegments(path).build()

    private fun request(url: HttpUrl) = Request.Builder().url(url)
        .header("Authorization", Credentials.basic(account.loginName, account.appPassword))

    private suspend fun <T> send(request: Request.Builder, read: (Response) -> T): T = runInterruptible(Dispatchers.IO) {
        http.newCall(request.build()).execute().use(read)
    }

    companion object {
        const val NAME = "yotsuba-vault"
        private val BINARY = "application/octet-stream".toMediaType()
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private const val PROPS =
            """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/></d:prop></d:propfind>"""

        /** The files in a PROPFIND reply. The folder itself has no length and drops out. */
        internal fun parseListing(xml: InputStream): Map<String, Long> {
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(xml, null)
            }
            val files = HashMap<String, Long>()
            var href = ""
            while (true) {
                when (parser.next()) {
                    XmlPullParser.END_DOCUMENT -> return files
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "href" -> href = parser.nextText()
                        "getcontentlength" -> parser.nextText().toLongOrNull()?.let {
                            files[href.trimEnd('/').substringAfterLast('/')] = it
                        }
                    }
                }
            }
        }
    }
}

/** What went wrong with the server, in the words the status line needs. */
enum class CloudError {
    /** The app password no longer works: sign in again. */
    SIGNED_OUT,
    SERVER_FULL,
    OFFLINE,
    /** An object on the server does not open with this phone's code. */
    DAMAGED,
    /** The server took everything except some files it refused. */
    REFUSED,
    SERVER,
}

fun Throwable.toCloudError(): CloudError = when {
    this is HttpException && code == 401 -> CloudError.SIGNED_OUT
    this is HttpException && code == 507 -> CloudError.SERVER_FULL
    this is HttpException -> CloudError.SERVER
    this is DamagedObject -> CloudError.DAMAGED
    this is IOException -> CloudError.OFFLINE
    else -> CloudError.SERVER
}
