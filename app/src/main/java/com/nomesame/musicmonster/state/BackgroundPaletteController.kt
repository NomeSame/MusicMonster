package com.nomesame.musicmonster.state

import android.net.Uri
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Owns matching-theme suggestions while a background is being analyzed. */
class BackgroundPaletteController(
    private val scope: CoroutineScope,
    private val extract: suspend (Uri) -> Color?,
    private val publish: (Color?) -> Unit,
) {
    private var generation = 0L
    private var job: Job? = null

    fun picked(uri: Uri) {
        reset()
        val request = generation
        job = scope.launch {
            val color = extract(uri)
            if (request == generation) publish(color)
        }
    }

    fun reset() {
        ++generation
        job?.cancel()
        job = null
        publish(null)
    }
}
