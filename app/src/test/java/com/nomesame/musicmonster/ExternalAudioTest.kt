package com.nomesame.musicmonster

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.ExternalAudioRepository
import com.nomesame.musicmonster.playback.ExternalAudioRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class ExternalAudioTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun view(uri: String = "content://files/track", type: String = "audio/mpeg") =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), type)

    @Test fun localAudioOnlyAndExactReadGrant() {
        listOf("audio/mpeg", "audio/flac", "application/ogg", "application/x-ogg").forEach {
            assertNotNull(ExternalAudioRequest.uri(view(type = it)))
        }
        assertNotNull(ExternalAudioRequest.uri(view("file:///storage/emulated/0/song.mp3")))
        listOf("https://example.com/song.mp3", "javascript:alert(1)", "content:///empty", "file://remote/song.mp3").forEach {
            assertNull(ExternalAudioRequest.uri(view(it)))
        }
        assertNull(ExternalAudioRequest.uri(view(type = "text/plain")))
        assertNull(ExternalAudioRequest.uri(view().setAction(Intent.ACTION_SEND)))
        assertNull(ExternalAudioRequest.uri(Intent(Intent.ACTION_VIEW)))
        val uri = Uri.parse("content://files/opaque")
        val command = ExternalAudioRequest.command(app, uri, "Grüße 🎶.mp3")
        assertEquals(uri, command.data)
        assertEquals(uri, command.clipData!!.getItemAt(0).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, command.flags)
        assertEquals(app.packageName, command.component!!.packageName)
    }

    @Test fun systemResolvesAudioButNotWebsitesOrArbitraryDocuments() {
        listOf("audio/mpeg", "audio/mp4", "audio/flac", "audio/wav", "application/ogg").forEach { type ->
            val matches = app.packageManager.queryIntentActivities(view(type = type), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            assertTrue(type, matches.any { it.activityInfo.name == MainActivity::class.java.name })
        }
        listOf(view(type = "text/plain"), view("https://example.com/music", "audio/mpeg")).forEach {
            assertFalse(app.packageManager.queryIntentActivities(it, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                .any { match -> match.activityInfo.name == MainActivity::class.java.name })
        }
    }

    @Test fun privateFilePathsCannotBeOpenedThroughTheExportedEntry() {
        try {
            ExternalAudioRepository(app.contentResolver).title(Uri.parse("file:///data/data/${app.packageName}/shared_prefs/music_prefs.xml"))
            fail("Private paths must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun externalPlaybackSurvivesLateScanAndDoesNotReplaceNormalResumeState() {
        val prefs = app.getSharedPreferences("music_prefs", 0)
        prefs.edit().putString(MusicService.PREF_LAST_SONG_ID, "normal")
            .putLong(MusicService.PREF_LAST_POSITION, 42000).commit()
        val lifecycle = Robolectric.buildService(MusicService::class.java).create()
        val service = lifecycle.get()
        try {
            (field(service, "loadExecutor") as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            service.onStartCommand(ExternalAudioRequest.command(app, Uri.parse("content://files/song"), "Outside.wav"), 0, 1)
            val player = field(service, "player") as ExoPlayer
            val apply = MusicService::class.java.getDeclaredMethod("applyLibrary", Triple::class.java,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            val normal = MediaItem.Builder().setMediaId("normal").setUri("file:///normal.wav").build()
            apply.invoke(service, Triple(listOf(normal), listOf("Normal"), emptyMap<String, Long>()), true, false)
            assertEquals("content://files/song", player.currentMediaItem!!.mediaId)
            assertTrue(player.playWhenReady)
            assertEquals(listOf("Outside.wav"), field(service, "titles"))
            service.onStartCommand(ExternalAudioRequest.command(app, Uri.parse("content://files/second"), "Second.wav"), 0, 2)
            assertEquals("content://files/second", player.currentMediaItem!!.mediaId)
            assertEquals(1, player.mediaItemCount)
            assertEquals("normal", prefs.getString(MusicService.PREF_LAST_SONG_ID, null))
            assertEquals(42000L, prefs.getLong(MusicService.PREF_LAST_POSITION, 0))
        } finally { lifecycle.destroy() }
        assertEquals("normal", prefs.getString(MusicService.PREF_LAST_SONG_ID, null))
    }

    private fun field(service: MusicService, name: String): Any? =
        MusicService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)
}
