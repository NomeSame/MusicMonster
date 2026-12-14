package com.nomesame.musicmonster.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.nomesame.musicmonster.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * A single library row. Only the transient swipe animation lives here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    title: String,
    durationLabel: String,
    isCurrent: Boolean,
    textWarm: Color,
    textMuted: Color,
    accent: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    existingCount: Int = 0,
    modifier: Modifier = Modifier,
    pathLabel: String? = null,
    isVideo: Boolean = false,
    excludedFromLibrary: Boolean = false,
    onToggleLibraryExclusion: (() -> Unit)? = null,
) {
    val toggleExclusion by rememberUpdatedState(onToggleLibraryExclusion)
    val exclusionAction = stringResource(
        if (excludedFromLibrary) R.string.library_include_song else R.string.library_exclude_song
    )
    val excludedDescription = stringResource(R.string.library_song_excluded)
    var dragging by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val swipeOffset by animateFloatAsState(
        targetValue = if (dragging) dragOffset else 0f,
        animationSpec = if (dragging) snap() else tween(180, easing = FastOutSlowInEasing),
        label = "songSwipeReturn",
    )
    val highlight = animateColorAsState(
        when {
            selectionMode && isSelected -> accent.copy(alpha = 0.12f)
            excludedFromLibrary -> MaterialTheme.colorScheme.error.copy(alpha = 0.17f)
            else -> Color.Transparent
        },
        label = "songRowHighlight"
    ).value
    val swipe = if (selectionMode || onToggleLibraryExclusion == null) Modifier else Modifier.pointerInput(Unit) {
        var distance = 0f
        val maxOffset = 18.dp.toPx()
        val threshold = 32.dp.toPx()
        try {
            detectHorizontalDragGestures(
                onDragStart = {
                    distance = 0f
                    dragOffset = 0f
                    dragging = true
                },
                onDragEnd = {
                    dragging = false
                    if (distance <= -threshold) toggleExclusion?.invoke()
                },
                onDragCancel = { dragging = false },
            ) { _, amount ->
                distance += amount
                dragOffset = (distance * 0.30f).coerceIn(-maxOffset, 0f)
            }
        } finally {
            dragging = false
        }
    }
    Row(
        modifier = modifier
            .background(highlight)
            .then(swipe)
            .clipToBounds()
            .drawWithContent {
                val offset = swipeOffset
                if (offset == 0f) {
                    drawContent()
                } else {
                    translate(left = offset) { this@drawWithContent.drawContent() }
                }
            }
            .semantics(mergeDescendants = true) {
                if (selectionMode) {
                    role = Role.Checkbox
                    toggleableState = if (isSelected) ToggleableState.On else ToggleableState.Off
                } else if (onToggleLibraryExclusion != null) {
                    if (excludedFromLibrary) stateDescription = excludedDescription
                    customActions = listOf(CustomAccessibilityAction(exclusionAction) {
                        toggleExclusion?.invoke()
                        true
                    })
                }
            }
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            visible = selectionMode,
            enter = expandHorizontally() + fadeIn(),
            exit = shrinkHorizontally() + fadeOut()
        ) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = accent),
                modifier = Modifier.padding(end = 10.dp)
            )
        }
        Icon(
            imageVector = if (isVideo) Icons.Default.Movie else Icons.Default.MusicNote,
            contentDescription = null,
            tint = if (isCurrent) accent else textMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrent) textWarm else textMuted,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (pathLabel != null) Text(pathLabel, color = textMuted,
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selectionMode && existingCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.already_in_playlist, existingCount, existingCount),
                    color = accent,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
        Text(
            text = durationLabel,
            style = MaterialTheme.typography.labelMedium,
            color = if (isCurrent) accent else textMuted,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Preview
@Composable
private fun SongRowPreview() {
    SongRow(
        title = stringResource(R.string.preview_song),
        durationLabel = "3:21",
        isCurrent = true,
        textWarm = Color.White,
        textMuted = Color.Gray,
        accent = Color(0xFF80DEEA),
        onClick = {},
        onLongClick = {}
    )
}
