package com.nomesame.musicmonster

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import com.nomesame.musicmonster.playback.VideoPlaybackConnection
import org.junit.Assert.*
import org.junit.Test

/** Actual launcher -> library -> video -> Android PiP, always using an owned silent fixture. */
class VideoPipInstrumentedTest {
    private var details: () -> String = { "" }
    private fun nodes(node: android.view.accessibility.AccessibilityNodeInfo?) = freshAccessibilityNodes(node)
    private fun visibleNodes() = nodes(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow)
        .filter { it.isVisibleToUser }
    private fun hasText(node: android.view.accessibility.AccessibilityNodeInfo, text: String) =
        node.text?.toString()?.contains(text) == true || node.contentDescription?.toString() == text
    private fun clickText(text: String) {
        var found: android.view.accessibility.AccessibilityNodeInfo? = null
        try { await { found = visibleNodes().firstOrNull { hasText(it, text) }; found != null } }
        catch (error: AssertionError) {
            val inst = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val screenshot = requireNotNull(inst.uiAutomation.takeScreenshot())
            try { java.io.File(inst.targetContext.cacheDir, "pip-native-diagnostic.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            } } finally { screenshot.recycle() }
            throw AssertionError("Native control not found: $text; visible=" + visibleNodes().map { "${it.text}/${it.contentDescription}" }, error)
        }
        var target = requireNotNull(found)
        while (!target.isClickable && target.parent != null) target = target.parent
        assertTrue("Clickable native accessibility control required: $text", target.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun showPipMenu(context: android.content.Context) {
        val inst = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val screen = requireNotNull(inst.uiAutomation.takeScreenshot())
        val screenWidth = screen.width
        val screenHeight = screen.height
        screen.recycle()
        var bounds = android.graphics.Rect()
        var changedAt = SystemClock.uptimeMillis()
        await {
            val current = android.graphics.Rect()
            val candidates = inst.uiAutomation.windows.filter {
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.root?.packageName?.toString() == context.packageName
            }.map { window -> android.graphics.Rect().also(window::getBoundsInScreen) }
            // The underlying MainActivity belongs to the same package. Never tap its
            // full-size window while PiP entry is still publishing accessibility bounds.
            candidates.filter { !it.isEmpty && it.width() < screenWidth && it.height() < screenHeight }
                .minByOrNull { it.width().toLong() * it.height() }?.let { current.set(it) }
            if (current != bounds) { bounds = current; changedAt = SystemClock.uptimeMillis() }
            !current.isEmpty && SystemClock.uptimeMillis() - changedAt >= 1000
        }
        inst.uiAutomation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").use {
            java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
        }
    }
    private fun maximizeThroughSystemMenu(context: android.content.Context) {
        val inst = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        showPipMenu(context)
        var expand: android.view.accessibility.AccessibilityNodeInfo? = null
        await {
            expand = inst.uiAutomation.windows.flatMap { nodes(it.root) }.firstOrNull {
                it.packageName?.toString() == "com.android.systemui" && it.isVisibleToUser &&
                    (it.viewIdResourceName?.substringAfterLast('/') in setOf("expand", "expand_button", "fullscreen") ||
                        it.contentDescription?.toString()?.lowercase() in setOf("full screen", "fullscreen", "vollbild"))
            }
            expand != null
        }
        assertTrue(requireNotNull(expand).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun await(condition: () -> Boolean) {
        // Real activity/system-window test: use the production frame clock. A Compose
        // test frame clock can re-enter API24 measure/layout during PiP transitions.
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        run {
            val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val windows = instrumentation.uiAutomation.windows.joinToString { window ->
                val bounds = android.graphics.Rect()
                window.getBoundsInScreen(bounds)
                "type=${window.type}, package=${window.root?.packageName}, bounds=$bounds"
            }
            throw AssertionError("PiP condition timed out: ${details()}; windows=$windows")
        }
    }
    @Test fun buttonAndHomeUsePipAndMaximizeKeepsTheSamePlayerWhileClosingPauses() {
        PlayerLaunchFixture().use { fixture ->
            val inst = fixture.inst
            // Fixture UI is explicitly English; targetContext resources can retain a different
            // configuration after a prior localization test in the same process.
            val display = fixture.context.createConfigurationContext(android.content.res.Configuration(fixture.context.resources.configuration)
                .apply { setLocale(java.util.Locale.ENGLISH) })
            val accessibilityFlags = inst.uiAutomation.serviceInfo.flags
            inst.uiAutomation.serviceInfo = inst.uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            fun <T> main(block: () -> T): T {
                var value: T? = null
                inst.runOnMainSync { value = block() }
                @Suppress("UNCHECKED_CAST") return value as T
            }
            fixture.context.stopService(Intent(fixture.context, MusicService::class.java))
            await { MusicService.sessionToken == null }
            val host = fixture.launch()
            await { visibleNodes().any { hasText(it, fixture.name) } }
            val model = main { ViewModelProvider(host)[MainViewModel::class.java] }
            val song = model.songs.value.single { it.title == fixture.name }
            await { visibleNodes().any { hasText(it, "0:08") } }
            val connection = VideoPlaybackConnection(fixture.context)
            main { connection.connect() }
            await { connection.player.value != null }
            val player = requireNotNull(connection.player.value)
            // The independently scanned UI can already show the owned file while the
            // service is still restoring its initial queue. PiP is not a startup-scan test.
            val threadType = Class.forName("android.app.ActivityThread")
            val thread = threadType.getDeclaredMethod("currentActivityThread").invoke(null)
            val services = threadType.getDeclaredField("mServices").apply { isAccessible = true }
            val service = main { (services.get(thread) as Map<*, *>).values.filterIsInstance<MusicService>().single() }
            val ready = MusicService::class.java.getDeclaredField("libraryReady").apply { isAccessible = true }
            await { main { ready.getBoolean(service) && model.playbackConnection.isReady.value } }
            val uiController = com.nomesame.musicmonster.playback.PlaybackConnection::class.java
                .getDeclaredField("mediaController").apply { isAccessible = true }
            await { main {
                (uiController.get(model.playbackConnection) as? android.support.v4.media.session.MediaControllerCompat)?.isSessionReady == true
            } }
            details = { main { "native=${player.currentMediaItem?.mediaId}/${player.isPlaying}, " +
                "ui=${model.playbackConnection.nowPlayingId.value}/${model.playbackConnection.isPlaying.value}, " +
                "controllerReady=${(uiController.get(model.playbackConnection) as? android.support.v4.media.session.MediaControllerCompat)?.isSessionReady}" } }
            val oldVolume = main { player.volume }
            val oldRepeat = main { player.repeatMode }
            val opaque = java.io.File.createTempFile("owned-opaque-video-", ".bin", fixture.context.cacheDir)
            inst.context.assets.open("owned-video.mp4").use { input -> opaque.outputStream().use(input::copyTo) }
            var video: VideoActivity? = null
            try {
                main { player.volume = 0f; player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE }
                clickText(fixture.name)
                // Video size is reported once a surface is attached; the library starts audio first.
                await { main { player.isPlaying && player.currentMediaItem?.mediaId == song.id } }
                clickText(display.getString(R.string.video_show))
                video = awaitResumedTestActivity(VideoActivity::class.java)
                details = { main {
                    val activity = requireNotNull(video)
                    fun views(v: android.view.View): List<android.view.View> = listOf(v) +
                        if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) }
                        else emptyList()
                    val view = views(activity.window.decorView).filterIsInstance<androidx.media3.ui.PlayerView>().singleOrNull()
                    val observed = VideoActivity::class.java.getDeclaredField("observed").apply { isAccessible = true }.get(activity)
                    "state=${activity.lifecycle.currentState}, finishing=${activity.isFinishing}, " +
                        "focus=${activity.hasWindowFocus()}, playing=${player.isPlaying}, state=${player.playbackState}, " +
                        "tracks=${player.currentTracks.groups.map { it.type }}, size=${player.videoSize.width}x${player.videoSize.height}, " +
                        "binderSame=${observed === player}, viewSame=${view?.player === player}, view=${view?.width}x${view?.height}"
                } }
                await { main { player.videoSize.height == 240 } }
                // Document-provider IDs can be opaque. A new video without a .mp4 URI suffix
                // must keep the video UI open; file extensions cannot classify player tracks.
                main {
                    player.setMediaItem(androidx.media3.common.MediaItem.Builder().setMediaId(song.id)
                        .setUri(android.net.Uri.fromFile(opaque)).build())
                    player.prepare()
                    player.play()
                }
                await { main { player.isPlaying && player.videoSize.height == 240 } }
                assertFalse(main { requireNotNull(video).isFinishing })
                await { visibleNodes().any { hasText(it, display.getString(R.string.video_close)) } }
                val supported = Build.VERSION.SDK_INT >= 26 && fixture.context.packageManager
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
                if (supported) {
                    clickText(display.getString(R.string.video_shrink))
                    await { main { requireNotNull(video).isInPictureInPictureMode } }
                    assertTrue(main { player.isPlaying })
                    // The same immutable PendingIntent installed in Android's native PiP action.
                    val toggle = PendingIntent.getBroadcast(fixture.context, 0,
                        Intent(fixture.context.packageName + ".VIDEO_PIP_TOGGLE").setPackage(fixture.context.packageName),
                        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                    assertNotNull(toggle)
                    toggle.send()
                    await { main { !player.playWhenReady } }
                    toggle.send()
                    await { main { player.isPlaying } }
                    maximizeThroughSystemMenu(fixture.context)
                    assertSame(video, awaitResumedTestActivity(VideoActivity::class.java))
                    await { main { !requireNotNull(video).isInPictureInPictureMode } }
                    assertEquals(song.id, main { player.currentMediaItem?.mediaId })
                    assertSame(player, connection.player.value)
                } else {
                    assertFalse(visibleNodes().any { hasText(it, display.getString(R.string.video_shrink)) })
                }
                clickText(display.getString(R.string.video_close))
                awaitResumedTestActivity(MainActivity::class.java)
                assertTrue(main { player.playWhenReady }) // Continue with audio never pauses.
                val previousVideo = video
                clickText(display.getString(R.string.video_show))
                video = awaitResumedTestActivity(VideoActivity::class.java, previousVideo)
                if (supported) {
                    inst.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").use {
                        java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
                    }
                    await { main { requireNotNull(video).isInPictureInPictureMode } }
                    assertTrue(main { player.playWhenReady })
                    // Open Android's actual PiP menu and click its X. Calling Activity.finish()
                    // during the entry animation is not equivalent to a system-window dismissal.
                    // PiP transforms/scales the activity surface. Its decor coordinates
                    // need not match the system window on screen (notably on MIUI).
                    // Tap the actual accessibility window after its entry bounds settle.
                    showPipMenu(fixture.context)
                    var close: android.view.accessibility.AccessibilityNodeInfo? = null
                    await {
                        close = inst.uiAutomation.windows.flatMap { nodes(it.root) }.firstOrNull {
                            it.packageName?.toString() == "com.android.systemui" &&
                                it.isVisibleToUser &&
                                (it.viewIdResourceName?.substringAfterLast('/') in setOf("dismiss", "dismiss_button", "close") ||
                                    it.contentDescription?.toString()?.lowercase() in setOf("close", "schließen", "close window"))
                        }
                        close != null
                    }
                    assertTrue(requireNotNull(close).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                    await { main { !player.playWhenReady } }
                } else {
                    clickText(display.getString(R.string.video_close))
                }
            } finally {
                main { video?.finish(); player.volume = oldVolume; player.repeatMode = oldRepeat; connection.disconnect() }
                inst.uiAutomation.serviceInfo = inst.uiAutomation.serviceInfo.apply { flags = accessibilityFlags }
                assertTrue(opaque.delete())
            }
        }
    }
}
