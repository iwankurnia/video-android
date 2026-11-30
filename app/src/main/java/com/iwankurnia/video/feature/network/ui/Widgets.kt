package com.iwankurnia.video.feature.network.ui

import androidx.compose.foundation.layout.heightIn
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.iwankurnia.video.core.model.PlayItem
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.RoundCheck
import com.iwankurnia.video.core.ui.VideoThumb
import com.iwankurnia.video.core.ui.formatDuration
import kotlin.math.roundToInt

/** The leading round icon of a group row (44 dp, accent container). */
@Composable
fun RowIcon(icon: ImageVector) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(44.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(20.dp))
    }
}

/** The dark rounded duration badge in a thumbnail's corner. */
@Composable
fun BoxScope.DurationBadge(ms: Long) {
    if (ms <= 0) return
    Box(
        Modifier.align(Alignment.BottomEnd).padding(8.dp).heightIn(min = 22.dp).clip(CircleShape).background(Color(0xA8000000)).padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(formatDuration(ms), color = Color.White, fontSize = com.iwankurnia.video.core.ui.badgeTextSize(12f), lineHeight = com.iwankurnia.video.core.ui.badgeTextSize(14f), fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/** The thin bar along a thumbnail's bottom showing where the video was left. */
@Composable
fun BoxScope.ResumeBar(fraction: Float) {
    if (fraction <= 0f) return
    Box(Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = 4.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0x59FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

/**
 * One video row (NAS folder, Downloaded): a 16:9 thumbnail with its length and resume bar, the
 * name on up to two lines and a line of facts, then an optional trailing button.
 */
@Composable
fun VideoRow(
    item: PlayItem,
    meta: String,
    modifier: Modifier = Modifier,
    thumbUri: String? = item.uri,
    durationMs: Long = item.durationMs,
    resume: Float = 0f,
    thumbWidth: Dp = 150.dp,
    selected: Boolean? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
    val rowWidth = maxWidth
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(if (selected == true) cs.primaryContainer else Color.Transparent)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VideoThumb(thumbUri, item.key, Modifier.width(com.iwankurnia.video.core.ui.thumbWidthFor(rowWidth, thumbWidth)).aspectRatio(16f / 9f), shape = RoundedCornerShape(16.dp)) {
                DurationBadge(durationMs)
                ResumeBar(resume)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    item.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (selected == true) cs.onPrimaryContainer else cs.onSurface,
                )
                if (meta.isNotBlank()) {
                    Text(
                        meta, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (selected == true) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    )
                }
            }
        }
        if (selected != null) RoundCheck(selected, Modifier.padding(end = 8.dp)) else trailing?.invoke()
    }
    }
}

/**
 * The per-row download button (44 dp): an arrow; while copying, a ring with a stop square; once
 * on the phone, a tick on the accent container.
 */
@Composable
fun DownloadButton(progress: Float?, name: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val done = progress != null && progress >= 1f
    val busy = progress != null && !done
    val label = when {
        done -> "Downloaded. Remove the download of $name"
        busy -> "Downloading, ${(progress!! * 100).roundToInt()} percent. Stop"
        else -> "Download $name for offline"
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (done) cs.primaryContainer else cs.surfaceContainerHigh,
        contentColor = if (done) cs.onPrimaryContainer else cs.onSurface,
        modifier = Modifier.size(44.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            when {
                done -> Icon(Icons.Rounded.Check, null, Modifier.size(22.dp))
                busy -> {
                    if (progress!! > 0f) {
                        CircularProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxSize().padding(4.dp), color = cs.primary, trackColor = cs.outlineVariant, strokeWidth = 3.dp)
                    } else {
                        CircularProgressIndicator(modifier = Modifier.fillMaxSize().padding(4.dp), color = cs.primary, trackColor = cs.outlineVariant, strokeWidth = 3.dp)
                    }
                    Icon(Icons.Rounded.Stop, null, Modifier.size(16.dp))
                }
                else -> Icon(Icons.Rounded.Download, null, Modifier.size(22.dp))
            }
        }
    }
}

/**
 * Android 17's "Nearby devices" for the home network: whether Video has it, a way to ask, and the
 * app's settings page for when it was refused for good.
 */
class LocalNetworkAccess(val granted: Boolean, val request: () -> Unit, val openSettings: () -> Unit)

private const val API_LOCAL_NETWORK = 37
private const val PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

fun hasLocalNetworkAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT < API_LOCAL_NETWORK ||
        ContextCompat.checkSelfPermission(context, PERMISSION_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberLocalNetworkAccess(onResult: (Boolean) -> Unit = {}): LocalNetworkAccess {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasLocalNetworkAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasLocalNetworkAccess(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        onResult(ok)
    }
    return LocalNetworkAccess(
        granted = granted,
        request = { if (!granted) launcher.launch(PERMISSION_LOCAL_NETWORK) else onResult(true) },
        openSettings = {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        },
    )
}

@Composable
fun AccessCard(access: LocalNetworkAccess) {
    val cs = MaterialTheme.colorScheme
    var asked by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.errorContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Lan, null, tint = cs.onErrorContainer, modifier = Modifier.size(22.dp))
            Text(
                "Video needs \"Nearby devices\" to reach your NAS and media servers on the home network.",
                color = cs.onErrorContainer, fontSize = 14.sp, lineHeight = 20.sp,
            )
        }
        Box(Modifier.fillMaxWidth()) {
            PillButton(
                if (asked) "Open settings" else "Allow", { if (asked) access.openSettings() else { asked = true; access.request() } },
                style = PillStyle.ACCENT, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** A section heading with an optional note on the right ("Your shares" · "from Files"). */
@Composable
fun SectionHeading(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        trailing?.invoke()
    }
}
