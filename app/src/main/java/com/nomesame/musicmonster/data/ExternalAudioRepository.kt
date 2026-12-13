package com.nomesame.musicmonster.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Checks access and reads a display name off the UI thread; never imports a file. */
class ExternalAudioRepository(private val resolver: ContentResolver) {
    fun title(uri: Uri): String {
        if (uri.scheme == "file") {
            val file = File(requireNotNull(uri.path)).canonicalFile
            val storage = android.os.Environment.getExternalStorageDirectory().canonicalFile
            require(file.path.startsWith(storage.path + File.separator))
        }
        resolver.openAssetFileDescriptor(uri, "r")?.use { }
            ?: throw java.io.FileNotFoundException()
        val name = if (uri.scheme == "content") runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() else File(requireNotNull(uri.path)).name
        return name?.takeIf { it.isNotBlank() }?.take(512) ?: "Audio"
    }
}
