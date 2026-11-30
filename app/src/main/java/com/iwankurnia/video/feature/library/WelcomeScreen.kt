package com.iwankurnia.video.feature.library

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.iwankurnia.video.R
import com.iwankurnia.video.core.data.AppSettings
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.ui.BottomScrim
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.SwitchRow
import com.iwankurnia.video.core.ui.TitleSpace
import com.iwankurnia.video.nav.VideosRoute
import com.iwankurnia.video.nav.WelcomeRoute
import kotlinx.coroutines.launch

/** Android 17's "devices on this network" permission; older phones do not have it. */
const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
const val FILES_PACKAGE = "com.iwankurnia.files"

fun localNetworkPermissionExists(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 37 && runCatching { context.packageManager.getPermissionInfo(LOCAL_NETWORK_PERMISSION, 0) }.isSuccess

fun filesInstalled(context: Context): Boolean =
    runCatching { context.packageManager.getPackageInfo(FILES_PACKAGE, 0) }.isSuccess

private fun granted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** One step of the first run: a numbered circle (a tick once done), words, and its action. */
private data class Step(val title: String, val note: String, val action: String, val done: Boolean, val onClick: (() -> Unit)?)

/**
 * First run (Welcome board): the permissions Video asks for, the Files shares, the online
 * subtitle switch, then Start. Everything can be skipped ("Start, ask me later").
 */
@Composable
fun WelcomeScreen(nav: NavController) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val settings = appSettings() ?: AppSettings()

    var videos by remember { mutableStateOf(granted(context, Manifest.permission.READ_MEDIA_VIDEO)) }
    var notes by remember { mutableStateOf(granted(context, Manifest.permission.POST_NOTIFICATIONS)) }
    val hasLocalNet = remember { localNetworkPermissionExists(context) }
    var localNet by remember { mutableStateOf(hasLocalNet && granted(context, LOCAL_NETWORK_PERMISSION)) }
    var files by remember { mutableStateOf(filesInstalled(context)) }
    // A refusal Android will not ask again turns the step into "Settings".
    var blocked by remember { mutableStateOf(setOf<String>()) }
    LifecycleResumeEffect(Unit) {
        videos = granted(context, Manifest.permission.READ_MEDIA_VIDEO)
        notes = granted(context, Manifest.permission.POST_NOTIFICATIONS)
        if (hasLocalNet) localNet = granted(context, LOCAL_NETWORK_PERMISSION)
        files = filesInstalled(context)
        VideoIndex.refreshIfPermissionChanged(context)
        onPauseOrDispose { }
    }
    fun after(permission: String, ok: Boolean) {
        if (!ok && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)) blocked = blocked + permission
    }
    val askVideos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        videos = ok; after(Manifest.permission.READ_MEDIA_VIDEO, ok); VideoIndex.refresh()
    }
    val askNotes = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> notes = ok; after(Manifest.permission.POST_NOTIFICATIONS, ok) }
    val askLocal = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> localNet = ok; after(LOCAL_NETWORK_PERMISSION, ok) }

    fun step(title: String, note: String, permission: String, done: Boolean, ask: () -> Unit) = Step(
        title, note,
        when { done -> "Done"; permission in blocked -> "Settings"; else -> "Allow" },
        done,
        if (done) null else if (permission in blocked) ({ openAppSettings(context) }) else ask,
    )
    val steps = buildList {
        add(step("Your videos", "Lets Video find videos on the phone, SD card and USB stick.", Manifest.permission.READ_MEDIA_VIDEO, videos) { askVideos.launch(Manifest.permission.READ_MEDIA_VIDEO) })
        add(step("Notifications", "For sound-only playback and downloads.", Manifest.permission.POST_NOTIFICATIONS, notes) { askNotes.launch(Manifest.permission.POST_NOTIFICATIONS) })
        if (hasLocalNet) add(step("Devices on this Wi-Fi", "To find your NAS, media servers and TVs.", LOCAL_NETWORK_PERMISSION, localNet) { askLocal.launch(LOCAL_NETWORK_PERMISSION) })
        add(
            if (files) Step("Shares from Files", "Your NAS sign-ins come from the Files app; the Network tab uses them.", "Open", true) {
                runCatching { context.packageManager.getLaunchIntentForPackage(FILES_PACKAGE)?.let(context::startActivity) }
            } else Step("Shares from Files", "Install Files to play from your NAS; Video reads its saved shares.", "Not installed", false, null),
        )
    }
    val allDone = steps.all { it.done }

    fun start() {
        scope.launch {
            SettingsStore.update(context) { it.copy(onboarded = true) }
            VideoIndex.refresh()
            nav.navigate(VideosRoute) { popUpTo(WelcomeRoute) { inclusive = true } }
        }
    }

    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding(bottom = 140.dp)),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(start = 8.dp, bottom = TitleSpace.AFTER),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
            ) {
                Box(Modifier.size(80.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(120.dp))
                    Image(painterResource(R.drawable.ic_launcher_foreground), "Video icon", Modifier.requiredSize(120.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Video", style = MaterialTheme.typography.headlineLarge, color = cs.onSurface)
                    Text("Plays everything on your phone, your NAS and your own stream lists.", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                steps.forEachIndexed { i, s -> StepRow(i + 1, s) }
            }

            Box(Modifier.clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer)) {
                SwitchRow(
                    "Find subtitles online", settings.subtitlesOnline,
                    { v -> scope.launch { SettingsStore.update(context) { it.copy(subtitlesOnline = v) } } },
                    "Asks Podnapisi with the file's name when you search. No account, nothing else sent.",
                )
            }
        }
        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomScrim(Modifier.align(Alignment.BottomCenter), height = 130.dp)
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 34.dp), contentAlignment = Alignment.BottomCenter) {
                PillButton(
                    if (allDone) "Start watching" else "Start, ask me later", { start() },
                    Modifier.widthIn(min = 200.dp).heightIn(min = 60.dp), style = PillStyle.ACCENT, big = true,
                )
            }
        }
    }
}

@Composable
private fun StepRow(n: Int, s: Step) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer)
            .then(if (s.onClick != null) Modifier.clickable(role = Role.Button, onClick = s.onClick) else Modifier)
            .padding(start = 10.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (s.done) cs.primary else cs.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (s.done) Icon(Icons.Rounded.Check, null, tint = cs.onPrimary, modifier = Modifier.size(20.dp))
            else Text(n.toString(), color = cs.onPrimaryContainer, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(s.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
            Text(s.note, fontSize = 13.sp, lineHeight = 17.sp, color = cs.onSurfaceVariant)
        }
        Text(s.action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (s.onClick != null || s.done) cs.primary else cs.onSurfaceVariant)
    }
}
