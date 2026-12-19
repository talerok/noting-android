package com.artem.noting.ui

import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artem.noting.R
import com.artem.noting.SyncController
import com.artem.noting.SyncStatus
import com.artem.noting.widget.NotesWidget
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SettingsScreen(theme: ThemeMode, select: (ThemeMode) -> Unit, sync: SyncController, back: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Action(R.drawable.ic_back, R.string.back, click = back)
        Text(stringResource(R.string.settings), Modifier.padding(top = 16.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Section(R.string.appearance)
        Surface(shape = RoundedCornerShape(20.dp)) {
            Row(Modifier.fillMaxWidth().padding(6.dp).selectableGroup()) {
                ThemeMode.entries.forEach { item ->
                    val active = item == theme
                    Surface(
                        color = if (active) colors.primaryContainer else colors.surface,
                        shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            Modifier.selectable(active, role = Role.RadioButton) { select(item) }.padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(painterResource(item.icon), null)
                            Text(stringResource(item.title), Modifier.padding(top = 6.dp), fontSize = 14.sp)
                        }
                    }
                }
            }
        }
        Section(R.string.sync)
        DropboxSettings(sync)
        Section(R.string.widget)
        Surface(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.widget_desc), color = colors.onSurfaceVariant)
                TextButton(onClick = {
                    val manager = AppWidgetManager.getInstance(context)
                    val component = ComponentName(context, NotesWidget::class.java)
                    if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(component, null, null)) {
                        Toast.makeText(context, R.string.widget_hint, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.widget_add)) }
            }
        }
    }
}

@Composable
private fun DropboxSettings(sync: SyncController) {
    val status by sync.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val running = status == SyncStatus.Running
    Surface(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_cloud), null, tint = colors.primary)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Dropbox", fontWeight = FontWeight.Medium)
                    val description = when (val state = status) {
                        SyncStatus.Running -> stringResource(R.string.syncing)
                        SyncStatus.Synced -> stringResource(
                            R.string.synced, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sync.lastSuccess)),
                        )
                        is SyncStatus.Error -> state.httpStatus?.let { stringResource(state.message, it) }
                            ?: stringResource(state.message)
                        SyncStatus.Pending -> stringResource(R.string.pending)
                        else -> stringResource(R.string.local)
                    }
                    Text(description, color = colors.onSurfaceVariant, fontSize = 14.sp)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            if (sync.connected) {
                TextButton(enabled = !running, onClick = { sync.schedule() }) {
                    Icon(painterResource(R.drawable.ic_sync), null)
                    Text(stringResource(R.string.sync_now), Modifier.padding(start = 12.dp))
                }
                TextButton(enabled = !running, onClick = sync::disconnect) {
                    Text(stringResource(R.string.disconnect), color = colors.error)
                }
            } else {
                TextButton(enabled = !running, onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, sync.startAuthorization().toUri())
                    try {
                        context.startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                        sync.cancelAuthorization()
                        Toast.makeText(context, R.string.browser_error, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.connect)) }
            }
        }
    }
    if (status == SyncStatus.Authorizing || status == SyncStatus.InvalidCode) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = sync::cancelAuthorization,
            title = { Text(stringResource(R.string.connect)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.authorize))
                    OutlinedTextField(code, { code = it }, label = { Text(stringResource(R.string.code)) }, singleLine = true)
                    if (status == SyncStatus.InvalidCode) Text(stringResource(R.string.invalid_code), color = colors.error)
                }
            },
            confirmButton = {
                TextButton(enabled = code.isNotBlank(), onClick = { sync.connect(code) }) {
                    Text(stringResource(R.string.connect))
                }
            },
            dismissButton = {
                TextButton(onClick = sync::cancelAuthorization) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
