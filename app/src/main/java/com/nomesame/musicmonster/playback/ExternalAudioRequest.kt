package com.nomesame.musicmonster.playback

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.nomesame.musicmonster.MusicService

/** Only local audio VIEW requests cross the exported Activity boundary. */
object ExternalAudioRequest {
    const val ACTION = "com.nomesame.musicmonster.action.OPEN_AUDIO"
    const val TITLE = "external_audio_title"

    fun uri(intent: Intent): Uri? {
        if (intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        if (uri.scheme !in setOf("content", "file")) return null
        if (uri.scheme == "content" && uri.authority.isNullOrBlank()) return null
        if (uri.scheme == "file" && (uri.path.isNullOrBlank() || !uri.authority.isNullOrEmpty())) return null
        val type = intent.type?.lowercase(java.util.Locale.ROOT)?.substringBefore(';')
        if (type != null && !type.startsWith("audio/") && type !in setOf("application/ogg", "application/x-ogg")) return null
        return uri
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun command(context: Context, uri: Uri, title: String) =
        Intent(context, MusicService::class.java).setAction(ACTION).setData(uri).apply {
            putExtra(TITLE, title)
            clipData = ClipData.newRawUri("Audio", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}
