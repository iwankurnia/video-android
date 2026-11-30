package com.iwankurnia.video.feature.network.nas

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * WebDAV over OkHttp, as in Files: PROPFIND to list, GET with ranges to read. HTTPS uses the system's trust unless the share pins its own certificate, which is then the
 * only one accepted. Client paths sit under the share's WebDAV path ("/" = that path).
 */
class WebDavClient(
    override val share: NasShare,
    base: OkHttpClient,
    private val newParser: () -> XmlPullParser,
) : NasClient {
    private val baseUrl: HttpUrl = baseUrlOf(share)
    private val basePath: String = NasPaths.normalise(NasPaths.percentDecode(share.path))

    private val client: OkHttpClient = run {
        val auth = DavAuth(share.user, share.password, baseUrl)
        base.newBuilder()
            .followSslRedirects(false)
            .authenticator(auth.authenticator)
            .addInterceptor(auth.interceptor)
            .apply {
                val pin = share.pinnedCertSha256
                if (share.https && pin.isNotBlank()) {
                    val tm = PinnedTrustManager(pin)
                    sslSocketFactory(tm.sslContext().socketFactory, tm)
                    hostnameVerifier(tm.hostnameVerifier(javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()))
                }
            }
            .build()
    }

    @Volatile private var lastOk = 0L
    @Volatile private var retired = false

    override val isConnected: Boolean get() = System.currentTimeMillis() - lastOk < 60_000
    override val isRetired: Boolean get() = retired

    override fun closeIfIdle(now: Long) {
        if (retired || now - lastOk > PooledClient.IDLE_MS) client.connectionPool.evictAll()
    }

    override fun retire() {
        retired = true
    }

    override fun close() = client.connectionPool.evictAll()

    /** The URL of a client path; folders end with "/" so servers don't redirect. */
    fun url(path: String, dir: Boolean = false): HttpUrl {
        val segs = NasPaths.segments(basePath) + NasPaths.segments(path)
        val encoded = segs.joinToString("/", prefix = "/") { NasPaths.encodeSegment(it) } + if (dir && segs.isNotEmpty()) "/" else ""
        return baseUrl.newBuilder().encodedPath(encoded).build()
    }

    private fun <T> io(block: () -> T): T = try {
        block().also { lastOk = System.currentTimeMillis() }
    } catch (e: Exception) {
        throw NasErrors.map(e, share)
    }

    private fun propfind(path: String, depth: Int, dir: Boolean): List<DavEntry>? {
        val req = Request.Builder()
            .url(url(path, dir))
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML))
            .header("Depth", depth.toString())
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (resp.code != 207 && !resp.isSuccessful) throw HttpStatusException(resp.code, "PROPFIND")
            val body = resp.body ?: return emptyList()
            return body.byteStream().use { PropfindParser.parse(it, newParser()) }
        }
    }

    private fun requestPath(path: String): String = NasPaths.normalise(NasPaths.percentDecode(url(path, true).encodedPath))

    override fun list(path: String): List<NasEntry> = io {
        val entries = propfind(path, 1, dir = true) ?: throw HttpStatusException(404, "PROPFIND")
        PropfindParser.children(requestPath(path), entries).map { e ->
            NasEntry(NasPaths.child(path, e.name), e.name, e.isCollection, if (e.isCollection) 0 else e.length, e.modified)
        }
    }

    private fun statNow(path: String): NasEntry? {
        val p = NasPaths.normalise(path)
        val e = propfind(p, 0, dir = p == "/")?.firstOrNull() ?: return null
        return NasEntry(p, NasPaths.name(p).ifEmpty { share.name }, e.isCollection, if (e.isCollection) 0 else e.length, e.modified)
    }

    override fun stat(path: String): NasEntry? = io { statNow(path) }

    override fun openRead(path: String): InputStream = io {
        val resp = client.newCall(Request.Builder().url(url(path)).get().build()).execute()
        if (!resp.isSuccessful) {
            resp.close()
            throw HttpStatusException(resp.code, "GET")
        }
        val body = resp.body ?: throw IOException("Empty reply.")
        object : FilterInputStream(body.byteStream()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                super.read(b, off, len)
            } catch (e: IOException) {
                throw NasErrors.map(e, share)
            }

            override fun close() {
                runCatching { super.close() }
                resp.close()
            }
        }
    }

    override fun openRandom(path: String, knownLength: Long): RandomReader = io {
        val length = if (knownLength >= 0) knownLength else (statNow(path) ?: throw HttpStatusException(404, "PROPFIND")).size
        WebDavRandomReader(client, url(path), length) { NasErrors.map(it, share) }
    }

    companion object {
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private const val PROPFIND_BODY = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/></d:prop></d:propfind>"

        fun baseUrlOf(s: NasShare): HttpUrl {
            val host = s.host.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
            return try {
                HttpUrl.Builder().scheme(if (s.https) "https" else "http").host(host.removePrefix("[").removeSuffix("]")).port(s.port).build()
            } catch (e: IllegalArgumentException) {
                throw NasException("\"${s.host}\" isn't an address Video can use. Check the share in Files.")
            }
        }
    }
}

/**
 * Seeking reads over HTTP ranges: one open "bytes=pos-" response is read on while reads go
 * forward; a jump back, or far ahead, opens a new range. A server that ignores ranges is read up to
 * the position.
 */
class WebDavRandomReader(
    private val client: OkHttpClient,
    private val url: HttpUrl,
    override val length: Long,
    private val describe: (Throwable) -> IOException,
) : RandomReader {
    private var response: Response? = null
    private var stream: InputStream? = null
    private var streamPos = -1L

    @Synchronized
    override fun read(position: Long, buffer: ByteArray, offset: Int, len: Int): Int {
        if (position >= length) return -1
        if (len == 0) return 0
        try {
            val s = stream
            if (s == null || position < streamPos || position > streamPos + SKIP_LIMIT) {
                open(position)
            } else if (position > streamPos) {
                skipFully(s, position - streamPos)
                streamPos = position
            }
            val n = stream!!.read(buffer, offset, len)
            if (n > 0) streamPos += n
            if (n < 0) closeStream()
            return n
        } catch (e: IOException) {
            closeStream()
            throw describe(e)
        }
    }

    private fun open(position: Long) {
        closeStream()
        val req = Request.Builder().url(url).header("Range", RangeHeader.from(position)).header("Accept-Encoding", "identity").get().build()
        val resp = client.newCall(req).execute()
        when (resp.code) {
            206 -> {
                stream = BufferedInputStream(resp.body!!.byteStream(), 64 * 1024)
                streamPos = position
            }
            200 -> {
                val s = BufferedInputStream(resp.body!!.byteStream(), 64 * 1024)
                skipFully(s, position)
                stream = s
                streamPos = position
            }
            else -> {
                resp.close()
                throw HttpStatusException(resp.code, "GET")
            }
        }
        response = resp
    }

    private fun skipFully(s: InputStream, n: Long) {
        var left = n
        val scratch = ByteArray(16 * 1024)
        while (left > 0) {
            val r = s.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (r < 0) throw IOException("The file ended early.")
            left -= r
        }
    }

    private fun closeStream() {
        runCatching { stream?.close() }
        runCatching { response?.close() }
        stream = null
        response = null
        streamPos = -1
    }

    @Synchronized
    override fun close() = closeStream()

    private companion object {
        const val SKIP_LIMIT = 512L * 1024
    }
}

/** HTTP Range headers, kept apart so the tests can check them. */
object RangeHeader {
    /** "bytes=1000-" from [start], or "bytes=1000-1999" for [length] bytes. */
    fun from(start: Long, length: Long = -1): String = if (length > 0) "bytes=$start-${start + length - 1}" else "bytes=$start-"
}

/** HTTP Digest (RFC 7616) as plain functions. */
object DigestAuth {
    fun hash(algorithm: String, s: String): String {
        val md = MessageDigest.getInstance(if (algorithm.startsWith("SHA-256", true)) "SHA-256" else "MD5")
        return md.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun header(params: Map<String, String>, user: String, password: String, method: String, uri: String, nc: Int, cnonce: String): String {
        val realm = params["realm"] ?: ""
        val nonce = params["nonce"] ?: ""
        val algorithm = params["algorithm"] ?: "MD5"
        val qop = params["qop"]?.split(',')?.map { it.trim() }?.let { if ("auth" in it) "auth" else null }
        var ha1 = hash(algorithm, "$user:$realm:$password")
        if (algorithm.endsWith("-sess", true)) ha1 = hash(algorithm, "$ha1:$nonce:$cnonce")
        val ha2 = hash(algorithm, "$method:$uri")
        val ncHex = "%08x".format(nc)
        val response = if (qop != null) hash(algorithm, "$ha1:$nonce:$ncHex:$cnonce:$qop:$ha2") else hash(algorithm, "$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"").append(quote(user)).append('"')
            append(", realm=\"").append(quote(realm)).append('"')
            append(", nonce=\"").append(quote(nonce)).append('"')
            append(", uri=\"").append(quote(uri)).append('"')
            append(", algorithm=").append(algorithm)
            append(", response=\"").append(response).append('"')
            if (qop != null) append(", qop=").append(qop).append(", nc=").append(ncHex).append(", cnonce=\"").append(cnonce).append('"')
            params["opaque"]?.let { append(", opaque=\"").append(quote(it)).append('"') }
        }
    }

    private fun quote(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
}

/**
 * Basic and Digest sign-in for one WebDAV share. Credentials go only to the share's own scheme,
 * host and port, so a redirect elsewhere never gets them.
 */
class DavAuth(private val user: String, private val password: String, private val origin: HttpUrl) {
    private sealed interface Scheme {
        data object Basic : Scheme
        data class Digest(val params: Map<String, String>) : Scheme
    }

    @Volatile private var scheme: Scheme? = null
    private val nc = AtomicInteger(0)
    private val random = SecureRandom()
    private val hasCredentials get() = user.isNotEmpty() || password.isNotEmpty()

    fun sameOrigin(url: HttpUrl): Boolean =
        url.scheme == origin.scheme && url.host.equals(origin.host, ignoreCase = true) && url.port == origin.port

    val interceptor = Interceptor { chain ->
        var req = chain.request()
        if (req.header("Authorization") == null && sameOrigin(req.url)) {
            header(req)?.let { req = req.newBuilder().header("Authorization", it).build() }
        }
        chain.proceed(req)
    }

    val authenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            if (!hasCredentials || !sameOrigin(response.request.url)) return null
            val challenges = response.challenges()
            val digest = challenges.firstOrNull { it.scheme.equals("Digest", true) }
            val basic = challenges.firstOrNull { it.scheme.equals("Basic", true) }
            val stale = digest?.authParams?.get("stale")?.equals("true", true) == true
            if (response.priorResponse?.code == 401 && !stale) return null
            scheme = when {
                digest != null -> Scheme.Digest(digest.authParams.filterKeys { it != null }.mapKeys { it.key!!.lowercase() })
                basic != null -> Scheme.Basic
                else -> return null
            }
            nc.set(0)
            val h = header(response.request) ?: return null
            return response.request.newBuilder().header("Authorization", h).build()
        }
    }

    private fun header(req: Request): String? = when (val s = scheme) {
        null -> null
        Scheme.Basic -> Credentials.basic(user, password, Charsets.UTF_8)
        is Scheme.Digest -> {
            val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
            val cnonce = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            DigestAuth.header(s.params, user, password, req.method, uri, nc.incrementAndGet(), cnonce)
        }
    }
}

/** One &lt;response&gt; of a PROPFIND multistatus. */
data class DavEntry(val href: String, val displayName: String?, val length: Long, val modified: Long, val isCollection: Boolean) {
    val path: String get() = PropfindParser.hrefPath(href)
    val name: String get() = NasPaths.name(path)
}

/** Reads a WebDAV multistatus (namespace-aware; only 2xx propstats count). */
object PropfindParser {
    fun parse(input: InputStream, parser: XmlPullParser): List<DavEntry> {
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(input, null)
        val out = mutableListOf<DavEntry>()
        val text = StringBuilder()
        var inResponse = false
        var inPropstat = false
        var inResourceType = false
        var href: String? = null
        var responseOk = true
        var name: String? = null
        var length = 0L
        var modified = 0L
        var collection = false
        var psName: String? = null
        var psLength: Long? = null
        var psModified: Long? = null
        var psCollection = false
        var psOk = true

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    text.setLength(0)
                    when (parser.name) {
                        "response" -> {
                            inResponse = true
                            href = null; responseOk = true; name = null; length = 0; modified = 0; collection = false
                        }
                        "propstat" -> if (inResponse) {
                            inPropstat = true
                            psName = null; psLength = null; psModified = null; psCollection = false; psOk = true
                        }
                        "resourcetype" -> inResourceType = true
                        "collection" -> if (inResourceType) psCollection = true
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> parser.text?.let { text.append(it) }
                XmlPullParser.END_TAG -> {
                    val value = text.toString().trim()
                    when (parser.name) {
                        "href" -> if (inResponse && !inPropstat && href == null) href = value
                        "displayname" -> if (inPropstat) psName = value
                        "getcontentlength" -> if (inPropstat) psLength = value.toLongOrNull()
                        "getlastmodified" -> if (inPropstat) psModified = parseDate(value)
                        "resourcetype" -> inResourceType = false
                        "status" -> {
                            val ok = statusOk(value)
                            if (inPropstat) psOk = ok else if (inResponse) responseOk = ok
                        }
                        "propstat" -> if (inPropstat) {
                            inPropstat = false
                            if (psOk) {
                                psName?.let { name = it }
                                psLength?.let { length = it }
                                psModified?.let { modified = it }
                                if (psCollection) collection = true
                            }
                        }
                        "response" -> if (inResponse) {
                            inResponse = false
                            val h = href
                            if (h != null && responseOk) out += DavEntry(h, name?.ifBlank { null }, length, modified, collection)
                        }
                    }
                    text.setLength(0)
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun statusOk(status: String): Boolean {
        val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: return true
        return code in 200..299
    }

    fun parseDate(s: String): Long {
        if (s.isBlank()) return 0
        runCatching { return ZonedDateTime.parse(s.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        runCatching { return OffsetDateTime.parse(s.trim()).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(s.trim()).toEpochMilli() }
        return 0
    }

    fun hrefPath(href: String): String {
        var h = href.trim()
        val scheme = h.indexOf("://")
        if (scheme in 1..10) {
            val slash = h.indexOf('/', scheme + 3)
            h = if (slash < 0) "/" else h.substring(slash)
        }
        h = h.substringBefore('?').substringBefore('#')
        return NasPaths.normalise(NasPaths.percentDecode(h))
    }

    /** The children of [requestPath] among a Depth 1 reply (the folder itself, "." and ".." dropped). */
    fun children(requestPath: String, entries: List<DavEntry>): List<DavEntry> {
        val self = NasPaths.normalise(requestPath)
        val prefix = if (self == "/") "/" else "$self/"
        val direct = entries.filter { e ->
            val p = e.path
            p != self && p.startsWith(prefix) && '/' !in p.removePrefix(prefix) && isChildName(p.removePrefix(prefix))
        }
        if (direct.isNotEmpty() || entries.any { it.path == self }) return direct
        val folder = entries.firstOrNull()?.path
        return entries.drop(1).filter { isChildName(it.name) && it.path != folder }
    }

    private fun isChildName(name: String) = name.isNotEmpty() && name != "." && name != ".."
}
