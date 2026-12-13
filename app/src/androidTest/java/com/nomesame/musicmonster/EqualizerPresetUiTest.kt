package com.nomesame.musicmonster

import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.audio.EqualizerController
import com.nomesame.musicmonster.model.AppLanguage
import com.nomesame.musicmonster.ui.components.AppLanguageContent
import com.nomesame.musicmonster.ui.screens.EqualizerPanel
import com.nomesame.musicmonster.ui.theme.MyApplicationTheme
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.*
import org.junit.Assert.*

/** Actual UI and AudioFX, with silent owned audio; no system volume write or microphone. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class EqualizerPresetUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private lateinit var host: ComponentActivity
    private lateinit var player: ExoPlayer
    private lateinit var file: File
    private lateinit var controller: EqualizerController
    private lateinit var observed: ObservedEqualizer

    private class ObservedEqualizer(sessionId: Int) : Equalizer(0, sessionId) {
        var bandWrites = 0
        var propertyWrites = 0
        var vendorPresets = 0
        var enableWrites = 0
        override fun setBandLevel(band: Short, level: Short) { bandWrites++; super.setBandLevel(band, level) }
        override fun setProperties(settings: Settings) { propertyWrites++; super.setProperties(settings) }
        override fun usePreset(preset: Short) { vendorPresets++; super.usePreset(preset) }
        override fun setEnabled(enabled: Boolean): Int { enableWrites++; return super.setEnabled(enabled) }
    }
    private fun <T> main(block: () -> T): T {
        var result: T? = null
        inst.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(25)
        }
        fail("Owned audio fixture did not become ready")
    }
    private fun showPanel() = main {
        host.setContent {
            AppLanguageContent(AppLanguage.ENGLISH) {
                MyApplicationTheme(accent = Color.Yellow) {
                    EqualizerPanel(controller.audioSessionId.value, Color.White, Color.Gray, Color.Yellow,
                        controller.equalizer, controller.bassBoost, controller.eqEnabled.value,
                        { controller.setEqualizerEnabled(it) }, controller.eqBandLevels, controller.eqBandHz,
                        controller.bassBoostEnabled.value, { controller.setBassBoostEnabled(it) },
                        controller.bassBoostStrength.value, { controller.setBassBoostStrength(it) },
                        controller.eqPresetLabel.value, { controller.selectPreset(it) },
                        { index, level -> controller.setBandLevel(index, level) })
                }
            }
        }
    }
    @Before fun setup() {
        assertTrue("Separate validation package required", ctx.packageName.endsWith(".validation"))
        file = File.createTempFile("owned-preset-", ".wav", ctx.cacheDir)
        val wave = ByteBuffer.allocate(44 + 8000 * 2 * 30).order(ByteOrder.LITTLE_ENDIAN)
        wave.put("RIFF".toByteArray()).putInt(wave.capacity() - 8).put("WAVEfmt ".toByteArray())
        wave.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
        wave.putShort(2).putShort(16).put("data".toByteArray()).putInt(wave.capacity() - 44)
        file.writeBytes(wave.array())
        main {
            player = ExoPlayer.Builder(ctx).build()
            player.volume = 0.23f
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            player.prepare(); player.play()
        }
        await { main { player.playbackState == Player.STATE_READY && player.audioSessionId > 0 } }
        main {
            controller = EqualizerController(createEqualizer = { id -> ObservedEqualizer(id).also { observed = it } })
            controller.setupForSession(player.audioSessionId)
            assertSame(observed, controller.equalizer)
        }
        host = launchComposeHost()
    }
    @After fun cleanup() {
        main {
            if (::host.isInitialized) host.finish()
            if (::controller.isInitialized) controller.setupForSession(0)
            if (::player.isInitialized) player.release()
        }
        if (::file.isInitialized) assertTrue(file.delete())
    }
    @Test fun presetClicksWriteOneCurveAndReenteringThePanelDoesNotTouchTheEffect() {
        val volume = ctx.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)
        val bandWrites = main { observed.bandWrites }
        val enabledWrites = main { observed.enableWrites }
        showPanel(); compose.waitForIdle()
        main { assertEquals(bandWrites, observed.bandWrites); assertEquals(0, observed.propertyWrites) }
        listOf("Metal", "Rock", "Classic", "Flat", "Pop").forEachIndexed { index, name ->
            compose.onNodeWithText(name, substring = false).performClick()
            compose.runOnIdle {
                assertEquals(name, controller.eqPresetLabel.value)
                assertEquals(index + 1, observed.propertyWrites)
                assertEquals(0, observed.vendorPresets)
                assertEquals(bandWrites, observed.bandWrites)
                assertEquals(enabledWrites, observed.enableWrites)
                assertSame(observed, controller.equalizer)
                controller.eqBandLevels.forEachIndexed { band, level ->
                    assertEquals(level, observed.getBandLevel(band.toShort()).toInt())
                }
                assertEquals(0.23f, player.volume, 0f)
            }
            assertEquals(volume, ctx.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC))
        }
        compose.onNodeWithText("Pop", substring = false).performClick()
        showPanel(); compose.waitForIdle()
        main { assertEquals(5, observed.propertyWrites); assertEquals(bandWrites, observed.bandWrites) }
    }
}
