package com.iwankurnia.video.feature.extras

import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.model.SourceKind

/** Words for the Cast page and the widget, without Android types so the JVM tests can check them. */
object CastText {
    /** "3 screens found on this Wi-Fi". */
    fun found(n: Int): String = when (n) {
        0 -> "No screens found on this Wi-Fi"
        1 -> "1 screen found on this Wi-Fi"
        else -> "$n screens found on this Wi-Fi"
    }

    /**
     * Where a NAS or DLNA video comes from, for the widget's badge and the remote's source line:
     * "Home NAS" from "Streaming from Home NAS · 1080p", else the first part of its folder label.
     * Null for videos on the phone.
     */
    fun place(item: PlayItem): String? {
        if (item.source != SourceKind.NAS && item.source != SourceKind.DLNA) return null
        val fromSubtitle = item.subtitle.trim()
            .removePrefix("Streaming from ").removePrefix("From ")
            .substringBefore(" · ").trim()
        val fromFolder = item.folderLabel.trim().split('/', '›', '·', '>').firstOrNull()?.trim().orEmpty()
        return fromSubtitle.ifBlank { fromFolder }.ifBlank { if (item.source == SourceKind.NAS) "NAS" else "DLNA" }
    }

    /** "From Home NAS · with subtitles", "From this phone". */
    fun source(item: PlayItem, subtitles: Boolean): String {
        val from = when (item.source) {
            SourceKind.NAS, SourceKind.DLNA -> "From ${place(item)}"
            SourceKind.DOWNLOAD -> "From your downloads"
            SourceKind.STREAM -> item.subtitle.ifBlank { "Live stream" }
            SourceKind.SD -> "From the SD card"
            SourceKind.USB -> "From the USB drive"
            SourceKind.PHONE -> "From this phone"
        }
        return if (subtitles) "$from · with subtitles" else from
    }
}
