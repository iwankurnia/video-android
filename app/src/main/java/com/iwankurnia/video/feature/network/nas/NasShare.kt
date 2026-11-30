package com.iwankurnia.video.feature.network.nas

enum class NasProtocol(val label: String) { SMB("SMB"), SFTP("SFTP"), WEBDAV("WebDAV") }

/**
 * One network location as Files shares it (docs/SHARES_PROVIDER.md), sign-in included. Lives in
 * memory only: secrets are never written to disk or logs ([toString] leaves them out).
 */
data class NasShare(
    val id: String,
    val name: String,
    val protocol: NasProtocol,
    val host: String,
    val port: Int,
    /** SMB: the share name; blank otherwise. */
    val share: String = "",
    /** As typed in Files (SMB: folder in the share; SFTP: absolute folder; WebDAV: the server's DAV path). */
    val path: String = "",
    /** Where browsing and scanning start, in client paths. */
    val rootPath: String = "/",
    val user: String = "",
    val auth: String = "none",
    val password: String = "",
    val privateKey: String = "",
    val keyName: String = "",
    val passphrase: String = "",
    val https: Boolean = false,
    /** WebDAV: SHA-256 (hex) of the one certificate trusted for this location; blank = system trust. */
    val pinnedCertSha256: String = "",
    /** SFTP: "SHA256:…" of the server's host key, pinned in Files; blank when never connected there. */
    val hostKeyFingerprint: String = "",
) {
    /** "SMB · 192.168.1.10 · /media/Video". */
    val address: String get() = "${protocol.label} · $host · $displayPath"

    /** The folder Video reads from, as people know it. */
    val displayPath: String
        get() = when (protocol) {
            NasProtocol.SMB -> {
                val inside = NasPaths.normalise(rootPath)
                "/" + share.trim('/') + if (inside == "/") "" else inside
            }
            NasProtocol.SFTP -> NasPaths.normalise(rootPath)
            NasProtocol.WEBDAV -> {
                val base = NasPaths.normalise(NasPaths.percentDecode(path))
                val inside = NasPaths.normalise(rootPath)
                if (inside == "/") base else NasPaths.normalise(base + inside)
            }
        }

    /** What a connection depends on: when it changes, the old connection is retired. */
    fun connectionKey(): String = listOf(
        protocol.name, host, port.toString(), share, path, user, auth, password, privateKey, passphrase,
        https.toString(), pinnedCertSha256, hostKeyFingerprint,
    ).joinToString("\u0000")

    override fun toString(): String = "NasShare($id, $name, ${protocol.label}, $host:$port)"
}

/** One item in a share listing. [path] is the client path ("/Video/a.mkv"). */
data class NasEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
)
