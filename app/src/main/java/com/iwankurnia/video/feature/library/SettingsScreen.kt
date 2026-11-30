package com.iwankurnia.video.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import com.iwankurnia.video.BuildConfig
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.data.ThemeMode
import com.iwankurnia.video.core.ui.BackButton
import com.iwankurnia.video.core.ui.ChoicePill
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.Segmented
import com.iwankurnia.video.core.ui.SwitchRow
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.nav.DownloadsRoute
import com.iwankurnia.video.nav.NetworkRoute
import kotlinx.coroutines.launch
import java.util.Locale

/** Words for settings values (pure; unit-tested). */
object SettingsWords {
    val SKIP_SECONDS = listOf(5, 10, 15, 30)
    val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

    fun speed(s: Float): String =
        (if (s == s.toInt().toFloat()) s.toInt().toString() else String.format(Locale.UK, "%.2f", s).trimEnd('0').trimEnd('.')) + "×"

    /** "en,id" -> "English, Bahasa Indonesia". */
    fun languages(codes: String): String =
        codes.split(',').mapNotNull { MediaWords.language(it) }.joinToString(", ").ifBlank { "None chosen" }

    /** "Normal size, white, dark box". */
    fun textStyle(size: Int, colour: Long, box: Boolean): String {
        val sizeName = listOf("Small", "Normal", "Large", "Huge").getOrElse(size) { "Normal" }
        val colourName = when (colour and 0xFFFFFF) {
            0xFFFFFFL -> "white"
            0xFFFF00L, 0xFFEB3BL -> "yellow"
            0x000000L -> "black"
            else -> "own colour"
        }
        return "$sizeName size, $colourName, ${if (box) "dark box" else "no box"}"
    }
}

/** Settings (Settings board), every value through SettingsStore. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = appSettings() ?: AppSettings()
    val lib = librarySnapshot()
    fun set(change: (AppSettings) -> AppSettings) { scope.launch { SettingsStore.update(context, change) } }
    var hiddenOpen by remember { mutableStateOf(false) }
    val back = dropUnlessResumed { nav.popBackStack() }
    val scroll = rememberScrollState()
    val cs = MaterialTheme.colorScheme

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(bottom = 48.dp)),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        SubPageHeader("Settings", "Video ${BuildConfig.VERSION_NAME.substringBeforeLast('.')} · no account, no tracking", Modifier.parallaxTitle(scroll)) {
            Row { BackButton(back) }
        }

        Block("Look") {
            val names = listOf("System", "Light", "Dark")
            Segmented(
                names, names[s.theme.ordinal],
                { pick -> set { it.copy(theme = ThemeMode.entries[names.indexOf(pick)]) } },
                Modifier.widthIn(max = 320.dp),
            )
        }

        Block("Playing") {
            Rows(
                listOf(
                    { SwitchRow("Carry on where I stopped", s.resume, { v -> set { it.copy(resume = v) } }, "Every video remembers its place") },
                    { SwitchRow("Swipe gestures", s.gestures, { v -> set { it.copy(gestures = v) } }, "Brightness left, volume right, seek across") },
                    { SwitchRow("Keep playing sound", s.backgroundSound, { v -> set { it.copy(backgroundSound = v) } }, "When you leave Video or lock the phone") },
                    { SwitchRow("Small window when I go home", s.autoPip, { v -> set { it.copy(autoPip = v) } }, "Picture in picture") },
                    { SwitchRow("Turn with the video", s.autoRotate, { v -> set { it.copy(autoRotate = v) } }, "Wide videos play sideways, upright ones upright") },
                    { SwitchRow("Use the phone’s video chip", s.hardwareDecoding, { v -> set { it.copy(hardwareDecoding = v) } }, "Off plays odd files in software, slower") },
                    {
                        ChoiceRow("Double-tap skips", "Left side back, right side forward") {
                            SettingsWords.SKIP_SECONDS.forEach { n -> ChoicePill("$n s", s.doubleTapSeconds == n, { set { it.copy(doubleTapSeconds = n) } }) }
                        }
                    },
                    {
                        ChoiceRow("Starting speed", null) {
                            SettingsWords.SPEEDS.forEach { v -> ChoicePill(SettingsWords.speed(v), s.startSpeed == v, { set { it.copy(startSpeed = v) } }) }
                        }
                    },
                ),
            )
        }

        Block("Subtitles") {
            Rows(
                listOf(
                    { ListRow("Languages, in order", subtitle = SettingsWords.languages(s.subtitleLanguages)) },
                    { ListRow("Text style", subtitle = SettingsWords.textStyle(s.subtitleSize, s.subtitleColour, s.subtitleBox) + " · change it in the player") },
                    { SwitchRow("Find subtitles online", s.subtitlesOnline, { v -> set { it.copy(subtitlesOnline = v) } }, "Podnapisi, no account; only the file name is sent") },
                    { SwitchRow("Look online by itself", s.subtitlesAuto, { v -> set { it.copy(subtitlesAuto = v) } }, "When a video has none in your languages") },
                ),
            )
        }

        Block("Library") {
            val hidden = s.hiddenFolders.sorted()
            val rows = mutableListOf<@Composable () -> Unit>()
            rows += {
                ListRow(
                    "Folders you hid", subtitle = "Hide one from its ⋮ menu",
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(hidden.size.toString(), fontSize = 14.sp, color = cs.onSurfaceVariant)
                            if (hidden.isNotEmpty()) Icon(if (hiddenOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = cs.onSurfaceVariant)
                        }
                    },
                    onClick = { if (hidden.isNotEmpty()) hiddenOpen = !hiddenOpen },
                )
            }
            if (hiddenOpen) {
                hidden.forEach { key ->
                    val sample = lib?.videos?.firstOrNull { it.folderKey == key }
                    val name = sample?.let { LibraryRules.folderName(it) } ?: key.substringAfter(':').trimEnd('/').substringAfterLast('/').ifBlank { key }
                    val path = sample?.let { LibraryRules.pathLabel(lib.storageOf(it).label, it.relativePath) }
                        ?: LibraryRules.pathLabel("Phone", key.substringAfter(':'))
                    rows += {
                        ListRow(
                            name, subtitle = path,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                            trailing = { PillButton("Show again", { set { it.copy(hiddenFolders = it.hiddenFolders - key) } }) },
                        )
                    }
                }
            }
            rows += { SwitchRow("Show camera clips", s.showCameraClips, { v -> set { it.copy(showCameraClips = v) } }, "Off leaves them to Gallery") }
            rows += {
                SwitchRow(
                    "Show folders marked .nomedia", s.showNomedia, { v -> set { it.copy(showNomedia = v) } },
                    if (s.showNomedia) "Android keeps these files from video apps, so few or none can show" else "Apps use it to hide their files",
                )
            }
            Rows(rows)
        }

        Block("Network") {
            Rows(
                listOf(
                    { NavRow("Shares from Files", "Your NAS sign-ins come from Files · change them in Files › Settings") { nav.navigate(NetworkRoute) } },
                    { SwitchRow("Look for media servers and TVs", s.dlnaDiscovery, { v -> set { it.copy(dlnaDiscovery = v) } }, "DLNA on this Wi-Fi") },
                    { SwitchRow("Download only on Wi-Fi", s.downloadsWifiOnly, { v -> set { it.copy(downloadsWifiOnly = v) } }) },
                    { NavRow("Downloads", if (s.downloadsWifiOnly) "Wi-Fi only" else "On any network") { nav.navigate(DownloadsRoute) } },
                ),
            )
        }

        Block("About") {
            Rows(listOf({ ListRow("Video ${BuildConfig.VERSION_NAME}", subtitle = "Plays everything on your phone, your NAS and your own stream lists. No account, no tracking.") }))
        }
    }
}

@Composable
private fun Block(caption: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Caption(caption)
        content()
    }
}

@Composable
private fun Rows(rows: List<@Composable () -> Unit>) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, row -> Column(Modifier.fillMaxWidth().groupItem(i, rows.size, cs.surfaceContainer)) { row() } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(title: String, subtitle: String?, pills: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = cs.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { pills() }
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    ListRow(
        title, subtitle = subtitle, onClick = onClick,
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant) },
    )
}
