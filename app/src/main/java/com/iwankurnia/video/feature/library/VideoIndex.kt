package com.iwankurnia.video.feature.library

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.iwankurnia.video.core.model.LocalVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A MediaStore volume: "external_primary" is the phone, others are SD cards and USB sticks. */
data class VolumeInfo(val name: String, val kind: StorageKind)

/**
 * Everything the phone's MediaStore knows about videos, at one moment. [hdr] holds the ids the
 * phone marked as HDR (PQ or HLG); [permitted] is false until READ_MEDIA_VIDEO is granted.
 */
data class LibrarySnapshot(
    val videos: List<LocalVideo>,
    val volumes: Map<String, VolumeInfo>,
    val hdr: Set<Long>,
    val permitted: Boolean,
) {
    private val byId: Map<Long, LocalVideo> by lazy { videos.associateBy { it.id } }

    fun byKey(key: String): LocalVideo? = key.removePrefix("ms:").takeIf { key.startsWith("ms:") }?.toLongOrNull()?.let { byId[it] }

    fun storageOf(v: LocalVideo): StorageKind = volumes[v.volume]?.kind
        ?: if (v.volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) StorageKind.PHONE else StorageKind.SD
}

/**
 * The phone's videos from MediaStore (internal storage, SD cards, USB sticks), kept current with a
 * ContentObserver. Trashed and pending files are left out. Files inside `.nomedia` folders are not
 * in MediaStore's video table at all (Android files them as "not media" and lets only their owner
 * or an all-files app see them), so the ".nomedia" setting cannot bring them back.
 */
object VideoIndex {
    private const val TAG = "VideoIndex"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow<LibrarySnapshot?>(null)
    val state: StateFlow<LibrarySnapshot?> get() = _state
    private lateinit var appContext: Context
    private var observing = false

    fun init(context: Context) {
        appContext = context.applicationContext
        scope.launch {
            for (r in requests) {
                // Coalesce bursts (a camera recording or a copy notifies many times).
                if (_state.value != null) delay(400)
                runCatching { _state.value = load(appContext) }.onFailure { Log.w(TAG, "MediaStore query failed", it) }
            }
        }
        observe()
        refresh()
    }

    /** Asks for a fresh read (after a permission change, a rename or a trash). */
    fun refresh() {
        if (!::appContext.isInitialized) return
        observe()
        requests.trySend(Unit)
    }

    /** Reads again when the permission changed since the last read (back from system settings). */
    fun refreshIfPermissionChanged(context: Context) {
        val now = hasPermission(context)
        if (_state.value?.permitted != now) refresh()
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED

    private fun observe() {
        if (observing || !::appContext.isInitialized) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { requests.trySend(Unit) }
        }
        runCatching {
            appContext.contentResolver.registerContentObserver(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
            observing = true
        }
    }

    private fun load(context: Context): LibrarySnapshot {
        val volumes = volumes(context)
        if (!hasPermission(context)) return LibrarySnapshot(emptyList(), volumes, emptySet(), permitted = false)
        val out = ArrayList<LocalVideo>()
        val hdr = HashSet<Long>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.VOLUME_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.COLOR_TRANSFER,
        )
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_EXCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Video.Media.DATE_ADDED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
        }
        context.contentResolver.query(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), projection, args, null)?.use { cur ->
            while (cur.moveToNext()) {
                val id = cur.getLong(0)
                val volume = cur.getString(4) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(volume), id).toString()
                out += LocalVideo(
                    id = id,
                    uri = uri,
                    name = cur.getString(1) ?: "Video $id",
                    folder = cur.getString(2) ?: "",
                    relativePath = cur.getString(3) ?: "",
                    volume = volume,
                    sizeBytes = cur.getLong(5),
                    durationMs = cur.getLong(6),
                    width = cur.getInt(7),
                    height = cur.getInt(8),
                    dateAddedMs = cur.getLong(9) * 1000,
                    dateTakenMs = cur.getLong(10),
                    mime = cur.getString(11) ?: "video/*",
                )
                if (!cur.isNull(12)) {
                    val transfer = cur.getInt(12)
                    if (transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG) hdr += id
                }
            }
        }
        return LibrarySnapshot(out, volumes, hdr, permitted = true)
    }

    private fun volumes(context: Context): Map<String, VolumeInfo> {
        val names = runCatching { MediaStore.getExternalVolumeNames(context) }.getOrDefault(emptySet())
        val sm = context.getSystemService(StorageManager::class.java)
        val byName = runCatching { sm.storageVolumes.associateBy { it.mediaStoreVolumeName } }.getOrDefault(emptyMap())
        return names.associateWith { name ->
            val sv = byName[name]
            val primary = name == MediaStore.VOLUME_EXTERNAL_PRIMARY || sv?.isPrimary == true
            VolumeInfo(name, LibraryRules.storageKind(primary, sv?.getDescription(context)))
        }
    }
}
