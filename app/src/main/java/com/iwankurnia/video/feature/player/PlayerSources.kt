package com.iwankurnia.video.feature.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.player.Playback

/** Building blocks of the player: media items, the media source factory and the renderers. */
@OptIn(UnstableApi::class)
internal object PlayerSources {
    private const val EXTRA_HEADERS = "video.headers"
    /** Prefix of the id of every subtitle FILE given to Media3, so its track can be found again. */
    const val SUB_ID = "ext|"

    /** The subtitle files of [item]: beside the video (from the source) plus those stored for it. */
    fun subFiles(context: Context, item: PlayItem): List<SubFile> {
        val beside = item.subtitleUris.map { u ->
            val name = Uri.decode(u.substringAfterLast('/')).substringAfterLast('/')
            SubFile(u, name, SubOrigin.BESIDE, SubtitleNames.languageFromName(name))
        }
        return (beside + SubtitleStore.files(context, item.key)).distinctBy { it.uri }
    }

    fun mediaItem(item: PlayItem, subs: List<SubFile>, preferred: List<String>): MediaItem {
        val configs = subs.mapNotNull { s ->
            val mime = SubtitleNames.mimeFor(s.name) ?: return@mapNotNull null
            val lang = s.language
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.uri))
                .setId(SUB_ID + s.uri)
                .setMimeType(mime)
                .setLabel(s.name)
                .setLanguage(lang)
                // Files with a preferred (or unknown) language are offered first.
                .setSelectionFlags(if (lang == null || lang in preferred) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        val extras = Bundle().apply {
            if (item.headers.isNotEmpty()) {
                putStringArray(EXTRA_HEADERS, item.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
            }
        }
        return MediaItem.Builder()
            .setMediaId(item.key)
            .setUri(item.uri)
            .setMimeType(adaptiveMime(item.mime, item.uri))
            .setSubtitleConfigurations(configs)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setDisplayTitle(item.title)
                    .setArtist(item.subtitle.ifBlank { item.folderLabel })
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    /** Only stream-list mime types steer Media3; anything else is left to its sniffing. */
    fun adaptiveMime(mime: String?, uri: String): String? {
        val m = mime?.lowercase()
        return when {
            m == "application/x-mpegurl" || m == "application/vnd.apple.mpegurl" || m == "audio/x-mpegurl" || m == "audio/mpegurl" -> MimeTypes.APPLICATION_M3U8
            m == "application/dash+xml" -> MimeTypes.APPLICATION_MPD
            uri.substringBefore('?').lowercase().endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            uri.substringBefore('?').lowercase().endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }

    fun headersOf(item: MediaItem): Map<String, String> {
        val a = item.mediaMetadata.extras?.getStringArray(EXTRA_HEADERS) ?: return emptyMap()
        return a.toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
    }

    /** Hardware decoders first (Media3's default), or software first when the setting is off. */
    fun renderers(context: Context, hardware: Boolean): DefaultRenderersFactory =
        DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .apply { if (!hardware) setMediaCodecSelector(softwareFirst) }

    private val softwareFirst = MediaCodecSelector { mime, secure, tunneling ->
        MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).sortedBy { if (it.softwareOnly) 0 else 1 }
    }

    /** Reads a subtitle file whole (any scheme the player can open, nas:// included). */
    fun readAll(context: Context, uri: String): ByteArray {
        val ds = Playback.factory(context).createDataSource()
        return try {
            ds.open(DataSpec(Uri.parse(uri)))
            DataSourceUtil.readToEnd(ds)
        } finally {
            runCatching { ds.close() }
        }
    }

    /** Parses a subtitle file with Media3's own parsers into a timeline, or null if it can't. */
    fun parseTimeline(bytes: ByteArray, mime: String): CueTimeline<Cue>? {
        val format = Format.Builder().setSampleMimeType(mime).build()
        val factory = DefaultSubtitleParserFactory()
        if (!factory.supportsFormat(format)) return null
        val parser = factory.create(format)
        val out = ArrayList<TimedCues<Cue>>()
        parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { c ->
            val end = if (c.durationUs == C.TIME_UNSET) Long.MAX_VALUE else c.endTimeUs
            if (c.startTimeUs != C.TIME_UNSET) out += TimedCues(c.startTimeUs, end, c.cues)
        }
        return CueTimeline(out)
    }
}

/**
 * The media source factory: Media3's default (progressive, HLS, DASH, RTSP) reading through
 * [Playback.factory] (nas:// once the network track installs it), plus per-item HTTP headers
 * (some IPTV lists need a User-Agent or Referer) added to every request of that item.
 */
@OptIn(UnstableApi::class)
internal class HeaderAwareSourceFactory(private val base: DataSource.Factory) : MediaSource.Factory {
    private val plain = DefaultMediaSourceFactory(base)
    private var drm: DrmSessionManagerProvider? = null
    private var errors: LoadErrorHandlingPolicy? = null

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        drm = drmSessionManagerProvider
        plain.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        errors = loadErrorHandlingPolicy
        plain.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = plain.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val headers = PlayerSources.headersOf(mediaItem)
        if (headers.isEmpty()) return plain.createMediaSource(mediaItem)
        val withHeaders = ResolvingDataSource.Factory(base) { spec -> spec.withAdditionalHeaders(headers) }
        val f = DefaultMediaSourceFactory(withHeaders)
        drm?.let { f.setDrmSessionManagerProvider(it) }
        errors?.let { f.setLoadErrorHandlingPolicy(it) }
        return f.createMediaSource(mediaItem)
    }
}
