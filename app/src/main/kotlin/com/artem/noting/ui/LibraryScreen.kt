package com.artem.noting.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artem.noting.R
import com.artem.noting.SyncStatus
import com.artem.noting.domain.Note
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
internal fun LibraryScreen(model: NotebookModel) {
    val library by model.library.collectAsStateWithLifecycle()
    val query = model.query
    val focus by model.focusSearch.collectAsStateWithLifecycle()
    val status by model.sync.state.collectAsStateWithLifecycle()
    val (pinned, recent) = remember(library) { library.notes.partition { it.pinned } }
    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.brand), null, Modifier.size(32.dp))
                Text(
                    stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 10.dp),
                    fontWeight = FontWeight.Bold, fontSize = 32.sp, letterSpacing = (-1).sp,
                )
                if (model.sync.connected) {
                    Action(
                        if (status == SyncStatus.Synced) R.drawable.ic_cloud else R.drawable.ic_sync,
                        R.string.sync, if (status is SyncStatus.Error) colors.error else colors.primary,
                        model::settings,
                    )
                }
                Action(R.drawable.ic_gear, R.string.settings, click = model::settings)
            }
            Search(query, focus) { model.focusSearch.value = false }
            Spacer(Modifier.height(12.dp))
            when {
                library.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                library.failed -> Text(stringResource(R.string.load_error), color = colors.error)
                library.notes.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    if (query.text.isBlank()) Illustration(R.drawable.brand, stringResource(R.string.empty), R.string.empty_hint)
                    else Text(stringResource(R.string.no_results), color = colors.onSurfaceVariant)
                }
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 104.dp)) {
                    if (pinned.isNotEmpty()) item { Section(R.string.pinned, top = 10.dp) }
                    items(pinned, key = Note::id) { note ->
                        NoteRow(note, foldedPaper, Modifier.padding(bottom = 8.dp)) { model.open(note.id) }
                    }
                    if (recent.isNotEmpty()) item {
                        Section(R.string.recent, top = if (pinned.isEmpty()) 10.dp else 22.dp)
                    }
                    itemsIndexed(recent, key = { _, note -> note.id }) { index, note ->
                        val top = if (index == 0) 20.dp else 0.dp
                        val bottom = if (index == recent.lastIndex) 20.dp else 0.dp
                        NoteRow(note, RoundedCornerShape(top, top, bottom, bottom)) { model.open(note.id) }
                        if (index != recent.lastIndex) {
                            Box(Modifier.background(colors.surface).padding(horizontal = 16.dp)) {
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
        val newNote = stringResource(R.string.new_note)
        ExtendedFloatingActionButton(
            onClick = model::newNote,
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 18.dp)
                .semantics { contentDescription = newNote },
            containerColor = colors.primary, contentColor = colors.onPrimary, shape = RoundedCornerShape(18.dp),
            icon = { Icon(painterResource(R.drawable.ic_plus), null) },
            text = { Text(stringResource(R.string.add), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        )
    }
}

@Composable
private fun Search(query: TextFieldState, request: Boolean, consumed: () -> Unit) {
    val requester = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    LaunchedEffect(request) {
        if (request) {
            requester.requestFocus()
            consumed()
        }
    }
    BasicTextField(
        state = query,
        modifier = Modifier.fillMaxWidth().focusRequester(requester),
        lineLimits = TextFieldLineLimits.SingleLine, textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { manager.clearFocus() },
        decorator = { field ->
            Row(
                Modifier.background(colors.surfaceContainer, RoundedCornerShape(32.dp))
                    .heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), null, tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (query.text.isEmpty()) Text(stringResource(R.string.search), color = colors.onSurfaceVariant)
                    field()
                }
                if (query.text.isNotEmpty()) Action(R.drawable.ic_close, R.string.clear) { query.clearText() }
            }
        },
    )
}

@Composable
internal fun Section(label: Int, top: Dp = 22.dp) {
    Text(
        stringResource(label), Modifier.padding(start = 4.dp, top = top, bottom = 9.dp),
        fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant,
    )
}

@Composable
private fun NoteRow(note: Note, shape: Shape, modifier: Modifier = Modifier, open: () -> Unit) {
    val ink = if (note.pinned) colors.onPrimaryContainer else colors.onSurface
    val caption = if (note.pinned) ink else colors.onSurfaceVariant
    Box(
        modifier.fillMaxWidth().clip(shape)
            .background(if (note.pinned) colors.primaryContainer else colors.surface).clickable(onClick = open),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    note.title.ifBlank { stringResource(R.string.untitled) },
                    Modifier.weight(1f).padding(end = 8.dp),
                    color = ink, fontSize = if (note.pinned) 18.sp else 17.sp,
                    fontWeight = if (note.pinned) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (note.pinned) Icon(painterResource(R.drawable.ic_pinned), null, Modifier.size(21.dp), tint = ink)
                else Text(timestamp(note.updatedAt), color = caption, fontSize = 12.sp)
            }
            if (note.locked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(15.dp), tint = caption)
                    Text(stringResource(R.string.locked), Modifier.padding(start = 6.dp), color = caption, fontSize = 14.sp)
                }
            } else if (note.text.isNotBlank()) {
                Text(
                    note.text.take(280).replace('\n', ' '), color = caption,
                    fontSize = if (note.pinned) 15.sp else 14.sp, lineHeight = 21.sp,
                    maxLines = if (note.pinned) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (note.pinned) Text(timestamp(note.updatedAt), color = ink, fontSize = 12.sp)
        }
        if (note.pinned) {
            Box(Modifier.align(Alignment.BottomEnd).size(24.dp)
                .background(colors.tertiaryContainer, RoundedCornerShape(topStart = 10.dp)))
        }
    }
}

private val foldedPaper = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = with(density) { 20.dp.toPx() }
        val fold = with(density) { 24.dp.toPx() }
        return Outline.Generic(Path().apply {
            moveTo(r, 0f)
            lineTo(w - r, 0f)
            quadraticTo(w, 0f, w, r)
            lineTo(w, h - fold)
            lineTo(w - fold, h)
            lineTo(r, h)
            quadraticTo(0f, h, 0f, h - r)
            lineTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            close()
        })
    }
}

@Composable
internal fun timestamp(millis: Long, full: Boolean = false): String {
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val pattern = when {
        full -> "d MMMM, H:mm"
        date.toLocalDate() == today -> "H:mm"
        date.toLocalDate() == today.minusDays(1) -> return stringResource(R.string.yesterday)
        date.year == today.year -> "d MMM"
        else -> "d MMM yyyy"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern))
}
