package com.iwankurnia.video.feature.library

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks Android to let Video change videos it did not make (Gallery's MediaRequester, for videos):
 * Move to Trash and Rename. With "Manage media" granted in system settings Android approves
 * without asking.
 */
class MediaConsent internal constructor(
    private val resolver: ContentResolver,
    private val launch: (IntentSenderRequest) -> Unit,
) {
    internal var pending: CompletableDeferred<Boolean>? = null

    private suspend fun run(pi: PendingIntent): Boolean {
        val done = CompletableDeferred<Boolean>()
        pending?.cancel()
        pending = done
        launch(IntentSenderRequest.Builder(pi.intentSender).build())
        return done.await()
    }

    /** One system request per 500 uris: a single request for thousands is too big for Android. */
    private suspend fun request(uris: List<Uri>, create: (List<Uri>) -> PendingIntent): Boolean {
        if (uris.isEmpty()) return false
        for (batch in uris.chunked(500)) {
            val pi = runCatching { create(batch) }.getOrNull() ?: return false
            if (!run(pi)) return false
        }
        return true
    }

    /** Moves to the system trash: kept 30 days, seen by Gallery and Files too. */
    suspend fun trash(uris: List<Uri>): Boolean = request(uris) { MediaStore.createTrashRequest(resolver, it, true) }

    /** Renames one video after the user allowed the change. False when refused or failed. */
    suspend fun rename(uri: Uri, newName: String): Boolean {
        if (!request(listOf(uri)) { MediaStore.createWriteRequest(resolver, it) }) return false
        return withContext(Dispatchers.IO) {
            runCatching {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null) > 0
            }.getOrDefault(false)
        }.also { VideoIndex.refresh() }
    }
}

@Composable
fun rememberMediaConsent(): MediaConsent {
    val resolver = LocalContext.current.contentResolver
    var holder: MediaConsent? = null
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        holder?.pending?.complete(result.resultCode == Activity.RESULT_OK)
        holder?.pending = null
    }
    return remember(resolver) { MediaConsent(resolver) { launcher.launch(it) } }.also { holder = it }
}

/** Shares phone videos with another app (one or many). */
fun shareVideos(context: Context, uris: List<Uri>, mime: String = "video/*") {
    if (uris.isEmpty()) return
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = mime
    send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
