package com.iwankurnia.video.core.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Sort keys of the Videos tab ("All videos") and folders. */
enum class VideoSort { DATE_ADDED, DATE_TAKEN, NAME, SIZE, LENGTH, LAST_PLAYED }

/** Every user setting in one place. Defaults are the canvas's defaults (Settings board). */
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** First run finished (Welcome screen). */
    val onboarded: Boolean = false,
    // Playing
    val resume: Boolean = true,
    val gestures: Boolean = true,
    /** Keep playing sound when leaving the app or locking the phone. */
    val backgroundSound: Boolean = true,
    /** Picture in picture when going home while a video plays. */
    val autoPip: Boolean = true,
    /** Turn with the video: wide videos sideways, upright ones upright. */
    val autoRotate: Boolean = true,
    /** Use the phone's video chip; off prefers software decoders. */
    val hardwareDecoding: Boolean = true,
    val doubleTapSeconds: Int = 10,
    val startSpeed: Float = 1f,
    // Subtitles
    /** Preferred subtitle languages in order, ISO 639-1 ("en,id"). */
    val subtitleLanguages: String = "en,id",
    /** 0 Small, 1 Normal, 2 Large, 3 Huge. */
    val subtitleSize: Int = 1,
    /** ARGB of the subtitle text. */
    val subtitleColour: Long = 0xFFFFFFFF,
    val subtitleBox: Boolean = true,
    val subtitleLift: Boolean = true,
    /** Keyless online subtitle search (Podnapisi); only the file name is sent. */
    val subtitlesOnline: Boolean = true,
    /** Look online by itself when a video has none in the preferred languages. */
    val subtitlesAuto: Boolean = false,
    // Library
    val showCameraClips: Boolean = true,
    val showNomedia: Boolean = false,
    /** Folders left out of Videos, Folders and Search: LocalVideo.folderKey values. */
    val hiddenFolders: Set<String> = emptySet(),
    val sort: VideoSort = VideoSort.DATE_ADDED,
    val sortDescending: Boolean = true,
    /** Per-folder sort: "<folderKey>=<SORT>:<asc|desc>". */
    val folderSorts: Set<String> = emptySet(),
    val folderGrid: Boolean = false,
    // Network
    val dlnaDiscovery: Boolean = true,
    val downloadsWifiOnly: Boolean = true,
)

private val Context.store by preferencesDataStore(name = "settings")

object SettingsStore {
    private object K {
        val theme = stringPreferencesKey("theme")
        val onboarded = booleanPreferencesKey("onboarded")
        val resume = booleanPreferencesKey("resume")
        val gestures = booleanPreferencesKey("gestures")
        val bg = booleanPreferencesKey("background_sound")
        val pip = booleanPreferencesKey("auto_pip")
        val rotate = booleanPreferencesKey("auto_rotate")
        val hw = booleanPreferencesKey("hardware_decoding")
        val dt = intPreferencesKey("double_tap_seconds")
        val speed = floatPreferencesKey("start_speed")
        val subLangs = stringPreferencesKey("subtitle_languages")
        val subSize = intPreferencesKey("subtitle_size")
        val subColour = stringPreferencesKey("subtitle_colour")
        val subBox = booleanPreferencesKey("subtitle_box")
        val subLift = booleanPreferencesKey("subtitle_lift")
        val subOnline = booleanPreferencesKey("subtitles_online")
        val subAuto = booleanPreferencesKey("subtitles_auto")
        val camera = booleanPreferencesKey("show_camera")
        val nomedia = booleanPreferencesKey("show_nomedia")
        val hidden = stringSetPreferencesKey("hidden_folders")
        val sort = stringPreferencesKey("sort")
        val sortDesc = booleanPreferencesKey("sort_desc")
        val folderSorts = stringSetPreferencesKey("folder_sorts")
        val folderGrid = booleanPreferencesKey("folder_grid")
        val dlna = booleanPreferencesKey("dlna_discovery")
        val wifiOnly = booleanPreferencesKey("downloads_wifi_only")
    }

    fun flow(context: Context): Flow<AppSettings> = context.store.data.map { it.toSettings() }

    suspend fun get(context: Context): AppSettings = flow(context).first()

    suspend fun update(context: Context, change: (AppSettings) -> AppSettings) {
        context.store.edit { p ->
            val s = change(p.toSettings())
            p[K.theme] = s.theme.name
            p[K.onboarded] = s.onboarded
            p[K.resume] = s.resume
            p[K.gestures] = s.gestures
            p[K.bg] = s.backgroundSound
            p[K.pip] = s.autoPip
            p[K.rotate] = s.autoRotate
            p[K.hw] = s.hardwareDecoding
            p[K.dt] = s.doubleTapSeconds
            p[K.speed] = s.startSpeed
            p[K.subLangs] = s.subtitleLanguages
            p[K.subSize] = s.subtitleSize
            p[K.subColour] = s.subtitleColour.toString()
            p[K.subBox] = s.subtitleBox
            p[K.subLift] = s.subtitleLift
            p[K.subOnline] = s.subtitlesOnline
            p[K.subAuto] = s.subtitlesAuto
            p[K.camera] = s.showCameraClips
            p[K.nomedia] = s.showNomedia
            p[K.hidden] = s.hiddenFolders
            p[K.sort] = s.sort.name
            p[K.sortDesc] = s.sortDescending
            p[K.folderSorts] = s.folderSorts
            p[K.folderGrid] = s.folderGrid
            p[K.dlna] = s.dlnaDiscovery
            p[K.wifiOnly] = s.downloadsWifiOnly
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            theme = this[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.theme,
            onboarded = this[K.onboarded] ?: d.onboarded,
            resume = this[K.resume] ?: d.resume,
            gestures = this[K.gestures] ?: d.gestures,
            backgroundSound = this[K.bg] ?: d.backgroundSound,
            autoPip = this[K.pip] ?: d.autoPip,
            autoRotate = this[K.rotate] ?: d.autoRotate,
            hardwareDecoding = this[K.hw] ?: d.hardwareDecoding,
            doubleTapSeconds = this[K.dt] ?: d.doubleTapSeconds,
            startSpeed = this[K.speed] ?: d.startSpeed,
            subtitleLanguages = this[K.subLangs] ?: d.subtitleLanguages,
            subtitleSize = this[K.subSize] ?: d.subtitleSize,
            subtitleColour = this[K.subColour]?.toLongOrNull() ?: d.subtitleColour,
            subtitleBox = this[K.subBox] ?: d.subtitleBox,
            subtitleLift = this[K.subLift] ?: d.subtitleLift,
            subtitlesOnline = this[K.subOnline] ?: d.subtitlesOnline,
            subtitlesAuto = this[K.subAuto] ?: d.subtitlesAuto,
            showCameraClips = this[K.camera] ?: d.showCameraClips,
            showNomedia = this[K.nomedia] ?: d.showNomedia,
            hiddenFolders = this[K.hidden] ?: d.hiddenFolders,
            sort = this[K.sort]?.let { runCatching { VideoSort.valueOf(it) }.getOrNull() } ?: d.sort,
            sortDescending = this[K.sortDesc] ?: d.sortDescending,
            folderSorts = this[K.folderSorts] ?: d.folderSorts,
            folderGrid = this[K.folderGrid] ?: d.folderGrid,
            dlnaDiscovery = this[K.dlna] ?: d.dlnaDiscovery,
            downloadsWifiOnly = this[K.wifiOnly] ?: d.downloadsWifiOnly,
        )
    }
}
