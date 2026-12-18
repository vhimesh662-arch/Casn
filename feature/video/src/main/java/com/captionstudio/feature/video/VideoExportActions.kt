package com.captionstudio.feature.video

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shares the finished captioned video file through the app's FileProvider.
 * Returns false when the file is missing or no share target could be opened.
 */
internal fun shareSavedVideo(context: Context, sourceFile: File): Boolean {
    if (!sourceFile.isFile || sourceFile.length() <= 0L) return false
    return runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            sourceFile,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Captioned video", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share captioned video").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }.isSuccess
}

/**
 * Copies the exported captioned video into a document URI picked through the
 * system file picker. Runs on IO so large videos do not block the UI.
 */
internal suspend fun copyVideoToUri(
    context: Context,
    sourceFile: File,
    targetUri: Uri,
): Boolean = withContext(Dispatchers.IO) {
    if (!sourceFile.isFile || sourceFile.length() <= 0L) return@withContext false
    runCatching {
        val stream = context.contentResolver.openOutputStream(targetUri, "w")
            ?: error("Could not open the chosen location.")
        stream.use { output ->
            sourceFile.inputStream().use { input ->
                input.copyTo(output)
            }
        }
        true
    }.getOrDefault(false)
}

/**
 * Saves the exported captioned video to the shared Gallery (Movies/Caption
 * Studio) on Android 10+. Older versions use the system file picker instead.
 */
internal suspend fun saveVideoToGallery(
    context: Context,
    sourceFile: File,
    displayName: String,
): Boolean = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext false
    if (!sourceFile.isFile || sourceFile.length() <= 0L) return@withContext false
    val resolver = context.contentResolver
    val safeName = displayName.substringAfterLast('/').ifBlank { "captioned_video.mp4" }
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Caption Studio")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    var insertedUri: Uri? = null
    try {
        val uri = resolver.insert(collection, values) ?: return@withContext false
        insertedUri = uri
        val stream = resolver.openOutputStream(uri, "w")
            ?: error("Could not open Gallery.")
        stream.use { output ->
            sourceFile.inputStream().use { input ->
                input.copyTo(output)
            }
        }
        val done = ContentValues().apply {
            put(MediaStore.Video.Media.IS_PENDING, 0)
        }
        resolver.update(uri, done, null, null)
        true
    } catch (_: Throwable) {
        insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
        false
    }
}
