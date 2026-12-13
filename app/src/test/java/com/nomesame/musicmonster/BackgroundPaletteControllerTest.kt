package com.nomesame.musicmonster

import android.net.Uri
import androidx.compose.ui.graphics.Color
import com.nomesame.musicmonster.state.BackgroundPaletteController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class BackgroundPaletteControllerTest {
    @Test fun resetInvalidatesAnAlreadyRunningBackgroundAnalysis() = runTest {
        val release = CompletableDeferred<Color?>()
        var shown: Color? = null
        val controller = BackgroundPaletteController(this,
            { withContext(NonCancellable) { release.await() } }, { shown = it })
        controller.picked(Uri.parse("content://owned/first"))
        runCurrent()
        controller.reset()
        release.complete(Color.Red)
        advanceUntilIdle()
        assertNull(shown)
    }

    @Test fun earlierSlowerImageCannotReplaceTheLatestSuggestion() = runTest {
        val release = CompletableDeferred<Color?>()
        var shown: Color? = null
        val controller = BackgroundPaletteController(this,
            { if (it.lastPathSegment == "first") withContext(NonCancellable) { release.await() } else Color.Blue },
            { shown = it })
        controller.picked(Uri.parse("content://owned/first"))
        runCurrent()
        controller.picked(Uri.parse("content://owned/second"))
        runCurrent()
        assertEquals(Color.Blue, shown)
        release.complete(Color.Red)
        advanceUntilIdle()
        assertEquals(Color.Blue, shown)
    }
}
