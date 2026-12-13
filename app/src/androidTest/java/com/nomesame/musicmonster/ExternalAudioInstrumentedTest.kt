package com.nomesame.musicmonster

import android.content.Intent
import android.net.Uri
import androidx.media3.common.Player
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.playback.VideoPlaybackConnection
import org.junit.Assert.*
import org.junit.Test

class ExternalAudioInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private fun <T> main(block: () -> T): T {
        var result: T? = null
        inst.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun await(condition: () -> Boolean) {
        val deadline = android.os.SystemClock.uptimeMillis() + 20000
        while (!condition() && android.os.SystemClock.uptimeMillis() < deadline) android.os.SystemClock.sleep(50)
        assertTrue("External audio did not reach expected state", condition())
    }
    private fun open(track: String) {
        val testPackage = inst.context.packageName
        inst.uiAutomation.executeShellCommand("am start -n $testPackage/${ExternalAudioCaller::class.java.name} " +
            "--es target ${context.packageName} --es track $track").use {
            java.io.FileInputStream(it.fileDescriptor).use { input -> input.readBytes() }
        }
        val label = context.getString(R.string.app_name)
        var selected = false
        await {
            if (!selected) {
                val root = inst.uiAutomation.rootInActiveWindow
                if (root?.packageName?.toString() !in setOf(null, context.packageName, testPackage)) {
                    var node = freshAccessibilityNodes(root).firstOrNull { it.text?.toString() == label }
                    while (node != null && !node.isClickable) node = node.parent
                    selected = node?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            }
            selected
        }
    }

    @Test fun separateFileManagerResolvesGrantsAndPlaysColdAndWarmWithoutImport() {
        check(context.packageName.endsWith(".validation")) { "Requires isolated test APK" }
        val uri = Uri.parse("content://${inst.context.packageName}.external-audio/first")
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "audio/wav").setPackage(context.packageName)
        assertTrue(context.packageManager.queryIntentActivities(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == MainActivity::class.java.name })
        // No read grant exists before the separate caller starts the Activity.
        try { context.contentResolver.openAssetFileDescriptor(uri, "r")?.close(); fail("Provider must require the caller's grant") }
        catch (_: SecurityException) { }
        val connection = VideoPlaybackConnection(context)
        val prefs = context.getSharedPreferences("music_prefs", 0)
        val saved = prefs.all.toMap()
        check(prefs.edit().clear().putString(MusicService.PREF_LAST_SONG_ID, "owned-resume")
            .putLong(MusicService.PREF_LAST_POSITION, 1234).commit())
        try {
            open("first")
            val first = awaitResumedTestActivity(MainActivity::class.java)
            main { connection.connect() }
            await { main { connection.player.value?.isPlaying == true } }
            val player = main { requireNotNull(connection.player.value) }
            await { main { player.currentMediaItem?.mediaId == uri.toString() && player.duration > 0 } }
            assertEquals(1, main { player.mediaItemCount })
            assertEquals(0, main { androidx.lifecycle.ViewModelProvider(first)[MainViewModel::class.java].songs.value.size })
            open("second")
            await { main { player.currentMediaItem?.mediaId?.endsWith("/second") == true && player.isPlaying } }
            assertSame(first, awaitResumedTestActivity(MainActivity::class.java))
            assertSame(player, main { connection.player.value })
            main { player.pause() }
            assertEquals(Player.STATE_READY, main { player.playbackState })
            assertEquals("owned-resume", prefs.getString(MusicService.PREF_LAST_SONG_ID, null))
            assertEquals(1234L, prefs.getLong(MusicService.PREF_LAST_POSITION, 0))
        } finally {
            main { connection.disconnect() }
            context.stopService(Intent(context, MusicService::class.java))
            main {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<MainActivity>().forEach { it.finish() }
            }
            val edit = prefs.edit().clear()
            saved.forEach { (key, value) -> when (value) {
                is String -> edit.putString(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            } }
            check(edit.commit())
        }
    }
}
