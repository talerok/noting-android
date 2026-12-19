package com.artem.noting

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import com.artem.noting.data.crypto.SwiftNoteCipher
import com.artem.noting.data.local.RoomNotes
import com.artem.noting.data.sync.DropboxAccount
import com.artem.noting.domain.NoteCipher
import com.artem.noting.domain.NoteRepository
import com.artem.noting.ui.ThemeMode
import com.artem.noting.widget.NotesWidget
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class NotingApp : Application() {
    private val database by lazy { RoomNotes(this) }
    val notes: NoteRepository get() = database
    val headings get() = database.headings
    val cipher: NoteCipher by lazy { SwiftNoteCipher() }
    val account by lazy { DropboxAccount(this) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val sync by lazy { SyncController(account, notes, scope) }
    private val preferences by lazy { getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    val theme by lazy {
        MutableStateFlow(ThemeMode.entries.firstOrNull {
            it.name == preferences.getString("theme", null)
        } ?: ThemeMode.System)
    }

    fun selectTheme(mode: ThemeMode) {
        preferences.edit { putString("theme", mode.name) }
        theme.value = mode
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch(Dispatchers.IO) {
            headings.catch { emit(emptyList()) }.collect { NotesWidget.update(this@NotingApp, it) }
        }
    }
}
