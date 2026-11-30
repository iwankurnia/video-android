package com.iwankurnia.video.feature.network.nas

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.auth.NtlmAuthenticator
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** Windows shares, NAS boxes and Macs over SMB 2/3 (smbj), as in Files. Paths are inside the share. */
class SmbClient(share: NasShare) : PooledClient<SmbClient.Conn>(share) {
    class Conn(val client: SMBClient, val connection: Connection, val session: Session, val share: DiskShare)

    override fun connect(): Conn {
        val client = SMBClient(config())
        try {
            val connection = client.connect(share.host, share.port)
            val session = connection.authenticate(SmbAuth.context(share.user, share.password))
            val disk = session.connectShare(share.share) as? DiskShare
                ?: throw NasException("\"${share.share}\" on ${share.host} isn't a folder share.")
            return Conn(client, connection, session, disk)
        } catch (e: Throwable) {
            runCatching { client.close() }
            throw e
        }
    }

    override fun isAlive(c: Conn): Boolean = c.connection.isConnected && c.share.isConnected

    override fun disconnect(c: Conn) {
        runCatching { c.share.close() }
        runCatching { c.session.close() }
        runCatching { c.connection.close() }
        runCatching { c.client.close() }
    }

    override fun isConnectionFailure(e: Throwable): Boolean = e !is SMBApiException && e !is NasException

    override fun list(path: String): List<NasEntry> = io { c ->
        c.share.list(NasPaths.toSmb(path))
            .filter { it.fileName != "." && it.fileName != ".." }
            .filter { (it.fileAttributes and HIDDEN_SYSTEM) != HIDDEN_SYSTEM }
            .map { info ->
                val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                NasEntry(NasPaths.child(path, info.fileName), info.fileName, isDir, if (isDir) 0 else info.endOfFile, info.lastWriteTime.toEpochMillis())
            }
    }

    override fun stat(path: String): NasEntry? = io { c -> statOn(c, path) }

    private fun statOn(c: Conn, path: String): NasEntry? {
        val p = NasPaths.toSmb(path)
        if (p.isEmpty()) return NasEntry("/", share.share, true, 0, 0)
        return try {
            val info = c.share.getFileInformation(p)
            NasEntry(
                NasPaths.normalise(path), NasPaths.name(path), info.standardInformation.isDirectory,
                info.standardInformation.endOfFile, info.basicInformation.lastWriteTime.toEpochMillis(),
            )
        } catch (e: SMBApiException) {
            if (e.status in NasErrors.SMB_NOT_FOUND || e.status == NtStatus.STATUS_NOT_A_DIRECTORY) null else throw e
        }
    }

    private fun openForRead(c: Conn, path: String) = c.share.openFile(
        NasPaths.toSmb(path),
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
    )

    override fun openRead(path: String): InputStream = io { c ->
        val f = openForRead(c, path)
        guard(f.inputStream) { f.close() }
    }

    override fun openRandom(path: String, knownLength: Long): RandomReader = io { c ->
        val f = openForRead(c, path)
        val length = if (knownLength >= 0) knownLength else try {
            f.fileInformation.standardInformation.endOfFile
        } catch (e: Throwable) {
            runCatching { f.close() }
            throw e
        }
        guard(length, { pos, buf, off, len -> f.read(buf, pos, off, len) }) { f.close() }
    }

    companion object {
        private val HIDDEN_SYSTEM = FileAttributes.FILE_ATTRIBUTE_HIDDEN.value or FileAttributes.FILE_ATTRIBUTE_SYSTEM.value

        /** smbj connects through this factory: the only way to give the connect a time limit. */
        private object TimedSocketFactory : SocketFactory() {
            private const val CONNECT_MS = 8_000
            override fun createSocket(): Socket = Socket()
            override fun createSocket(host: String, port: Int): Socket = Socket().apply { connect(InetSocketAddress(host, port), CONNECT_MS) }
            override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket = Socket().apply {
                bind(InetSocketAddress(localHost, localPort))
                connect(InetSocketAddress(host, port), CONNECT_MS)
            }
            override fun createSocket(host: InetAddress, port: Int): Socket = Socket().apply { connect(InetSocketAddress(host, port), CONNECT_MS) }
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket = Socket().apply {
                bind(InetSocketAddress(localAddress, localPort))
                connect(InetSocketAddress(address, port), CONNECT_MS)
            }
        }

        fun config(): SmbConfig = SmbConfig.builder()
            .withTimeout(30, TimeUnit.SECONDS)
            .withSocketFactory(TimedSocketFactory)
            // NTLM only: home servers don't use Kerberos, and Android has no GSS-API for SPNEGO.
            .withAuthenticators(NtlmAuthenticator.Factory())
            .build()
    }
}

/** Who signs in to SMB: blank = guest, "DOMAIN\user" splits off the domain. */
object SmbAuth {
    data class Parts(val user: String, val domain: String?)

    fun split(user: String): Parts {
        val u = user.trim()
        return if ('\\' in u) Parts(u.substringAfter('\\'), u.substringBefore('\\').ifBlank { null }) else Parts(u, null)
    }

    fun context(user: String, password: String): AuthenticationContext {
        if (user.isBlank()) return AuthenticationContext.guest()
        val p = split(user)
        return AuthenticationContext(p.user, password.toCharArray(), p.domain)
    }
}
