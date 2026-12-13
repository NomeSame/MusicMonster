package com.nomesame.musicmonster.ui.components

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nomesame.musicmonster.R
import com.nomesame.musicmonster.model.PlaylistTransferNotice
import com.nomesame.musicmonster.model.PlaylistTransferOutcome

/** Render the oldest pending result; acknowledge only after it was actually shown. */
@Composable
fun PlaylistTransferSnackbarHost(notice: PlaylistTransferNotice?, onShown: (Long) -> Unit) {
    val host = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val acknowledge by rememberUpdatedState(onShown)
    val message = notice?.let {
        stringResource(when (it.outcome) {
            PlaylistTransferOutcome.EXPORT_SUCCEEDED -> R.string.playlist_export_succeeded
            PlaylistTransferOutcome.EXPORT_FAILED -> R.string.playlist_export_failed
            PlaylistTransferOutcome.IMPORT_SUCCEEDED -> R.string.playlist_import_succeeded
            PlaylistTransferOutcome.IMPORT_UNCHANGED -> R.string.playlist_import_unchanged
            PlaylistTransferOutcome.IMPORT_EMPTY -> R.string.playlist_import_empty
            PlaylistTransferOutcome.IMPORT_UNREADABLE -> R.string.playlist_import_unreadable
            PlaylistTransferOutcome.IMPORT_INVALID -> R.string.playlist_import_invalid
            PlaylistTransferOutcome.IMPORT_TOO_LARGE -> R.string.playlist_import_too_large
        })
    }
    LaunchedEffect(notice?.id, message, lifecycle) {
        if (notice != null && message != null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.showSnackbar(message, withDismissAction = true)
                acknowledge(notice.id)
            }
        }
    }
    SnackbarHost(hostState = host)
}
