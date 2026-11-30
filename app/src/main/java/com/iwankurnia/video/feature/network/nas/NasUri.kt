package com.iwankurnia.video.feature.network.nas

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * `nas://<locationId>/<path>`: a file on one of Files' network locations. Each path segment is
 * percent-encoded (spaces as %20), so the uri survives Media3, Uri.parse and JSON alike.
 * The PlayItem key for the same file is "nas:<locationId><path>" ([key]).
 */
object NasUri {
    const val SCHEME = "nas"

    fun of(locationId: String, path: String): String =
        "$SCHEME://$locationId/" + NasPaths.segments(path).joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun isNas(uri: String): Boolean = uri.startsWith("$SCHEME://")

    /** (locationId, decoded path with a leading '/'), or null when [uri] is not a NAS uri. */
    fun parse(uri: String): Pair<String, String>? {
        if (!isNas(uri)) return null
        val rest = uri.removePrefix("$SCHEME://").substringBefore('?').substringBefore('#')
        val slash = rest.indexOf('/')
        if (slash == 0) return null
        if (slash < 0) return if (rest.isNotEmpty()) rest to "/" else null
        val id = rest.substring(0, slash)
        val segs = rest.substring(slash + 1).split('/').filter { it.isNotEmpty() }.map { seg ->
            // A bare '+' is a plus in a path, not a space.
            runCatching { URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8") }.getOrDefault(seg)
        }
        return id to NasPaths.normalise(segs.joinToString("/"))
    }

    /** The resume key of a NAS file: "nas:<locationId>/<path>". */
    fun key(locationId: String, path: String): String = "nas:$locationId${NasPaths.normalise(path)}"

    /** The key for a nas:// uri, or null. */
    fun keyOf(uri: String): String? = parse(uri)?.let { (id, path) -> key(id, path) }
}
