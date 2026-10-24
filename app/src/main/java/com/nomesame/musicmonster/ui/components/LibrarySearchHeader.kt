package com.nomesame.musicmonster.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nomesame.musicmonster.R
import com.nomesame.musicmonster.model.LibraryView

/** Always visible, including selection mode. No search computation or state in the view. */
@Composable
fun LibrarySearchHeader(view: LibraryView, accent: Color, text: Color, enabled: Boolean,
    onPickFolder: () -> Unit, onBack: () -> Unit, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.library_search_hint)
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (enabled && view.canGoBack) IconButton(onClick = onBack,
            modifier = Modifier.testTag("library_back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.library_back), tint = accent)
        }
        if (enabled) IconButton(onClick = onPickFolder, modifier = Modifier.testTag("folder_picker")) {
            Icon(Icons.Default.FolderOpen, stringResource(R.string.open_folder), tint = accent)
        }
        Text(view.folder?.path?.joinToString(" / ") ?: view.rootName ?: stringResource(R.string.music),
            Modifier.weight(0.65f).padding(end = 8.dp).testTag("library_path"), color = text,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(value = view.query, onValueChange = onQuery, enabled = enabled,
            modifier = Modifier.weight(1.35f).testTag("library_search").semantics { contentDescription = hint },
            singleLine = true,
            placeholder = { ControlLabel(hint) },
            textStyle = MaterialTheme.typography.bodyMedium,
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = text, unfocusedTextColor = text,
                cursorColor = accent, focusedBorderColor = accent,
                unfocusedBorderColor = text.copy(alpha = 0.45f)),
            trailingIcon = if (view.query.isNotEmpty()) ({
                IconButton(onClick = { onQuery("") }, enabled = enabled,
                    modifier = Modifier.testTag("library_search_clear")) {
                    Icon(Icons.Default.Close, stringResource(R.string.library_search_clear), tint = accent)
                }
            }) else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus() }))
    }
}
