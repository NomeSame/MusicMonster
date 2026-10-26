package com.nomesame.musicmonster

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.audio.EqualizerController
import com.nomesame.musicmonster.playback.PlaybackConnection
import com.nomesame.musicmonster.playback.VideoPlaybackConnection
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Silent owned WAVs through the real service/Binder/AudioFX. No microphone or system volume writes. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioEffectVolumeInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private fun <T> main(block: () -> T): T {
        var result: T? = null
        inst.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun await(message: String, check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            if (check()) return
            SystemClock.sleep(25)
        }
        fail(message)
    }
    @Test fun trackChangesKeepTheSameEffectsBandGainsAndUserVolume() {
        assertTrue("Isolated validation package required", ctx.packageName.endsWith(".validation"))
        val audio = ctx.getSystemService(AudioManager::class.java)
        val userVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val effects = EqualizerController()
        val playback = PlaybackConnection(ctx)
        val binding = VideoPlaybackConnection(ctx)
        val file = File.createTempFile("owned-volume-", ".wav", ctx.cacheDir)
        val bytes = ByteBuffer.allocate(44 + 8000 * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(bytes.capacity() - 8).put("WAVEfmt ".toByteArray())
        bytes.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
        bytes.putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes.capacity() - 44)
        file.writeBytes(bytes.array())
        try {
            main {
                androidx.core.content.ContextCompat.startForegroundService(ctx, Intent(ctx, MusicService::class.java))
                binding.connect()
                effects.eqEnabled.value = true
                effects.bassBoostEnabled.value = false
                playback.onAudioSession = effects::setupForSession
                playback.connect({ MusicService.sessionToken })
            }
            await("Service binding") { binding.player.value != null && playback.isReady.value }
            val player = requireNotNull(binding.player.value) as ExoPlayer
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread = threadClass.getDeclaredMethod("currentActivityThread").invoke(null)
            val services = threadClass.getDeclaredField("mServices").apply { isAccessible = true }
            val ready = MusicService::class.java.getDeclaredField("libraryReady").apply { isAccessible = true }
            await("Initial service scan") {
                main { (services.get(thread) as Map<*, *>).values.filterIsInstance<MusicService>()
                    .singleOrNull()?.let(ready::getBoolean) == true }
            }
            main {
                val first = MediaItem.Builder().setMediaId("owned-first").setUri(Uri.fromFile(file)).build()
                player.setMediaItems(listOf(first, first.buildUpon().setMediaId("owned-second").build()))
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.volume = 0.23f
                player.prepare()
            }
            await("Real AudioFX ready") { main { player.playbackState == Player.STATE_READY && effects.equalizer != null } }
            val equalizer = main { requireNotNull(effects.equalizer) }
            val boost = main { effects.bassBoost }
            val sessionId = main { player.audioSessionId }
            main {
                // Non-flat saved gains must survive READY and track changes as well.
                effects.eqBandLevels.indices.forEach { i ->
                    val range = equalizer.bandLevelRange
                    val value = (-300).coerceIn(range[0].toInt(), range[1].toInt())
                    effects.eqBandLevels[i] = value
                    equalizer.setBandLevel(i.toShort(), value.toShort())
                }
                player.play()
            }
            await("Automatic next track") { main { player.currentMediaItemIndex == 1 } }
            main {
                assertEquals(sessionId, player.audioSessionId)
                assertSame("No effect recreation for an unchanged session", equalizer, effects.equalizer)
                assertSame(boost, effects.bassBoost)
                assertEquals(0.23f, player.volume, 0f)
            }
            repeat(4) { index ->
                main { playback.playFromMediaId(if (index % 2 == 0) "owned-first" else "owned-second") }
                val expected = if (index % 2 == 0) 0 else 1
                await("Manual track switch $index") { main { player.currentMediaItemIndex == expected && player.playbackState == Player.STATE_READY } }
                inst.waitForIdleSync()
                main {
                    assertSame(equalizer, effects.equalizer)
                    assertSame(boost, effects.bassBoost)
                    assertTrue(equalizer.enabled)
                    assertTrue(effects.bassBoost?.enabled != true)
                    effects.eqBandLevels.forEachIndexed { i, level ->
                        assertEquals(level, equalizer.getBandLevel(i.toShort()).toInt())
                    }
                    assertEquals(0.23f, player.volume, 0f)
                }
                assertEquals(userVolume, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            }
        } finally {
            main {
                playback.disconnect(); effects.setupForSession(0); binding.disconnect()
                ctx.stopService(Intent(ctx, MusicService::class.java))
            }
            assertTrue(file.delete())
        }
    }
}
