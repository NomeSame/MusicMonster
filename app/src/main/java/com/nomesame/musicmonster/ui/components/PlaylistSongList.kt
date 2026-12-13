package com.nomesame.musicmonster.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nomesame.musicmonster.R
import com.nomesame.musicmonster.Song
import com.nomesame.musicmonster.model.Playlist
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlaylistSongList(
    playlist: Playlist,
    songs: List<Song>,
    textWarm: Color,
    textMuted: Color,
    accent: Color,
    onPlay: (String, Int) -> Unit,
    onMove: (List<String>, Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    header: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    val order = playlist.songIds.toList()
    val songsById = remember(songs) { songs.associateBy { it.id } }
    val rows = remember(order, songsById) {
        order.mapIndexedNotNull { index, id -> songsById[id]?.let { index to it } }
    }
    val currentOrder by rememberUpdatedState(order)
    val currentRows by rememberUpdatedState(rows)
    val move by rememberUpdatedState(onMove)
    var drag by remember(playlist) { mutableStateOf<PlaylistDrag?>(null) }
    val activeDrag = drag?.takeIf { it.order == order }
    val handleSize = with(LocalDensity.current) { PlaylistDragHandleSize.toPx() }
    val edgeSize = with(LocalDensity.current) { 56.dp.toPx() }
    val maxScrollSpeed = with(LocalDensity.current) { 720.dp.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    LaunchedEffect(activeDrag?.from, listState, edgeSize, maxScrollSpeed) {
        if (activeDrag == null) return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            val current = drag ?: break
            val viewport = listState.layoutInfo
            val top = ((viewport.viewportStartOffset + edgeSize - current.y) / edgeSize).coerceIn(0f, 1f)
            val bottom = ((current.y - viewport.viewportEndOffset + edgeSize) / edgeSize).coerceIn(0f, 1f)
            val seconds = (frame - lastFrame).coerceAtMost(50_000_000L) / 1_000_000_000f
            lastFrame = frame
            if (top != bottom) listState.scrollBy((bottom - top) * maxScrollSpeed * seconds)
        }
    }

    Box(Modifier.fillMaxSize().clipToBounds()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize().pointerInput(playlist, listState, rtl, handleSize) {
                // Keep the gesture on the list so it survives the source row scrolling offscreen.
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    val x = if (rtl) size.width - down.position.x else down.position.x
                    if (x !in 0f..<handleSize || currentRows.size < 2) return@awaitEachGesture
                    val viewport = listState.layoutInfo
                    val source = viewport.visibleItemsInfo.firstOrNull {
                        it.key is Int && abs(it.offset + it.size / 2f - down.position.y) < handleSize / 2f
                    } ?: return@awaitEachGesture
                    val from = source.key as Int
                    val title = currentRows.firstOrNull { it.first == from }?.second?.title
                        ?: return@awaitEachGesture
                    val initialOrder = currentOrder
                    down.consume()
                    try {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed || initialOrder != currentOrder) break
                            change.consume()
                            if (!change.pressed) {
                                drag?.let { current ->
                                    listState.layoutInfo.songIndexAt(current.y)?.let { to ->
                                        move(current.order, from, to)
                                    }
                                }
                                break
                            }
                            if (drag != null || abs(change.position.y - down.position.y) > viewConfiguration.touchSlop) {
                                drag = PlaylistDrag(initialOrder, from, title, change.position.y)
                            }
                        }
                    } finally {
                        drag = null
                    }
                }
            },
        ) {
            item { Column { header() } }
            if (rows.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.playlist_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textMuted,
                    )
                }
            }
            items(rows, key = { it.first }) { (index, song) ->
                val rowPosition = rows.binarySearchBy(index) { it.first }
                PlaylistSongRow(
                    modifier = Modifier.testTag("playlist_song_$index").drawWithContent {
                        drawContent()
                        val current = drag ?: return@drawWithContent
                        if (current.order != order || index == current.from) return@drawWithContent
                        if (listState.layoutInfo.songIndexAt(current.y) == index) {
                            val y = if (index < current.from) 1.dp.toPx() else size.height - 1.dp.toPx()
                            drawLine(accent, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                        }
                    },
                    title = song.title,
                    textWarm = textWarm,
                    textMuted = textMuted,
                    onPlay = { onPlay(song.id, index) },
                    onRemove = { onRemove(index) },
                    reorderIndex = index.takeIf { rows.size > 1 },
                    onMoveUp = rows.getOrNull(rowPosition - 1)?.let { previous ->
                        { onMove(order, index, previous.first) }
                    },
                    onMoveDown = rows.getOrNull(rowPosition + 1)?.let { next ->
                        { onMove(order, index, next.first) }
                    },
                )
            }
        }
        if (activeDrag != null) {
            Text(
                text = activeDrag.title,
                modifier = Modifier.offset {
                    val top = (activeDrag.y - 20.dp.toPx()).roundToInt().coerceAtLeast(0)
                    IntOffset(0, top)
                }
                    .fillMaxWidth()
                    .clearAndSetSemantics {}
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                color = textWarm,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class PlaylistDrag(val order: List<String>, val from: Int, val title: String, val y: Float)

private fun LazyListLayoutInfo.songIndexAt(y: Float): Int? =
    visibleItemsInfo.asSequence()
        .filter { it.key is Int && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset }
        .minByOrNull { abs(it.offset + it.size / 2f - y) }
        ?.key as? Int
