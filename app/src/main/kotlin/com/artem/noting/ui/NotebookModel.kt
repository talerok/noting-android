package com.artem.noting.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artem.noting.SyncController
import com.artem.noting.R
import com.artem.noting.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// In-memory only. Protected text must never enter a saved-state Bundle.
class EditorFields(title: String, text: String) {
    val title = TextFieldState(title)
    val body = TextFieldState(text)
}

sealed interface Page {
    data object Library : Page
    data object Settings : Page
    data class Editor(
        val original: Note,
        val isNew: Boolean,
        val title: String = original.title,
        val text: String = original.text,
        val fields: EditorFields = EditorFields(title, text),
        val pinned: Boolean = original.pinned,
        val locked: Boolean = original.locked,
        val recovery: Body.Protected? = null,
        val dirty: Boolean = false,
        val error: Int? = null,
    ) : Page
}

data class Library(val notes: List<Note> = emptyList(), val loading: Boolean = true, val failed: Boolean = false)

class NotebookModel(
    private val notes: NoteRepository,
    private val cipher: NoteCipher,
    val sync: SyncController,
    private val applicationScope: CoroutineScope,
) : ViewModel() {
    private val save = SaveNote(notes)
    private val writes = Mutex()
    private var pending: Job? = null
    private var session: NoteCipher.Session? = null
    private val recoveries = mutableMapOf<String, Page.Editor>()
    private val current = MutableStateFlow<Page>(Page.Library)
    val page = current.asStateFlow()
    val query = TextFieldState()
    val focusSearch = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val library = combine(notes.visible, snapshotFlow { query.text.toString() }) { all, term ->
        val search = term.trim()
        Library(if (search.isEmpty()) all else all.filter { it.matches(search) }, loading = false)
    }.catch { emit(Library(loading = false, failed = true)) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), Library())

    private val editor get() = current.value as? Page.Editor

    fun settings() = navigate { Page.Settings }
    fun newNote() = navigate { Page.Editor(Note.new(System.currentTimeMillis()), true) }
    fun open(id: String) = navigate {
        recoveries[id] ?: notes.find(id)?.takeIf { it.deletedAt == null }
            ?.let { Page.Editor(it, false) } ?: Page.Library
    }

    fun home(search: Boolean = false) = navigate {
        if (search) query.clearText()
        focusSearch.value = search
        Page.Library
    }

    private fun navigate(destination: suspend () -> Page) = exclusive {
        persist()
        editor?.takeIf { it.recovery != null }?.let { recoveries[it.original.id] = it }
        val next = destination()
        session = null
        current.value = next
    }

    fun edit(pinned: Boolean? = null) {
        val old = editor ?: return
        if (old.locked || busy.value) return
        val title = old.fields.title.text.toString()
        val text = old.fields.body.text.toString()
        if (pinned == null && title == old.title && text == old.text) return
        current.value = old.copy(
            title = title, text = text, pinned = pinned ?: old.pinned,
            dirty = true, error = null,
        )
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(350)
            flush()
        }
    }

    fun flush() {
        if (editor == null) return
        pending?.cancel()
        // Once started, a write must finish even if the activity is destroyed.
        applicationScope.launch { guarded { persist() } }
    }

    fun onBackground() {
        if (editor == null) return
        pending?.cancel()
        applicationScope.launch {
            guarded { persist() }
            val key = session ?: return@launch
            val draft = editor ?: return@launch
            if (draft.error != null && draft.dirty) {
                // A failed save must neither expose text on resume nor discard unsaved edits.
                val recovery = key.seal(draft.fields.body.text.toString())
                current.value = draft.copy(
                    text = "", fields = EditorFields(draft.title, ""), locked = true,
                    recovery = recovery,
                )
                session = null
            } else lock()
        }
    }

    fun unlock(password: CharArray) = exclusive {
        val old = editor ?: return@exclusive
        try {
            val result = withContext(Dispatchers.Default) {
                cipher.unlock(password, old.recovery ?: old.original.body as Body.Protected)
            }
            recoveries.remove(old.original.id)
            session = result.first
            current.value = old.copy(
                text = result.second, fields = EditorFields(old.title, result.second),
                locked = false, recovery = null, error = if (old.recovery != null) R.string.save_error else null,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            current.value = old.copy(error = R.string.wrong_password)
        } finally {
            password.fill(' ')
        }
    }

    fun protect(password: CharArray?) = exclusive {
        if (editor?.locked != false) return@exclusive
        val next = try {
            password?.let { withContext(Dispatchers.Default) { cipher.create(it) } }
        } finally {
            password?.fill(' ')
        }
        persist(key = next, force = true)
        session = next
        if (next != null) lock()
    }

    fun lockNow() = exclusive {
        persist()
        lock()
    }

    private fun lock() {
        session = null
        editor?.let { current.value = Page.Editor(it.original, false) }
    }

    fun delete() = exclusive {
        val old = editor ?: return@exclusive
        if (!old.isNew) {
            save(old.original, old.original, delete = true)
            recoveries.remove(old.original.id)
            sync.schedule(300)
        }
        session = null
        current.value = Page.Library
    }

    fun saveCopy() = exclusive {
        val old = editor ?: return@exclusive
        if (old.locked) return@exclusive
        val copy = Note.new(System.currentTimeMillis())
        val text = old.fields.body.text.toString()
        val key = session
        val body = withContext(Dispatchers.Default) { key?.seal(text) ?: Body.Text(text) }
        val saved = save(null, copy.copy(title = old.fields.title.text.toString(), body = body, pinned = old.pinned))
        current.value = old.copy(original = saved, isNew = false, dirty = false, error = null)
        sync.schedule(3_000)
    }

    private suspend fun persist(key: NoteCipher.Session? = session, force: Boolean = false) {
        val start = editor ?: return
        if (start.locked) return
        check(key != null || !start.original.locked || force)
        val draft = start.copy(title = start.fields.title.text.toString(), text = start.fields.body.text.toString())
        if (!draft.dirty && draft == start && !force) return
        if (draft.isNew && draft.title.isBlank() && draft.text.isBlank() && !force) return
        val body = withContext(Dispatchers.Default) {
            key?.seal(draft.text) ?: Body.Text(draft.text)
        }
        val updated = draft.original.copy(title = draft.title, body = body, pinned = draft.pinned)
        val saved = save(draft.original.takeUnless { draft.isNew }, updated)
        // The text field stays responsive during I/O. Preserve any newer keystrokes.
        val latest = editor ?: return
        val title = latest.fields.title.text.toString()
        val text = latest.fields.body.text.toString()
        current.value = latest.copy(
            original = saved, isNew = false, error = null,
            title = title, text = text,
            dirty = title != draft.title || text != draft.text || latest.pinned != draft.pinned,
        )
        sync.schedule(3_000)
    }

    private fun exclusive(action: suspend () -> Unit) {
        if (busy.value) return
        pending?.cancel()
        busy.value = true
        applicationScope.launch {
            try {
                guarded(action)
            } finally {
                busy.value = false
            }
        }
    }

    private suspend fun guarded(action: suspend () -> Unit) = writes.withLock {
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ConcurrentEdit) {
            editor?.let { current.value = it.copy(error = R.string.conflict) }
        } catch (_: Exception) {
            editor?.let { current.value = it.copy(error = R.string.save_error) }
        }
    }
}
