package com.nomesame.musicmonster.playback

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/** Transient single-file queue; its temporary URI must never become a resume checkpoint. */
@UnstableApi
class ExternalAudioPlayback {
    var active = false
        private set

    fun open(intent: Intent, player: Player, setTitles: (List<String>) -> Unit): Boolean {
        val uri = intent.data ?: return false
        if (uri.scheme !in setOf("content", "file")) return false
        val title = intent.getStringExtra(ExternalAudioRequest.TITLE) ?: return false
        active = true
        setTitles(listOf(title))
        player.setMediaItem(MediaItem.Builder().setMediaId(uri.toString()).setUri(uri).build())
        player.prepare()
        player.play()
        return true
    }

    fun leave() { active = false }
}
