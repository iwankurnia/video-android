package com.iwankurnia.video.feature.network.shares

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.iwankurnia.video.feature.network.NetworkPrefs
import com.iwankurnia.video.feature.network.nas.NasClients
import com.iwankurnia.video.feature.network.nas.NasProtocol
import com.iwankurnia.video.feature.network.nas.NasShare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/** Names in Files' shares contract (docs/SHARES_PROVIDER.md, version 1; Video allowed from Files 1.0.13). */
object SharesContract {
    const val FILES_PACKAGE = "com.iwankurnia.files"
    const val AUTHORITY = "com.iwankurnia.files.shares"
    const val PATH_LOCATIONS = "locations"
    const val ACTION_ADD_LOCATION = "com.iwankurnia.files.action.ADD_LOCATION"
    const val EXTRA_LOCATION_ID = "location_id"
    const val GET_FILES_URL = "https://github.com/iwankurnia/files-android/releases/latest"

    const val METHOD_INFO = "info"
    const val RESULT_OK = "ok"
    const val RESULT_ENABLED = "enabled"

    val COLUMNS = arrayOf(
        "id", "name", "protocol", "host", "port", "share", "path", "root_path", "user", "auth",
        "password", "private_key", "key_name", "passphrase", "https", "pinned_cert_sha256", "host_key_fingerprint",
    )
}

/** What Video knows about Files' shares right now. */
sealed interface SharesStatus {
    data object Loading : SharesStatus
    /** Files isn't installed. */
    data object Missing : SharesStatus
    /**
     * Files is installed but too old for Video: before 1.0.10 there is no provider at all, and
     * before 1.0.13 it refuses Video (SecurityException). Both ask for an update.
     */
    data object TooOld : SharesStatus
    /** Video's own switch in Files (Settings → Network and PC) is off. */
    data object Off : SharesStatus
    /** Files answered with something unexpected. */
    data class Failed(val message: String) : SharesStatus
    /** The list; empty = no shares saved in Files yet. */
    data class Ready(val shares: List<NasShare>) : SharesStatus
}

/** Turns one provider row into a [NasShare]; [get] reads a column by name (null when absent). */
object SharesRows {
    fun share(get: (String) -> String?): NasShare? {
        val id = get("id")?.takeIf { it.isNotBlank() } ?: return null
        val protocol = runCatching { NasProtocol.valueOf(get("protocol").orEmpty().uppercase()) }.getOrNull() ?: return null
        val path = get("path").orEmpty()
        val root = get("root_path")?.takeIf { it.isNotBlank() } ?: if (protocol == NasProtocol.WEBDAV) "/" else path.ifBlank { "/" }
        return NasShare(
            id = id,
            name = get("name").orEmpty().ifBlank { get("host").orEmpty() },
            protocol = protocol,
            host = get("host").orEmpty(),
            // 0 (or nothing) means the protocol's usual port.
            port = get("port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort(protocol, get("https") == "1"),
            share = get("share").orEmpty(),
            path = path,
            rootPath = root,
            user = get("user").orEmpty(),
            auth = get("auth").orEmpty().ifBlank { "none" },
            password = get("password").orEmpty(),
            privateKey = get("private_key").orEmpty(),
            keyName = get("key_name").orEmpty(),
            passphrase = get("passphrase").orEmpty(),
            https = get("https") == "1",
            pinnedCertSha256 = get("pinned_cert_sha256").orEmpty(),
            hostKeyFingerprint = get("host_key_fingerprint").orEmpty(),
        )
    }

    fun defaultPort(p: NasProtocol, https: Boolean): Int = when (p) {
        NasProtocol.SMB -> 445
        NasProtocol.SFTP -> 22
        NasProtocol.WEBDAV -> if (https) 443 else 80
    }
}

/**
 * The client side of Files' shares provider. Keeps [status] current: refreshed on start, when Files
 * notifies a change on `locations`, and when Files is installed, updated or removed. Secrets stay
 * in memory only. Never throws: every refusal becomes a calm [SharesStatus].
 */
object FilesShares {
    private val baseUri: Uri = Uri.parse("content://${SharesContract.AUTHORITY}")
    val locationsUri: Uri = Uri.parse("content://${SharesContract.AUTHORITY}/${SharesContract.PATH_LOCATIONS}")

    private val _status = MutableStateFlow<SharesStatus>(SharesStatus.Loading)
    val status: StateFlow<SharesStatus> = _status

    /** Share id -> reachable (a quick TCP connect to its port); missing = not checked yet. */
    private val _online = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val online: StateFlow<Map<String, Boolean>> = _online

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var registered = false

    fun current(): List<NasShare> = (status.value as? SharesStatus.Ready)?.shares.orEmpty()

    fun find(id: String): NasShare? = current().firstOrNull { it.id == id }

    fun register(context: Context) {
        if (registered) return
        registered = true
        val app = context.applicationContext
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scope.launch { refresh(app) }
            }
        }
        // Registering an observer on a provider that refuses us is allowed (it only fails when the
        // authority is unknown, and then it is simply skipped).
        runCatching { app.contentResolver.registerContentObserver(locationsUri, true, observer) }
        val packages = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.data?.schemeSpecificPart == SharesContract.FILES_PACKAGE) {
                    // A freshly installed Files: the observer could not be registered before.
                    runCatching { app.contentResolver.unregisterContentObserver(observer) }
                    runCatching { app.contentResolver.registerContentObserver(locationsUri, true, observer) }
                    scope.launch { refresh(app) }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        runCatching { ContextCompat.registerReceiver(app, packages, filter, ContextCompat.RECEIVER_EXPORTED) }
        scope.launch { refresh(app) }
    }

    fun refreshAsync(context: Context) {
        val app = context.applicationContext
        scope.launch { refresh(app) }
    }

    /** Asks Files again; returns (and publishes) the new status. */
    suspend fun refresh(context: Context): SharesStatus = withContext(Dispatchers.IO) {
        lock.withLock {
            val s = read(context)
            _status.value = s
            if (s is SharesStatus.Ready) {
                NetworkPrefs.rememberNames(context, s.shares.associate { it.id to it.name })
                NasClients.prune(s.shares.map { it.id }.toSet())
            }
            s
        }
    }

    /**
     * Checks every share's port at once and publishes each answer in [online] as it comes (a slow
     * name lookup for one share never holds back the dots of the others).
     */
    fun checkReachable() {
        val shares = current()
        if (shares.isEmpty()) return
        scope.launch {
            shares.map { s ->
                async {
                    val ok = reachable(s.host, s.port)
                    _online.update { it + (s.id to ok) }
                }
            }.awaitAll()
        }
    }

    private fun reachable(host: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(host.removePrefix("[").removeSuffix("]"), port), 1500) }
        true
    }.getOrDefault(false)

    private fun read(context: Context): SharesStatus {
        try {
            context.packageManager.getPackageInfo(SharesContract.FILES_PACKAGE, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return SharesStatus.Missing
        }
        val info = try {
            context.contentResolver.call(baseUri, SharesContract.METHOD_INFO, null, null)
        } catch (e: IllegalArgumentException) {
            return SharesStatus.TooOld
        } catch (e: SecurityException) {
            // Files before 1.0.13 lets only Music in: an update brings Video's own switch.
            return SharesStatus.TooOld
        } catch (e: IllegalStateException) {
            return SharesStatus.Off
        } catch (e: Exception) {
            return SharesStatus.Failed("Files didn't answer. Open Files once, then come back.")
        } ?: return SharesStatus.TooOld
        if (!info.getBoolean(SharesContract.RESULT_OK, false)) return SharesStatus.TooOld
        if (!info.getBoolean(SharesContract.RESULT_ENABLED, true)) return SharesStatus.Off
        return try {
            val cursor = context.contentResolver.query(locationsUri, SharesContract.COLUMNS, null, null, null)
                ?: return SharesStatus.Failed("Files didn't answer. Open Files once, then come back.")
            cursor.use { SharesStatus.Ready(rows(it)) }
        } catch (e: IllegalStateException) {
            // "Video's access to your network shares is turned off in Files: Settings → Network and PC."
            SharesStatus.Off
        } catch (e: SecurityException) {
            SharesStatus.TooOld
        } catch (e: IllegalArgumentException) {
            SharesStatus.TooOld
        } catch (e: Exception) {
            // Anything else the provider throws (a dead process, a bad row): never crash a refresh.
            SharesStatus.Failed("Files didn't answer. Open Files once, then come back.")
        }
    }

    private fun rows(c: Cursor): List<NasShare> = buildList {
        while (c.moveToNext()) {
            SharesRows.share { col ->
                val i = c.getColumnIndex(col)
                if (i < 0 || c.isNull(i)) null else c.getString(i)
            }?.let(::add)
        }
    }

    /** Files' Add a location screen, or the edit screen for [locationId]. False when Files can't open it. */
    fun openAddLocation(context: Context, locationId: String? = null): Boolean = runCatching {
        val intent = Intent(SharesContract.ACTION_ADD_LOCATION).setPackage(SharesContract.FILES_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (locationId != null) intent.putExtra(SharesContract.EXTRA_LOCATION_ID, locationId)
        context.startActivity(intent)
    }.isSuccess

    /** Files' own start screen (for its Settings switch). */
    fun openFiles(context: Context): Boolean = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(SharesContract.FILES_PACKAGE) ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /** The latest Files release on GitHub, in the browser. */
    fun getFiles(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SharesContract.GET_FILES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
