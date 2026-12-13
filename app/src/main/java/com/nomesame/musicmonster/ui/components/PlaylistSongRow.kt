package com.nomesame.musicmonster.ui.components

import androidx.compose.ui.res.stringResource
import com.nomesame.musicmonster.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * A song entry inside the open-playlist detail view: tap plays the playlist
 * from this song, the trailing button removes it. Stateless.
 */
@Composable
fun PlaylistSongRow(
    title: String,
    textWarm: Color,
    textMuted: Color,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    reorderIndex: Int? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable { onPlay() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (reorderIndex != null) {
            val moveUp = stringResource(R.string.playlist_move_up)
            val moveDown = stringResource(R.string.playlist_move_down)
            Box(
                modifier = Modifier.size(PlaylistDragHandleSize)
                    .testTag("playlist_drag_$reorderIndex")
                    .semantics {
                        customActions = buildList {
                            onMoveUp?.let { add(CustomAccessibilityAction(moveUp) { it(); true }) }
                            onMoveDown?.let { add(CustomAccessibilityAction(moveDown) { it(); true }) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.DragHandle,
                    contentDescription = stringResource(R.string.playlist_reorder_song),
                    tint = textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = textWarm,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(R.string.remove_song),
                tint = textMuted
            )
        }
    }
}

internal val PlaylistDragHandleSize = 40.dp

@Preview
@Composable
private fun PlaylistSongRowPreview() {
    PlaylistSongRow(
        title = stringResource(R.string.preview_song),
        textWarm = Color.White,
        textMuted = Color.Gray,
        onPlay = {},
        onRemove = {}
    )
}
