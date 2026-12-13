package com.nomesame.musicmonster

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.model.AppLanguage
import com.nomesame.musicmonster.model.PlaylistTransferNotice
import com.nomesame.musicmonster.model.PlaylistTransferOutcome
import com.nomesame.musicmonster.ui.components.AppLanguageContent
import com.nomesame.musicmonster.ui.components.PlaylistTransferSnackbarHost
import com.nomesame.musicmonster.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlaylistTransferFeedbackUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()

    @Test fun shownResultFollowsAppLanguageAndAcknowledgesOnlyOnDismissal() {
        val host = launchComposeHost()
        val language = mutableStateOf(AppLanguage.ENGLISH)
        val notice = mutableStateOf<PlaylistTransferNotice?>(
            PlaylistTransferNotice(7, PlaylistTransferOutcome.EXPORT_SUCCEEDED))
        val acknowledged = mutableListOf<Long>()
        try {
            inst.runOnMainSync { host.setContent {
                AppLanguageContent(language.value) {
                    MyApplicationTheme {
                        PlaylistTransferSnackbarHost(notice.value) { id ->
                            acknowledged.add(id)
                            notice.value = null
                        }
                    }
                }
            } }
            compose.onNodeWithText("Playlists exported.").assertIsDisplayed()
            compose.runOnIdle {
                assertTrue(acknowledged.isEmpty())
                language.value = AppLanguage.GERMAN
            }
            compose.onNodeWithText("Playlists exportiert.").assertIsDisplayed()
            compose.onNode(hasClickAction()).performClick()
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(listOf(7L), acknowledged) }
        } finally { inst.runOnMainSync { host.finish() } }
    }

    @Test fun stoppedUiRetainsTheResultAndRepeatedOutcomesAreShownSeparately() {
        val host = launchComposeHost()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        val pending = mutableStateOf(listOf(1L, 2L).map {
            PlaylistTransferNotice(it, PlaylistTransferOutcome.IMPORT_UNREADABLE)
        })
        val acknowledged = mutableListOf<Long>()
        try {
            inst.runOnMainSync {
                owner.registry.currentState = Lifecycle.State.CREATED
                host.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                        AppLanguageContent(AppLanguage.ENGLISH) {
                            MyApplicationTheme {
                                PlaylistTransferSnackbarHost(pending.value.firstOrNull()) { id ->
                                    acknowledged.add(id)
                                    pending.value = pending.value.filterNot { it.id == id }
                                }
                            }
                        }
                    }
                }
            }
            val text = "The file could not be read. Select it again and check access."
            compose.onNodeWithText(text).assertDoesNotExist()
            compose.runOnIdle { assertTrue(acknowledged.isEmpty()); owner.registry.currentState = Lifecycle.State.STARTED }
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
            compose.waitForIdle()
            compose.runOnIdle { assertTrue(acknowledged.isEmpty()); owner.registry.currentState = Lifecycle.State.STARTED }
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.onNode(hasClickAction()).performClick()
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(listOf(1L), acknowledged) }
            compose.onNodeWithText(text).assertIsDisplayed()
            compose.onNode(hasClickAction()).performClick()
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(listOf(1L, 2L), acknowledged); assertTrue(pending.value.isEmpty()) }
        } finally {
            inst.runOnMainSync { owner.registry.currentState = Lifecycle.State.DESTROYED; host.finish() }
        }
    }
}
