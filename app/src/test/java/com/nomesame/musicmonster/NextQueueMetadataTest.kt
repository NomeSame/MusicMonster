package com.nomesame.musicmonster

import android.media.session.MediaSession
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowMediaSession

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], shadows = [PublishedQueueExtras::class])
class NextQueueMetadataTest {
    private fun field(service: MusicService, name: String) = MusicService::class.java.getDeclaredField(name)
        .apply { isAccessible = true }
    private fun withQueue(test: (MusicService, ExoPlayer) -> Unit) {
        val lifecycle = Robolectric.buildService(MusicService::class.java).create()
        val service = lifecycle.get()
        try {
            (field(service, "loadExecutor").get(service) as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            val player = field(service, "player").get(service) as ExoPlayer
            field(service, "titles").set(service, listOf("B first", "A", "B repeated"))
            player.setMediaItems(listOf("b", "a", "b").map {
                MediaItem.Builder().setMediaId(it).setUri("file:///owned-$it.wav").build()
            }, 0, 0)
            test(service, player)
        } finally { lifecycle.destroy() }
    }
    private fun publish(service: MusicService) {
        MusicService::class.java.getDeclaredMethod("updateSessionExtras").apply { isAccessible = true }.invoke(service)
    }
    @Test fun nextCaptionUsesTheActivePlaylistOccurrence() = withQueue { service, player ->
        publish(service)
        assertEquals("A", PublishedQueueExtras.latest?.getString("next_song_title"))
        player.seekTo(1, 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("B repeated", PublishedQueueExtras.latest?.getString("next_song_title"))
    }
    @Test fun shuffleAndAnEmptyQueuePublishTheRealNextItemOrNoCaption() = withQueue { service, player ->
        player.shuffleModeEnabled = true
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("B first", "A", "B repeated")[player.nextMediaItemIndex],
            PublishedQueueExtras.latest?.getString("next_song_title"))
        player.clearMediaItems()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(PublishedQueueExtras.latest?.getString("next_song_title"))
    }
}

@Implements(MediaSession::class)
class PublishedQueueExtras : ShadowMediaSession() {
    @Implementation fun setExtras(extras: Bundle?) { latest = extras?.let(::Bundle) }
    companion object { var latest: Bundle? = null }
}
