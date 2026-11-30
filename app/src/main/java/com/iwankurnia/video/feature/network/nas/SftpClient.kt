package com.iwankurnia.video.feature.network.nas

import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.ConnectionException
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive
import net.schmizz.sshj.userauth.method.AuthPassword
import net.schmizz.sshj.userauth.method.PasswordResponseProvider
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import java.io.InputStream
import java.util.EnumSet

/**
 * Any computer with SSH (sshj), as in Files. Paths are absolute on the server. The host key must
 * match Files' pin; when Files has none yet, Video pins the first key it sees itself ([learnPin])
 * and refuses a different one after that ([HostKeyChangedException]).
 */
class SftpClient(
    share: NasShare,
    private val ownPin: () -> String?,
    private val learnPin: (String) -> Unit,
) : PooledClient<SftpClient.Conn>(share) {
    class Conn(val ssh: SSHClient, val sftp: SFTPClient)

    /** The pin in force: Files' own, else the one Video learnt. */
    private fun pin(): String? = share.hostKeyFingerprint.ifBlank { null } ?: ownPin()?.ifBlank { null }

    override fun connect(): Conn {
        Crypto.ensure()
        val pin = pin()
        val verifier = PinnedHostKeyVerifier(pin)
        val ssh = SSHClient(DefaultConfig())
        ssh.connectTimeout = 8_000
        ssh.timeout = 30_000
        ssh.addHostKeyVerifier(verifier)
        try {
            try {
                ssh.connect(share.host, share.port)
            } catch (e: Exception) {
                if (verifier.mismatch) throw HostKeyChangedException(verifier.presented ?: "")
                throw e
            }
            authenticate(ssh)
            val sftp = ssh.newSFTPClient()
            if (pin == null) verifier.presented?.let { runCatching { learnPin(it) } }
            return Conn(ssh, sftp)
        } catch (e: Throwable) {
            runCatching { ssh.disconnect() }
            throw e
        }
    }

    private fun authenticate(ssh: SSHClient) {
        val user = share.user.trim()
        if (user.isEmpty()) throw NasException("${share.name} has no user name. SFTP always needs one: add it in Files.")
        val password = finder(share.password)
        if (share.privateKey.isNotBlank()) {
            val keys: KeyProvider = try {
                ssh.loadKeys(share.privateKey, null as String?, share.passphrase.takeIf { it.isNotEmpty() }?.let { finder(it) })
            } catch (e: Exception) {
                throw NasException("Couldn't read the key file for ${share.name}. Pick it again in Files.", e)
            }
            try {
                ssh.authPublickey(user, keys)
                return
            } catch (e: UserAuthException) {
                if (share.password.isEmpty()) throw e
            }
        }
        ssh.auth(user, AuthPassword(password), AuthKeyboardInteractive(PasswordResponseProvider(password)))
    }

    override fun isAlive(c: Conn): Boolean = c.ssh.isConnected && c.ssh.isAuthenticated

    override fun disconnect(c: Conn) {
        runCatching { c.sftp.close() }
        runCatching { c.ssh.disconnect() }
    }

    override fun isConnectionFailure(e: Throwable): Boolean =
        e !is SFTPException && e !is NasException && e !is UserAuthException &&
            (e is TransportException || e is ConnectionException || e is java.io.IOException)

    private fun entry(path: String, name: String, a: FileAttributes): NasEntry {
        val isDir = a.type == FileMode.Type.DIRECTORY
        return NasEntry(path, name, isDir, if (isDir) 0 else a.size, a.mtime * 1000)
    }

    override fun list(path: String): List<NasEntry> = io { c ->
        val dir = NasPaths.normalise(path)
        c.sftp.ls(dir).filter { it.name != "." && it.name != ".." }.map { info ->
            val child = NasPaths.child(dir, info.name)
            var attrs = info.attributes
            if (attrs.type == FileMode.Type.SYMLINK) runCatching { c.sftp.stat(child) }.getOrNull()?.let { attrs = it }
            entry(child, info.name, attrs)
        }
    }

    override fun stat(path: String): NasEntry? = io { c ->
        val p = NasPaths.normalise(path)
        c.sftp.statExistence(p)?.let { entry(p, NasPaths.name(p).ifEmpty { "/" }, it) }
    }

    override fun openRead(path: String): InputStream = io { c ->
        val rf = c.sftp.open(NasPaths.normalise(path), EnumSet.of(OpenMode.READ))
        guard(rf.ReadAheadRemoteFileInputStream(16)) { rf.close() }
    }

    override fun openRandom(path: String, knownLength: Long): RandomReader = io { c ->
        val rf = c.sftp.open(NasPaths.normalise(path), EnumSet.of(OpenMode.READ))
        val length = if (knownLength >= 0) knownLength else try {
            rf.length()
        } catch (e: Throwable) {
            runCatching { rf.close() }
            throw e
        }
        guard(length, { pos, buf, off, len -> rf.read(pos, buf, off, minOf(len, MAX_REQUEST)) }) { rf.close() }
    }

    private fun finder(secret: String) = object : PasswordFinder {
        override fun reqPassword(resource: Resource<*>?): CharArray = secret.toCharArray()
        override fun shouldRetry(resource: Resource<*>?): Boolean = false
    }

    private companion object {
        /** OpenSSH refuses SFTP messages over 256 KB; 32 KB pieces, as in Files. */
        const val MAX_REQUEST = 32 * 1024
    }
}
