package com.nomesame.musicmonster

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class PlaybackRestoreRegressionTest {
    @Test fun reloadingWithoutTheCurrentSongStartsItsReplacementAtZero() {
        withReadyService { service, player ->
            player.setMediaItem(MediaItem.Builder().setMediaId("deleted").setUri("file:///deleted.wav").build())
            player.seekTo(42000)
            reload(service, listOf("replacement"))
            assertEquals("replacement", player.currentMediaItem!!.mediaId)
            assertEquals(0L, player.currentPosition)
        }
    }

    @Test fun lateLibraryPermissionRestoresSavedShuffleAlongWithPosition() {
        withReadyService { service, player ->
            service.getSharedPreferences("music_prefs", Context.MODE_PRIVATE).edit()
                .putString(MusicService.PREF_LAST_SONG_ID, "second")
                .putLong(MusicService.PREF_LAST_POSITION, 42000)
                .putBoolean(MusicService.PREF_SHUFFLE_ENABLED, true).commit()
            assertNull(player.currentMediaItem)
            reload(service, listOf("first", "second"))
            assertEquals("second", player.currentMediaItem!!.mediaId)
            assertEquals(42000L, player.currentPosition)
            assertTrue(player.shuffleModeEnabled)
            assertFalse(player.playWhenReady)
        }
    }

    private fun reload(service: MusicService, ids: List<String>) {
        val items = ids.map { MediaItem.Builder().setMediaId(it).setUri("file:///$it.wav").build() }
        MusicService::class.java.getDeclaredMethod("applyLibrary", Triple::class.java,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(service, Triple(items, ids, emptyMap<String, Long>()), false, false)
    }

    private fun withReadyService(block: (MusicService, ExoPlayer) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("music_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val lifecycle = Robolectric.buildService(MusicService::class.java).create()
        try {
            val service = lifecycle.get()
            (field(service, "loadExecutor") as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            block(service, field(service, "player") as ExoPlayer)
        } finally { lifecycle.destroy() }
    }

    @Test fun startupKeepsSavedSongPositionAndShuffleBeforePlayerCallbacksRun() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)
        val lifecycle = Robolectric.buildService(MusicService::class.java).create()
        val service = lifecycle.get()
        try {
            val scanner = field(service, "loadExecutor") as ExecutorService
            scanner.submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            prefs.edit().putString(MusicService.PREF_LAST_SONG_ID, "second")
                .putLong(MusicService.PREF_LAST_POSITION, 42000)
                .putBoolean(MusicService.PREF_SHUFFLE_ENABLED, true).commit()
            val items = listOf("first", "second").map {
                MediaItem.Builder().setMediaId(it).setUri("file:///restore-fixture-$it.wav").build()
            }
            MusicService::class.java.getDeclaredMethod("applyLibrary", Triple::class.java,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(service, Triple(items, listOf("First", "Second"), emptyMap<String, Long>()), true, false)
            val player = field(service, "player") as ExoPlayer
            assertEquals("second", player.currentMediaItem!!.mediaId)
            assertEquals(42000L, player.currentPosition)
            assertTrue(player.shuffleModeEnabled)
            assertFalse(player.playWhenReady)
        } finally { lifecycle.destroy() }
    }

    @Test fun emptyStartupAndEarlyServiceDestructionMustNotEraseSavedSession() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString(MusicService.PREF_LAST_SONG_ID, "saved")
            .putLong(MusicService.PREF_LAST_POSITION, 123456).commit()
        val lifecycle = Robolectric.buildService(MusicService::class.java).create()
        lifecycle.destroy()
        assertEquals("saved", prefs.getString(MusicService.PREF_LAST_SONG_ID, null))
        assertEquals(123456L, prefs.getLong(MusicService.PREF_LAST_POSITION, 0))
    }

    private fun field(service: MusicService, name: String): Any? =
        MusicService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)
}
