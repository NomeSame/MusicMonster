package com.nomesame.musicmonster

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.LibrarySettingsRepository
import com.nomesame.musicmonster.model.*
import com.nomesame.musicmonster.state.LibraryController
import com.nomesame.musicmonster.state.LibrarySearchController
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class LibrarySearchControllerTest {
    private val root = LibraryFolder("root", null, "Music", listOf("Music"))
    private val band = LibraryFolder("band", "root", "Rammstein", listOf("Music", "Rammstein"))
    private val songs = listOf(
        Song("a", "Rammstein - Mutter", Uri.EMPTY, 0, "Rammstein - Mutter.mp3", Uri.parse(band.id), "audio/mpeg", band.path),
        Song("v", "Rammstein - Sonne", Uri.EMPTY, 0, "Rammstein - Sonne.mp4", Uri.parse(root.id), "video/mp4", root.path),
        Song("b", "Heilung - Anoana", Uri.EMPTY, 0, "Anoana.mp3", Uri.parse(root.id), "audio/mpeg", root.path))
    private val catalog = LibraryCatalog(songs, listOf(root, band), root.id)

    @Test fun globalSearchRanksBothMediaKindsAndClearRestoresFolderAndOrder() = runTest {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("search-owned", 0)
        prefs.edit().clear().commit()
        val c = LibraryController(LibrarySettingsRepository(prefs), SavedStateHandle(), this, StandardTestDispatcher(testScheduler))
        c.update(catalog); c.toggleFolders(); c.open(band.id)
        c.setQuery("rmstn")
        assertTrue(c.view.value.searching)
        advanceUntilIdle()
        assertEquals(listOf("a", "v"), c.view.value.songs.map { it.id })
        assertTrue(c.view.value.folders.isEmpty())
        assertFalse(c.view.value.browsing)
        c.setPreset(LibraryPreset.VIDEOS)
        assertEquals(listOf("v"), c.view.value.songs.map { it.id })
        c.setPreset(LibraryPreset.AUDIO)
        assertEquals(listOf("a"), c.view.value.songs.map { it.id })
        c.setQuery("")
        assertEquals(band, c.view.value.folder)
        assertTrue(c.view.value.browsing)
        assertEquals(listOf("a"), c.view.value.songs.map { it.id })
        assertEquals(songs, catalog.songs)
    }

    @Test fun rapidTypingClearAndCatalogueReplacementCannotPublishOldResults() = runTest {
        var changes = 0
        val c = LibrarySearchController(this, SavedStateHandle(), { changes++ }, StandardTestDispatcher(testScheduler))
        c.update(songs)
        c.setQuery("ramstein"); advanceTimeBy(119)
        assertTrue(c.ids.isEmpty())
        c.setQuery("anoana"); advanceUntilIdle()
        assertEquals(listOf("b"), c.ids)
        c.setQuery("mutter"); advanceTimeBy(120); c.setQuery(""); advanceUntilIdle()
        assertTrue(c.ids.isEmpty()); assertFalse(c.searching)
        c.setQuery("rammstein"); c.update(listOf(songs.last())); advanceUntilIdle()
        assertTrue(c.ids.isEmpty())
        assertTrue(changes >= 5)
    }

    @Test fun durationUpdatesKeepRankAndDoNotRestartWorkOrWritePreferences() = runTest {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("search-duration-owned", 0)
        prefs.edit().clear().commit()
        val c = LibraryController(LibrarySettingsRepository(prefs), SavedStateHandle(), this, StandardTestDispatcher(testScheduler))
        c.update(catalog); c.setQuery("ramstien"); advanceUntilIdle()
        val original = c.view.value.songs.map { it.id }
        val before = prefs.all.toMap()
        c.update(catalog.copy(songs = songs.map { it.copy(durationMs = 1234) }))
        assertEquals(original, c.view.value.songs.map { it.id })
        assertTrue(c.view.value.songs.all { it.durationMs == 1234L })
        assertFalse(c.view.value.searching)
        assertEquals(before, prefs.all)
    }

    @Test fun restorationRenameAndEmptyCatalogueRecomputeMatches() = runTest {
        val saved = SavedStateHandle(mapOf("library_query" to "mutter"))
        val c = LibrarySearchController(this, saved, {}, StandardTestDispatcher(testScheduler))
        c.update(songs); advanceUntilIdle(); assertEquals(listOf("a"), c.ids)
        c.update(songs.map { if (it.id == "a") it.copy(id = "renamed", title = "Other", fileName = "Other.mp3") else it })
        advanceUntilIdle(); assertTrue(c.ids.isEmpty())
        c.update(songs); advanceUntilIdle(); assertEquals(listOf("a"), c.ids)
        c.update(emptyList()); advanceUntilIdle(); assertTrue(c.ids.isEmpty()); assertFalse(c.searching)
        c.setQuery("x".repeat(1000)); assertEquals(160, c.query.length)
        assertEquals(c.query, saved.get<String>("library_query"))
        assertEquals("", LibrarySearchController(this, SavedStateHandle(mapOf("library_query" to 7)), {}, StandardTestDispatcher(testScheduler)).query)
    }

    @Test fun onlyMetadataDuringAnInFlightSearchKeepsItRunning() = runTest {
        val c = LibrarySearchController(this, SavedStateHandle(), {}, StandardTestDispatcher(testScheduler))
        c.update(songs); c.setQuery("mutter"); advanceTimeBy(119)
        c.update(songs.map { it.copy(durationMs = 1000) })
        advanceTimeBy(2); runCurrent()
        assertEquals(listOf("a"), c.ids)
        assertFalse(c.searching)
    }

    @Test fun scopeTeardownCancelsPendingSearchAndCpuWorkUsesWorkerThread() = runBlocking {
        val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "owned-search-worker") }.asCoroutineDispatcher()
        var ranOnWorker = false
        val worker = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                thread.dispatch(context) { ranOnWorker = Thread.currentThread().name == "owned-search-worker"; block.run() }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val c = LibrarySearchController(scope, SavedStateHandle(), {}, worker)
            c.update(songs)
            c.setQuery("mutter")
            withTimeout(5000) { while (c.searching) delay(10) }
            assertEquals(listOf("a"), c.ids)
            assertTrue(ranOnWorker)
            c.setQuery("ramstein"); scope.cancel(); delay(150)
            assertTrue(c.ids.isEmpty())
        } finally { scope.cancel(); thread.close() }
    }
}
