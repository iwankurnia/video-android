package com.iwankurnia.video.feature.network.nas

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.userauth.UserAuthException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** An error already worded for people. Everything a NAS client throws ends up as one of these. */
open class NasException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The item isn't there (lets callers tell "gone" from "broken"). */
class NasNotFoundException(message: String) : FileNotFoundException(message)

/** A WebDAV reply with an error status. */
class HttpStatusException(val code: Int, val method: String) : IOException("HTTP $code for $method")

/** The SFTP server showed a different host key from the pinned one. */
class HostKeyChangedException(val presented: String) : NasException(
    "The server's identity changed since it was saved. If you didn't reinstall or replace it, someone may be " +
        "pretending to be it. Edit the share in Files and test it again to accept the new identity.",
)

/** A pinned WebDAV certificate no longer matches. */
class PinMismatchException(val presented: String) : CertificateException("The certificate doesn't match the pinned one.")

/** Plain-language wording for every network failure (Files' wording, pointed at Files for fixes). */
object NasErrors {
    const val LOCAL_NETWORK_BLOCKED =
        "Video isn't allowed to use the local network. Allow \"Nearby devices\" for Video in Settings, then try again."

    fun map(e: Throwable, share: NasShare): IOException = when (e) {
        is NasException -> e
        is NasNotFoundException -> e
        else -> {
            val message = describe(e, share)
            if (isNotFound(e)) NasNotFoundException(message) else NasException(message, e)
        }
    }

    fun describe(e: Throwable, s: NasShare): String {
        val chain = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(8).toList()
        chain.firstOrNull { it is NasException }?.let { return it.message ?: "" }
        if (chain.any { it is PinMismatchException }) {
            return "${s.name}'s certificate changed since you trusted it. Edit the share in Files and test it again " +
                "before you trust the new one."
        }
        if (chain.any { it is UnknownHostException }) return "Can't find ${s.host}. Check that you're on the same Wi-Fi."
        if (chain.any { it.isLocalNetworkDenied() }) return LOCAL_NETWORK_BLOCKED
        chain.firstOrNull { it is ConnectException }?.let {
            return if (it.message?.contains("refused", ignoreCase = true) == true) {
                "${s.name} answered, but nothing is listening on port ${s.port}. Check that ${service(s.protocol)} is switched on."
            } else {
                "Can't reach ${s.name}. Check that you're on the same Wi-Fi."
            }
        }
        if (chain.any { it is NoRouteToHostException || it is SocketTimeoutException || it is PortUnreachableException }) {
            return "Can't reach ${s.name}. Check that you're on the same Wi-Fi."
        }
        chain.firstOrNull { it is SMBApiException }?.let { return smb((it as SMBApiException).status, s) }
        if (chain.any { it is UserAuthException }) {
            if (s.privateKey.isNotBlank() && chain.any { it.message.orEmpty().contains("decrypt", true) || it.message.orEmpty().contains("passphrase", true) }) {
                return "Couldn't open the key file for ${s.name}. Check its passphrase in Files."
            }
            return if (s.privateKey.isNotBlank()) "${s.name} didn't accept the key or the user name. Check the share in Files."
            else "${s.name} refused the user name or password. Check the share in Files."
        }
        chain.firstOrNull { it is SFTPException }?.let {
            return when ((it as SFTPException).statusCode) {
                Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> "That file or folder isn't on ${s.name} any more."
                Response.StatusCode.PERMISSION_DENIED -> "${s.name} said no: you don't have permission for that."
                Response.StatusCode.NO_SPACE_ON_FILESYSTEM, Response.StatusCode.QUOTA_EXCEEDED -> "${s.name} is full."
                else -> "${s.name} couldn't do that: ${com.iwankurnia.video.core.ui.plainError(it, "unknown problem").trimEnd('.')}."
            }
        }
        chain.firstOrNull { it is HttpStatusException }?.let { return http((it as HttpStatusException).code, s) }
        if (chain.any { it is SSLHandshakeException || it is SSLPeerUnverifiedException || it is CertificateException }) {
            return "${s.name}'s certificate isn't trusted. Test the share in Files to trust its certificate."
        }
        if (chain.any { it is SSLException }) return "The secure connection to ${s.name} broke off. Check that it uses HTTPS on port ${s.port}."
        if (chain.any { it is SocketException || it is java.io.EOFException }) {
            return "The connection to ${s.name} dropped. Check that you're on the same Wi-Fi, then try again."
        }
        return "Something went wrong with ${s.name}: ${plainReason(chain)}"
    }

    internal fun plainReason(chain: List<Throwable>): String {
        val prefix = Regex("^([\\w.$]+(Exception|Error)?: )+")
        val text = chain.asReversed().firstNotNullOfOrNull { t ->
            t.message?.replace(prefix, "")?.trim()?.takeIf { it.isNotBlank() && it.length < 160 }
        }
        return text?.trimEnd('.')?.let { "$it." } ?: "an unexpected problem. Try again."
    }

    fun smb(status: NtStatus?, s: NasShare): String = when (status) {
        NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED,
        NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED,
        -> "${s.name} refused the user name or password. Check the share in Files."
        NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_BAD_NETWORK_PATH -> "The share \"${s.share}\" doesn't exist on ${s.host}."
        NtStatus.STATUS_ACCESS_DENIED -> "${s.name} said no: you don't have permission for that."
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NOT_FOUND,
        -> "That file or folder isn't on ${s.name} any more."
        NtStatus.STATUS_DISK_FULL -> "${s.name} is full."
        NtStatus.STATUS_SHARING_VIOLATION -> "Another program on ${s.name} is using that file."
        else -> "${s.name} couldn't do that (${status?.name?.removePrefix("STATUS_")?.lowercase()?.replace('_', ' ') ?: "unknown error"})."
    }

    fun http(code: Int, s: NasShare): String = when (code) {
        401 -> "${s.name} refused the user name or password. Check the share in Files."
        403 -> "${s.name} said no: you don't have permission for that."
        404, 410 -> "That file or folder isn't on ${s.name} any more."
        409 -> "The folder it goes in isn't on ${s.name}."
        413, 507 -> "${s.name} is full, or the file is too big for it."
        423 -> "That file is locked on ${s.name}."
        in 500..599 -> "${s.name} had a problem (error $code). Try again in a moment."
        else -> "${s.name} couldn't do that (error $code)."
    }

    private fun isNotFound(e: Throwable): Boolean =
        generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(8).any { t ->
            (t is SMBApiException && t.status in SMB_NOT_FOUND) ||
                (t is SFTPException && (t.statusCode == Response.StatusCode.NO_SUCH_FILE || t.statusCode == Response.StatusCode.NO_SUCH_PATH)) ||
                (t is HttpStatusException && (t.code == 404 || t.code == 410)) ||
                t is FileNotFoundException
        }

    val SMB_NOT_FOUND = setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NOT_FOUND)

    private fun service(p: NasProtocol) = when (p) {
        NasProtocol.SMB -> "file sharing"
        NasProtocol.SFTP -> "SSH"
        NasProtocol.WEBDAV -> "the WebDAV server"
    }

    /** Android 17's local network protection fails sockets with EPERM / EACCES. */
    private fun Throwable.isLocalNetworkDenied(): Boolean {
        if (this !is SocketException && this !is ConnectException) return false
        val m = message.orEmpty()
        return m.contains("EPERM") || m.contains("EACCES") || m.contains("Operation not permitted") || m.contains("Permission denied")
    }
}
