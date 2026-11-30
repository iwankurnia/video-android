package com.iwankurnia.video.feature.network

import android.content.Context

/**
 * Small bits the network track remembers between runs: SFTP host keys Video pinned itself (when
 * Files had none yet) and the names of shares, for messages when Files can't be asked. No secrets.
 */
object NetworkPrefs {
    private fun prefs(c: Context) = c.getSharedPreferences("network", Context.MODE_PRIVATE)

    fun hostKey(c: Context, id: String): String? = prefs(c).getString("host_key_$id", null)

    fun setHostKey(c: Context, id: String, fingerprint: String) = prefs(c).edit().putString("host_key_$id", fingerprint).apply()

    fun name(c: Context, id: String): String? = prefs(c).getString("name_$id", null)

    fun rememberNames(c: Context, names: Map<String, String>) {
        val p = prefs(c)
        val e = p.edit()
        names.forEach { (id, n) -> if (p.getString("name_$id", null) != n) e.putString("name_$id", n) }
        e.apply()
    }
}
