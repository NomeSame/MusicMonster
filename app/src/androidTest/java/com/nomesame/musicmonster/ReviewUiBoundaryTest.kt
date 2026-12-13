package com.nomesame.musicmonster

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nomesame.musicmonster.ui.components.AccentPickerDialog
import com.nomesame.musicmonster.ui.components.FastScroller
import com.nomesame.musicmonster.ui.theme.MyApplicationTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReviewUiBoundaryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()

    @Test fun openingAnAccentPickerPreservesBlackAndOnlyExplicitEditsPublish() {
        val host = launchComposeHost()
        val chosen = mutableListOf<Color>()
        try {
            inst.runOnMainSync { host.setContent {
                MyApplicationTheme { AccentPickerDialog(Color.Black, { chosen.add(it) }, {}) }
            } }
            compose.waitForIdle()
            compose.runOnIdle { assertTrue("Opening the dialog changed the accent", chosen.isEmpty()) }
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)).onFirst()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(120f) }
            compose.waitForIdle()
            compose.runOnIdle { assertTrue("An explicit edit was not published", chosen.isNotEmpty()) }
        } finally { inst.runOnMainSync { host.finish() } }
    }

    @Test fun metadataReplacementCancelsTheFastScrollerLetterAndDragState() {
        val host = launchComposeHost()
        val songs = mutableStateOf((0 until 20).map { Song("$it", "Alpha $it", android.net.Uri.EMPTY, 0) })
        try {
            inst.runOnMainSync { host.setContent {
                val state = rememberLazyListState()
                Box(Modifier.size(300.dp, 200.dp)) {
                    LazyColumn(state = state) {
                        items(songs.value) { Text(it.title, Modifier.height(40.dp)) }
                    }
                    FastScroller(state, songs.value, accent = Color.Yellow, textWarm = Color.White, textMuted = Color.Gray)
                }
            } }
            compose.onNodeWithTag("fast_scroller_track").performTouchInput { down(center) }
            compose.onNodeWithText("A").assertIsDisplayed()
            compose.runOnIdle { songs.value = songs.value.map { it.copy(durationMs = 1000) } }
            compose.waitForIdle()
            compose.onNodeWithText("A").assertDoesNotExist()
            compose.onNodeWithTag("fast_scroller_track").performTouchInput { cancel() }
        } finally { inst.runOnMainSync { host.finish() } }
    }
}
