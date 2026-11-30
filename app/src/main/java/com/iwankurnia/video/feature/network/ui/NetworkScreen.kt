package com.iwankurnia.video.feature.network.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.iwankurnia.video.core.data.SettingsStore
import com.iwankurnia.video.core.player.Playback
import com.iwankurnia.video.core.ui.rememberDockPadding
import com.iwankurnia.video.core.ui.Group
import com.iwankurnia.video.core.ui.ListRow
import com.iwankurnia.video.core.ui.MainTab
import com.iwankurnia.video.core.ui.PillButton
import com.iwankurnia.video.core.ui.PillStyle
import com.iwankurnia.video.core.ui.RoundIconButton
import com.iwankurnia.video.core.ui.ScreenTitle
import com.iwankurnia.video.core.ui.TitleSpace
import com.iwankurnia.video.core.ui.VideoDock
import com.iwankurnia.video.core.ui.formatBytes
import com.iwankurnia.video.core.ui.parallaxTitle
import com.iwankurnia.video.feature.network.dlna.ContentDirectory
import com.iwankurnia.video.feature.network.dlna.DlnaServers
import com.iwankurnia.video.feature.network.dlna.MediaServer
import com.iwankurnia.video.feature.network.downloads.VideoDownloads
import com.iwankurnia.video.feature.network.nas.NasProtocol
import com.iwankurnia.video.feature.network.nas.NasShare
import com.iwankurnia.video.feature.network.shares.FilesShares
import com.iwankurnia.video.feature.network.shares.SharesStatus
import com.iwankurnia.video.nav.DownloadsRoute
import com.iwankurnia.video.nav.NetworkFolderRoute
import com.iwankurnia.video.nav.SearchRoute
import com.iwankurnia.video.nav.SettingsRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Online = Color(0xFF46A85E)

/** The Network tab (Network board): your shares from Files, media servers on this Wi-Fi, Downloaded. */
@Composable
fun NetworkScreen(nav: NavController) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val status by FilesShares.status.collectAsState()
    val online by FilesShares.online.collectAsState()
    val servers by DlnaServers.servers.collectAsState()
    val looking by DlnaServers.looking.collectAsState()
    val dlnaMessage by DlnaServers.message.collectAsState()
    val tops by DlnaServers.tops.collectAsState()
    val settings by SettingsStore.flow(context).collectAsState(initial = null)
    val ticks by VideoDownloads.ticks.collectAsState()
    val summary by produceState(0 to 0L, ticks) { value = withContext(Dispatchers.IO) { VideoDownloads.summary() } }
    val discovery = settings?.dlnaDiscovery
    val access = rememberLocalNetworkAccess { ok ->
        if (ok) {
            FilesShares.checkReachable()
            if (discovery == true) DlnaServers.search(context)
        }
    }

    LaunchedEffect(Unit) { FilesShares.refresh(context) }
    // Check again whenever the shares from Files change (they can arrive after the page opens).
    val shareIds = (status as? SharesStatus.Ready)?.shares?.map { it.id }
    LaunchedEffect(shareIds) { if (!shareIds.isNullOrEmpty()) FilesShares.checkReachable() }
    LaunchedEffect(discovery, access.granted) {
        if (discovery == true && access.granted) DlnaServers.search(context)
    }

    val list = rememberLazyListState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = rememberDockPadding()

    Box(Modifier.fillMaxSize().background(cs.surface)) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = top, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "header") {
                Column(Modifier.parallaxTitle(list, "header")) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ScreenTitle(
                            "Network",
                            NetworkText.subtitle(status, servers.size, discovery != false),
                            Modifier.weight(1f),
                            gapBelow = TitleSpace.AFTER + TitleSpace.GAP,
                            guessTop = 0.dp,
                        )
                        RoundIconButton(Icons.Rounded.Search, "Search", { nav.navigate(SearchRoute) })
                        RoundIconButton(Icons.Rounded.Settings, "Settings", { nav.navigate(SettingsRoute) })
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
            if (!access.granted) item(key = "access") { AccessCard(access) }
            item(key = "shares") {
                SharesSection(
                    status = status,
                    online = online,
                    onOpen = { s -> nav.navigate(NetworkFolderRoute("share", s.id, s.rootPath, s.name)) },
                )
            }
            item(key = "wifi") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeading("On this Wi-Fi") {
                        when {
                            discovery != true -> {}
                            looking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(cs.primary))
                                Text("Looking", fontSize = 13.sp, color = cs.onSurfaceVariant)
                            }
                            else -> Text(
                                "Look again",
                                Modifier.clip(CircleShape).clickable { DlnaServers.search(context) }.padding(horizontal = 10.dp, vertical = 8.dp),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.primary,
                            )
                        }
                    }
                    when {
                        discovery == false -> Note("Looking for media servers is off in Settings.")
                        dlnaMessage != null -> Note(dlnaMessage.orEmpty())
                        servers.isEmpty() && !looking && discovery == true -> Note("No media servers answered on this Wi-Fi.")
                    }
                    if (servers.isNotEmpty()) {
                        Group {
                            servers.forEach { s ->
                                item { ServerRow(s, tops[s.udn]) { nav.navigate(NetworkFolderRoute("dlna", s.udn, ContentDirectory.ROOT, s.name)) } }
                            }
                        }
                    }
                    Note("TVs and speakers that can only play show up under Cast in the player.")
                }
            }
            item(key = "downloaded") {
                Group {
                    item {
                        ListRow(
                            "Downloaded",
                            subtitle = "Plays without the network",
                            leading = { RowIcon(Icons.Rounded.Download) },
                            trailing = {
                                if (summary.first > 0) Text("${summary.first} · ${formatBytes(summary.second)}", fontSize = 14.sp, color = cs.onSurfaceVariant)
                            },
                            onClick = { nav.navigate(DownloadsRoute) },
                        )
                    }
                }
            }
        }
        VideoDock(nav, MainTab.NETWORK, Modifier.align(Alignment.BottomCenter))
    }
}

/** Words for the Network page that don't need Compose (tested). */
object NetworkText {
    fun count(n: Int, one: String, many: String): String = if (n == 1) "1 $one" else "$n $many"

    fun subtitle(status: SharesStatus, servers: Int, discovery: Boolean): String {
        val media = count(servers, "media server", "media servers")
        return when (status) {
            is SharesStatus.Ready -> if (discovery) "${count(status.shares.size, "share", "shares")} from Files · $media" else "${count(status.shares.size, "share", "shares")} from Files"
            SharesStatus.Loading -> if (discovery) media else "Asking Files for your shares"
            else -> if (discovery) "$media on this Wi-Fi" else "Media servers and your NAS"
        }
    }

    /** "SMB · 192.168.1.20 · /Video", or "SFTP · not reachable from here". */
    fun shareLine(s: NasShare, reachable: Boolean?): String =
        if (reachable == false) "${s.protocol.label} · not reachable from here" else s.address
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SharesSection(status: SharesStatus, online: Map<String, Boolean>, onOpen: (NasShare) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    fun addShare() {
        if (!FilesShares.openAddLocation(context)) Toast.makeText(context, "Files couldn't open that. Update Files and try again.", Toast.LENGTH_LONG).show()
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading("Your shares") { Text("from Files", fontSize = 13.sp, color = cs.onSurfaceVariant) }
        when (status) {
            SharesStatus.Loading -> Note("Asking Files for your shares")
            SharesStatus.Missing -> FilesCard(
                title = "Your NAS sign-ins live in Files",
                body = "Add a share once in Files and Video can play from it too, with the same sign-in. Media servers on your Wi-Fi below work without Files.",
                button = "Get Files",
                onClick = { FilesShares.getFiles(context) },
            )
            SharesStatus.TooOld -> FilesCard(
                title = "Update Files to use your shares",
                body = "This Files can't share its NAS sign-ins with Video yet. Update Files and your shares show up here. Media servers on your Wi-Fi below work without it.",
                button = "Get Files",
                onClick = { FilesShares.getFiles(context) },
            )
            SharesStatus.Off -> FilesCard(
                title = "Turned off in Files",
                body = "Video's access to your network shares is turned off in Files: Settings → Network and PC. Turn on \"Let Video use your network shares\" and they show up here. Media servers on your Wi-Fi below work without it.",
                button = "Open Files",
                onClick = { FilesShares.openFiles(context) },
            )
            is SharesStatus.Failed -> FilesCard(
                title = "Files didn't answer",
                body = status.message,
                button = "Open Files",
                onClick = { FilesShares.openFiles(context) },
            )
            is SharesStatus.Ready -> {
                if (status.shares.isEmpty()) {
                    Note("No shares in Files yet. Add your NAS there once and it shows up here.")
                } else {
                    Group {
                        status.shares.forEach { s ->
                            item { ShareRow(s, online[s.id]) { onOpen(s) } }
                        }
                    }
                }
                PillButton("Add a share in Files", ::addShare, icon = Icons.Rounded.Add)
            }
        }
    }
}

@Composable
private fun FilesCard(title: String, body: String, button: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(Icons.Rounded.Folder, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(24.dp))
        }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
        Text(body, fontSize = 14.sp, lineHeight = 20.sp, color = cs.onSurfaceVariant)
        PillButton(button, onClick, style = PillStyle.ACCENT)
    }
}

private fun protocolIcon(p: NasProtocol): ImageVector = when (p) {
    NasProtocol.SMB -> Icons.Rounded.Dns
    NasProtocol.WEBDAV -> Icons.Rounded.Cloud
    NasProtocol.SFTP -> Icons.Rounded.Computer
}

@Composable
private fun ShareRow(share: NasShare, reachable: Boolean?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val off = reachable == false
    ListRow(
        share.name,
        modifier = if (off) Modifier.alpha(0.7f) else Modifier,
        subtitle = NetworkText.shareLine(share, reachable),
        leading = { RowIcon(protocolIcon(share.protocol)) },
        trailing = {
            // Green once the quick check reached it; an outlined grey dot until then or when it didn't.
            if (reachable == true) Box(Modifier.size(10.dp).clip(CircleShape).background(Online).semantics { contentDescription = "Online" })
            else Box(Modifier.size(10.dp).border(2.dp, cs.outline, CircleShape).semantics { contentDescription = if (reachable == false) "Offline" else "Checking" })
        },
        // A share that can't be reached still opens: the folder page says what went wrong.
        onClick = onClick,
    )
}

@Composable
private fun ServerRow(server: MediaServer, tops: String?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    ListRow(
        server.name,
        subtitle = server.kindLabel,
        leading = { RowIcon(Icons.Rounded.Sensors) },
        trailing = { if (!tops.isNullOrBlank()) Text(tops, fontSize = 14.sp, color = cs.onSurfaceVariant, maxLines = 1) },
        onClick = onClick,
    )
}
