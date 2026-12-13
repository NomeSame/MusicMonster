package com.nomesame.musicmonster

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.PlaylistCodec
import com.nomesame.musicmonster.data.PlaylistRepository
import com.nomesame.musicmonster.model.PlaylistTransferOutcome
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], shadows = [PlaylistTransferResolver::class])
class PlaylistTransferFeedbackTest {
    private lateinit var app: Application
    private lateinit var model: MainViewModel
    private val store = ViewModelStore()
    private val uri get() = Uri.parse("content://playlist-transfer.test/document")
    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        PlaylistTransferResolver.reset()
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("music_prefs", 0).edit().clear().commit()
        model = MainViewModel(app)
        store.put("owned-feedback", model)
    }
    @After fun cleanup() { store.clear(); Dispatchers.resetMain() }

    private fun awaitNotices(count: Int) = runBlocking {
        withTimeout(5000) { model.playlistTransferNotices.first { it.size == count } }
    }
    private fun import(raw: String, count: Int): PlaylistTransferOutcome {
        PlaylistTransferResolver.input = { ByteArrayInputStream(raw.toByteArray(Charsets.UTF_8)) }
        model.importPlaylists(uri)
        return awaitNotices(count).last().outcome
    }

    @Test fun successfulImportPersistsOccurrencesAndRepeatedImportReportsNoChange() {
        val json = """[{"id":"p","name":"Mix","songs":["a","a","b"]}]"""
        assertEquals(PlaylistTransferOutcome.IMPORT_SUCCEEDED, import(json, 1))
        val stored = PlaylistRepository(app.getSharedPreferences("music_prefs", 0), app.contentResolver).load()!!
        assertEquals(listOf("a", "a", "b"), stored.playlists.single().songIds.toList())
        assertEquals(PlaylistTransferOutcome.IMPORT_UNCHANGED, import(json, 2))
        assertEquals(listOf("a", "a", "b"), model.playlists.single().songIds.toList())
    }

    @Test fun invalidEmptyUnreadableAndOversizedImportsHaveDistinctResultsAndKeepData() {
        val keep = model.createPlaylist("Keep", Song("a", "A", Uri.EMPTY, 0))
        assertEquals(PlaylistTransferOutcome.IMPORT_INVALID, import("[broken", 1))
        assertEquals(PlaylistTransferOutcome.IMPORT_EMPTY, import("[]", 2))
        PlaylistTransferResolver.input = { throw SecurityException("Owned denial") }
        model.importPlaylists(uri)
        assertEquals(PlaylistTransferOutcome.IMPORT_UNREADABLE, awaitNotices(3).last().outcome)
        assertEquals(PlaylistTransferOutcome.IMPORT_TOO_LARGE, import(" ".repeat(PlaylistCodec.MAX_IMPORT_CHARS + 1), 4))
        assertSame(keep, model.playlists.single())
        assertEquals(listOf("a"), keep.songIds.toList())
    }

    @Test fun identicalExportResultsRemainQueuedUntilEachSpecificNoticeIsAcknowledged() {
        repeat(2) {
            PlaylistTransferResolver.output = { ByteArrayOutputStream() }
            model.exportPlaylists(uri)
            awaitNotices(it + 1)
        }
        val notices = model.playlistTransferNotices.value
        assertEquals(listOf(PlaylistTransferOutcome.EXPORT_SUCCEEDED, PlaylistTransferOutcome.EXPORT_SUCCEEDED), notices.map { it.outcome })
        assertNotEquals(notices[0].id, notices[1].id)
        model.acknowledgePlaylistTransfer(notices[0].id)
        model.acknowledgePlaylistTransfer(notices[0].id) // A stale acknowledgement cannot clear its successor.
        assertEquals(listOf(notices[1]), model.playlistTransferNotices.value)
        model.acknowledgePlaylistTransfer(notices[1].id)
        assertTrue(model.playlistTransferNotices.value.isEmpty())
    }

    @Test fun missingOutputProducesFailureAndNoPlaybackOrTimerCommands() {
        PlaylistTransferResolver.output = { null }
        model.exportPlaylists(uri)
        assertEquals(PlaylistTransferOutcome.EXPORT_FAILED, awaitNotices(1).single().outcome)
        assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedService)
    }

    @Test fun endingTheViewModelDuringAReadCannotPublishOrMergeLateResults() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        PlaylistTransferResolver.input = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            object : ByteArrayInputStream("""[{"name":"Late"}]""".toByteArray()) {
                override fun close() { super.close(); closed.countDown() }
            }
        }
        try {
            model.importPlaylists(uri)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            store.clear()
        } finally { release.countDown() }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertTrue(model.playlists.isEmpty())
        assertTrue(model.playlistTransferNotices.value.isEmpty())
    }
}
