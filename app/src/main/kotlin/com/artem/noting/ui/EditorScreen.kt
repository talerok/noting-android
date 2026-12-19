package com.artem.noting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artem.noting.R

private enum class Prompt { Delete, Password, Remove }

@Composable
internal fun EditorScreen(editor: Page.Editor, model: NotebookModel) {
    var menu by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    val busy by model.busy.collectAsStateWithLifecycle()
    val protected = editor.original.locked
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Action(R.drawable.ic_back, R.string.back) { model.home() }
            Spacer(Modifier.weight(1f))
            if (!editor.locked) {
                Action(
                    if (editor.pinned) R.drawable.ic_pinned else R.drawable.ic_pin,
                    if (editor.pinned) R.string.unpin else R.string.pin,
                    if (editor.pinned) colors.primary else colors.onSurface,
                ) { model.edit(pinned = !editor.pinned) }
                Action(R.drawable.ic_lock, if (protected) R.string.lock_now else R.string.set_password) {
                    if (protected) model.lockNow() else prompt = Prompt.Password
                }
            }
            Box {
                Action(R.drawable.ic_menu, R.string.more) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!editor.locked && protected) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.change_password)) },
                            onClick = { menu = false; prompt = Prompt.Password },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove_password)) },
                            onClick = { menu = false; prompt = Prompt.Remove },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete), color = colors.error) },
                        onClick = { menu = false; prompt = Prompt.Delete },
                    )
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (editor.locked) {
            Locked(editor, busy, model::unlock)
        } else {
            editor.error?.let { message ->
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text(stringResource(message), color = colors.error)
                    if (message == R.string.conflict) {
                        TextButton(onClick = model::saveCopy) { Text(stringResource(R.string.save_copy)) }
                    } else TextButton(onClick = model::flush) { Text(stringResource(R.string.retry)) }
                }
            }
            WritingArea(editor, model)
        }
    }

    val dismiss = { prompt = null }
    when (prompt) {
        Prompt.Delete -> Confirmation(R.string.confirm_delete, R.string.delete_info, R.string.delete, dismiss, model::delete)
        Prompt.Remove -> Confirmation(R.string.remove_password, R.string.remove_info, R.string.remove_password, dismiss) {
            model.protect(null)
        }
        Prompt.Password -> PasswordDialog(protected, dismiss, model::protect)
        null -> Unit
    }
}

@Composable
private fun WritingArea(editor: Page.Editor, model: NotebookModel) {
    val requester = remember { FocusRequester() }
    val busy by model.busy.collectAsStateWithLifecycle()
    LaunchedEffect(editor.fields) {
        if (editor.isNew) requester.requestFocus()
        snapshotFlow { editor.fields.title.text to editor.fields.body.text }.collect { model.edit() }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        BasicTextField(
            state = editor.fields.title, readOnly = busy,
            modifier = Modifier.fillMaxWidth().focusRequester(requester).testTag("title"),
            textStyle = TextStyle(colors.onSurface, 30.sp, FontWeight.Bold, letterSpacing = (-0.8).sp),
            lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            decorator = { field ->
                if (editor.fields.title.text.isEmpty()) Text(
                    stringResource(R.string.title), fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    color = colors.onSurfaceVariant,
                )
                field()
            },
        )
        val metadataStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
        Row(Modifier.padding(top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(timestamp(editor.original.updatedAt, true), style = metadataStyle)
            if (!editor.isNew && editor.error == null) {
                Spacer(Modifier.width(10.dp))
                if (!editor.dirty) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = colors.primary)
                Text(
                    stringResource(if (editor.dirty) R.string.saving else R.string.saved),
                    Modifier.padding(start = 4.dp), style = metadataStyle,
                )
            }
        }
        BasicTextField(
            state = editor.fields.body, readOnly = busy, modifier = Modifier.fillMaxSize().testTag("body"),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            cursorBrush = SolidColor(colors.primary), textStyle = TextStyle(colors.onSurface, 18.sp, lineHeight = 28.sp),
            decorator = { field ->
                Box {
                    if (editor.fields.body.text.isEmpty()) Text(stringResource(R.string.body), fontSize = 18.sp, color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
    }
}

@Composable
private fun Locked(editor: Page.Editor, busy: Boolean, unlock: (CharArray) -> Unit) {
    val password = remember { TextFieldState() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Illustration(R.drawable.ic_lock, editor.title.ifBlank { stringResource(R.string.untitled) }, R.string.unlock_hint)
        Spacer(Modifier.height(20.dp))
        PasswordInput(password, R.string.password)
        editor.error?.let { Text(stringResource(it), color = colors.error) }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { unlock(password.text.toString().toCharArray()); password.clearText() },
            enabled = password.text.isNotEmpty() && !busy,
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text(stringResource(R.string.unlock)) }
    }
}

@Composable
private fun PasswordInput(state: TextFieldState, label: Int) {
    BasicSecureTextField(
        state = state, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
            .padding(16.dp).testTag(if (label == R.string.password) "password" else "confirmation"),
        cursorBrush = SolidColor(colors.primary), textStyle = TextStyle(colors.onSurface, 16.sp),
        decorator = { field ->
            Box {
                if (state.text.isEmpty()) Text(stringResource(label), color = colors.onSurfaceVariant)
                field()
            }
        },
    )
}

@Composable
private fun PasswordDialog(protected: Boolean, dismiss: () -> Unit, save: (CharArray) -> Unit) {
    val password = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    var submitted by remember { mutableStateOf(false) }
    val mismatch = password.text.toString() != repeated.text.toString()
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (protected) R.string.change_password else R.string.set_password)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.protection_info))
                PasswordInput(password, R.string.password)
                PasswordInput(repeated, R.string.repeat_password)
                if (submitted && mismatch) Text(stringResource(R.string.mismatch), color = colors.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.text.isNotEmpty(),
                onClick = {
                    submitted = true
                    if (!mismatch) {
                        save(password.text.toString().toCharArray())
                        dismiss()
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Confirmation(title: Int, info: Int, action: Int, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(info)) },
        confirmButton = {
            TextButton(onClick = { dismiss(); confirm() }) { Text(stringResource(action), color = colors.error) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
