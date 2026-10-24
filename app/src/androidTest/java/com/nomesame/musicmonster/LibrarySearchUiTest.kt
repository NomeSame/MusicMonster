package com.nomesame.musicmonster

import android.app.Application
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.model.*
import com.nomesame.musicmonster.ui.components.AppLanguageContent
import com.nomesame.musicmonster.ui.components.LibrarySearchHeader
import com.nomesame.musicmonster.ui.screens.PlayerScreen
import com.nomesame.musicmonster.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.*
import org.junit.Assert.*

/** Own preferences and synthetic catalogue only; never starts playback or a user file scan. */
class LibrarySearchUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var host: ComponentActivity
    private lateinit var vm: MainViewModel
    private lateinit var prefs: SharedPreferences
    private val store = ViewModelStore()
    private val root = LibraryFolder("root", null, "Telegram", listOf("Telegram"))
    private val band = LibraryFolder("band", "root", "Music", listOf("Telegram", "Music"))
    private val songs = listOf(
        Song("mutter", "Rammstein - Mutter", Uri.EMPTY, 1000, "Mutter.mp3", Uri.parse(band.id), "audio/mpeg", band.path),
        Song("sonne", "RAMMSTEIN - Sonne", Uri.EMPTY, 1000, "Sonne.mp4", Uri.parse(root.id), "video/mp4", root.path),
        Song("other", "Heilung - Anoana", Uri.EMPTY, 1000, "Anoana.mp3", Uri.parse(root.id), "audio/mpeg", root.path))

    @Before fun setup() {
        val context = inst.targetContext
        prefs = context.getSharedPreferences("library-search-owned-ui", 0)
        prefs.edit().clear().commit()
        val app = object : Application() {
            init { attachBaseContext(context) }
            override fun getSharedPreferences(name: String?, mode: Int) = prefs
        }
        inst.runOnMainSync {
            vm = MainViewModel(app); store.put("fixture", vm)
            vm.applyLibrarySongs(songs)
            vm.library.update(LibraryCatalog(songs, listOf(root, band), root.id))
        }
        host = launchComposeHost()
        showPlayer()
    }
    private fun showPlayer() = inst.runOnMainSync {
        host.setContent {
            AppLanguageContent(AppLanguage.ENGLISH) {
                MyApplicationTheme(accent = Color.Yellow) { PlayerScreen(vm, {}, {}, {}, {}, {}) }
            }
        }
    }
    @After fun cleanup() {
        inst.runOnMainSync { if (::host.isInitialized) host.finish(); store.clear() }
        prefs.edit().clear().commit()
    }
    private fun search(query: String) {
        compose.onNodeWithTag("library_search").performTextReplacement(query)
        compose.waitUntil(10000) { !vm.library.view.value.searching && vm.library.view.value.query == query }
        compose.waitForIdle()
    }

    @Test fun permanentFieldIsBesideFolderAboveAllTitlesAndSearchesEveryFolder() {
        val field = compose.onNodeWithTag("library_search").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val path = compose.onNodeWithTag("library_path").fetchSemanticsNode().boundsInRoot
        val all = compose.onNodeWithTag("library_all").fetchSemanticsNode().boundsInRoot
        assertTrue(field.left >= path.right)
        assertTrue(field.top <= path.center.y && field.bottom >= path.center.y)
        assertTrue(field.bottom <= all.top)
        compose.onNodeWithText("Search…").assertExists()
        for (query in listOf("rammstein", "Ramstein", "Ramstien", "rmstn")) {
            search(query)
            compose.onNodeWithTag("song_row_mutter").assertExists()
            compose.onNodeWithTag("song_row_sonne").assertExists()
            compose.onNodeWithTag("song_row_other").assertDoesNotExist()
        }
        search("ramstein muter")
        compose.onNodeWithTag("song_row_mutter").assertExists()
        compose.onNodeWithTag("song_row_sonne").assertDoesNotExist()
        compose.onNodeWithTag("library_search").performImeAction()
        compose.onNodeWithText("Best match").assertExists()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File(inst.targetContext.getExternalFilesDir(null), "search-ui-preview.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.runOnIdle { assertEquals(songs, vm.songs.value) }
    }

    @Test fun clearBackAndAllTitlesRestoreCatalogueWithoutPlaybackCommands() {
        compose.onNodeWithTag("library_folders").performClick()
        compose.onNodeWithTag("library_folder_band").performClick()
        search("rmstn")
        compose.onNodeWithTag("library_preset").performClick()
        compose.onNodeWithText("Video only").performClick()
        compose.onNodeWithTag("song_row_mutter").assertDoesNotExist()
        compose.onNodeWithTag("song_row_sonne").assertExists()
        compose.onNodeWithTag("library_preset").performClick()
        compose.onNodeWithText("Best match").performClick()
        compose.onNodeWithTag("song_row_mutter").assertExists()
        compose.onNodeWithTag("library_search_clear").performClick()
        compose.onNodeWithTag("song_row_mutter").assertExists()
        compose.onNodeWithTag("song_row_sonne").assertDoesNotExist()
        compose.onNodeWithTag("library_back").assertExists()
        search("zzzzzz")
        compose.onNodeWithText("No matching titles").assertExists()
        compose.onNodeWithTag("library_search").performImeAction()
        inst.runOnMainSync { host.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { assertEquals("", vm.library.view.value.query); assertEquals(band, vm.library.view.value.folder) }
        search("mutter")
        compose.onNodeWithTag("library_all").performClick()
        compose.onNodeWithTag("song_row_sonne").assertExists()
        compose.onNodeWithTag("song_row_other").assertExists()
        compose.runOnIdle {
            assertEquals(songs, vm.songs.value)
            assertFalse(vm.playbackConnection.isPlaying.value)
        }
    }

    @Test fun selectionKeepsFieldVisibleAndSelectsOnlyMatchingSongs() {
        search("mutter")
        compose.onNodeWithTag("library_search").performImeAction()
        compose.onNodeWithTag("song_row_mutter").performTouchInput { longClick() }
        compose.onNodeWithTag("library_search").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("folder_picker").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(setOf("mutter"), vm.songSelection.state.value.ids)
            assertEquals(songs, vm.songs.value)
            assertEquals("mutter", vm.library.view.value.query)
        }
    }

    @Test fun narrowHeaderAndLargeGermanTextKeepSearchAndPathBesideEachOther() {
        inst.runOnMainSync {
            host.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    AppLanguageContent(AppLanguage.GERMAN) {
                        MyApplicationTheme(accent = Color.Yellow) {
                            Box(Modifier.width(280.dp)) {
                                LibrarySearchHeader(LibraryView(rootName = "Telegram mit sehr langem Ordnernamen", canGoBack = true),
                                    Color.Yellow, Color.White, true, {}, {}, {})
                            }
                        }
                    }
                }
            }
        }
        val field = compose.onNodeWithTag("library_search").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val path = compose.onNodeWithTag("library_path").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(field.left >= path.right)
        assertTrue(field.width > path.width)
        compose.onNodeWithText("Suchen…").assertExists()
    }
}
