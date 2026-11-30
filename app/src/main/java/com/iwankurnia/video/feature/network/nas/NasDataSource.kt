@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.iwankurnia.video.feature.network.nas

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.iwankurnia.video.feature.network.nas.NasUri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Plays `nas://<locationId>/<path>` straight from the share with real seeking: each open starts a
 * positioned reader at the asked position and reads ranges from there (SMB and SFTP read at an
 * offset; WebDAV asks for an HTTP range).
 */
class NasDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var reader: RandomReader? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val (client, path) = try {
            NasClients.resolve(dataSpec.uri.toString())
        } catch (e: IOException) {
            throw DataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        val r = try {
            client.openRandom(path)
        } catch (e: FileNotFoundException) {
            throw DataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        } catch (e: IOException) {
            throw DataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (dataSpec.position > r.length) {
            r.close()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        reader = r
        position = dataSpec.position
        val left = r.length - position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, left) else left
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val r = reader ?: throw IOException("Not open")
        val n = try {
            r.read(position, buffer, offset, minOf(length.toLong(), remaining).toInt())
        } catch (e: IOException) {
            throw DataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            reader?.close()
        } finally {
            reader = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}

/** Where the player reads a uri from. */
sealed interface SourceRoute {
    /** A downloaded copy on the phone. */
    data class Downloaded(val file: File) : SourceRoute
    /** Straight from the share. */
    data object Nas : SourceRoute
    /** content://, file://, http(s):// and the rest: Media3's own. */
    data object Default : SourceRoute

    companion object {
        /**
         * A NAS or DLNA video plays from its downloaded copy when it has one; nas:// streams from
         * the share otherwise; everything else is Media3's own.
         */
        fun decide(uri: String, downloaded: File?, exists: (File) -> Boolean = { it.isFile }): SourceRoute = when {
            uri.startsWith("file:") || uri.startsWith("content:") -> Default
            downloaded != null && exists(downloaded) -> Downloaded(downloaded)
            NasUri.isNas(uri) -> Nas
            else -> Default
        }
    }
}

/**
 * The player's DataSource: picks a route per opened uri ([SourceRoute.decide]) and hands the read
 * on. Installed as `Playback.dataSourceFactory`; [fallback] is `Playback.defaultFactory`.
 */
class RoutingDataSource(
    private val fallback: DataSource,
    private val nas: DataSource,
    private val downloadedFor: (String) -> File?,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        fallback.addTransferListener(transferListener)
        nas.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri.toString()
        return when (val route = SourceRoute.decide(uri, downloadedFor(uri))) {
            is SourceRoute.Downloaded -> {
                active = fallback
                fallback.open(dataSpec.buildUpon().setUri(Uri.fromFile(route.file)).build())
            }
            SourceRoute.Nas -> {
                active = nas
                nas.open(dataSpec)
            }
            SourceRoute.Default -> {
                active = fallback
                fallback.open(dataSpec)
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: throw IOException("Not open")

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory(private val defaults: DataSource.Factory, private val downloadedFor: (String) -> File?) : DataSource.Factory {
        override fun createDataSource(): DataSource = RoutingDataSource(defaults.createDataSource(), NasDataSource(), downloadedFor)
    }
}
