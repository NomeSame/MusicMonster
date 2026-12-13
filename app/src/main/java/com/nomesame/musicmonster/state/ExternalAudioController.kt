package com.nomesame.musicmonster.state

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.nomesame.musicmonster.data.ExternalAudioRepository
import com.nomesame.musicmonster.playback.ExternalAudioRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExternalAudioController(private val context: Context, private val scope: CoroutineScope) {
    private var request: Job? = null
    private val failures = Channel<Unit>(Channel.CONFLATED)
    val errors = failures.receiveAsFlow()

    fun open(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        request?.cancel()
        val uri = ExternalAudioRequest.uri(intent)
        if (uri == null) { failures.trySend(Unit); return }
        request = scope.launch {
            val title = withContext(Dispatchers.IO) {
                runCatching { ExternalAudioRepository(context.contentResolver).title(uri) }.getOrNull()
            }
            if (title == null || runCatching {
                ContextCompat.startForegroundService(context, ExternalAudioRequest.command(context, uri, title))
            }.isFailure) failures.trySend(Unit)
        }
    }
}
