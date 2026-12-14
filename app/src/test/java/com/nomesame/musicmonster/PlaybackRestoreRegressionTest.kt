package com.nomesame.musicmonster

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.SongReferenceRepository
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
    @Test fun libraryExclusionsFilterBothOrdersAndCanBeUndoneWithoutResettingTheCurrentSong() {
        withReadyService { service, player ->
            val prefs = service.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)
            val exclusions = SongReferenceRepository(prefs)
            exclusions.toggleLibraryExclusion("b")
            reload(service, listOf("a", "b", "c", "d"))
            player.seekTo(0, 420L)
            assertEquals(listOf("a", "c", "d"), queueIds(player))
            assertEquals("c", player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
            player.shuffleModeEnabled = true
            assertTrue(player.getMediaItemAt(player.nextMediaItemIndex).mediaId in setOf("c", "d"))
            val timeline = player.currentTimeline
            val first = timeline.getFirstWindowIndex(true)
            val second = timeline.getNextWindowIndex(first, Player.REPEAT_MODE_OFF, true)
            val third = timeline.getNextWindowIndex(second, Player.REPEAT_MODE_OFF, true)
            assertEquals(setOf("a", "c", "d"), listOf(first, second, third).map { player.getMediaItemAt(it).mediaId }.toSet())
            player.shuffleModeEnabled = false

            exclusions.toggleLibraryExclusion("b")
            sendExclusion(service, "b")
            assertEquals(listOf("a", "b", "c", "d"), queueIds(player))
            assertEquals("a", player.currentMediaItem?.mediaId)
            assertEquals(420L, player.currentPosition)

            player.play()
            exclusions.toggleLibraryExclusion("a")
            sendExclusion(service, "a")
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
            for (id in listOf("b", "c", "d")) {
                exclusions.toggleLibraryExclusion(id)
                sendExclusion(service, id)
            }
            assertTrue(queueIds(player).isEmpty())
            assertFalse(player.playWhenReady)
            assertEquals(setOf("a", "b", "c", "d"), SongReferenceRepository(prefs).libraryExclusions())
        }
    }

    @Test fun namedPlaylistCanPlayExcludedSongsAndLibraryTapRestoresFilteredQueue() {
        withReadyService { service, player ->
            val prefs = service.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)
            val exclusions = SongReferenceRepository(prefs)
            exclusions.toggleLibraryExclusion("b")
            reload(service, listOf("a", "b", "c"))
            service.onStartCommand(Intent(MusicService.ACTION_PLAY_PLAYLIST)
                .putStringArrayListExtra(MusicService.EXTRA_PLAYLIST_IDS, arrayListOf("b", "c"))
                .putExtra(MusicService.EXTRA_PLAYLIST_START_ID, "b"), 0, 1)
            assertEquals("b", player.currentMediaItem?.mediaId)

            exclusions.toggleLibraryExclusion("c")
            sendExclusion(service, "c")
            assertEquals(listOf("b", "c"), queueIds(player))
            playLibrarySong(service, "a")
            assertEquals(listOf("a"), queueIds(player))
            playLibrarySong(service, "b")
            assertEquals("a", player.currentMediaItem?.mediaId)
        }
    }

    @Test fun renamingAnExcludedSongKeepsItsMarkUnderTheNewId() {
        withReadyService { service, player ->
            val store = SongReferenceRepository(service.getSharedPreferences("music_prefs", Context.MODE_PRIVATE))
            reload(service, listOf("old", "next"))
            store.toggleLibraryExclusion("old")
            assertTrue(store.remap("old", "renamed"))
            service.onStartCommand(Intent(MusicService.ACTION_RENAME_SONG)
                .putExtra("rename_old_id", "old").putExtra("rename_new_id", "renamed")
                .putExtra("rename_uri", "file:///renamed.wav").putExtra("rename_title", "Renamed"), 0, 1)
            assertEquals(setOf("renamed"), store.libraryExclusions())
            assertEquals(listOf("next"), queueIds(player))
            store.toggleLibraryExclusion("renamed")
            sendExclusion(service, "renamed")
            assertEquals(listOf("renamed", "next"), queueIds(player))
        }
    }

    private fun queueIds(player: ExoPlayer): List<String> =
        (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }

    private fun playLibrarySong(service: MusicService, id: String) {
        MusicService::class.java.getDeclaredMethod("startPlayback", String::class.java)
            .apply { isAccessible = true }.invoke(service, id)
    }

    private fun sendExclusion(service: MusicService, id: String) {
        service.onStartCommand(Intent(MusicService.ACTION_UPDATE_LIBRARY_EXCLUSION)
            .putExtra(MusicService.EXTRA_LIBRARY_SONG_ID, id), 0, 1)
    }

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
