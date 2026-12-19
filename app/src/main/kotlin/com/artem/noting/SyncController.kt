package com.artem.noting

import com.artem.noting.data.sync.DropboxAccount
import com.artem.noting.data.sync.DropboxHttpException
import com.artem.noting.domain.ConcurrentEdit
import com.artem.noting.domain.MissingRemoteNotes
import com.artem.noting.domain.NoteRepository
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.format.DateTimeParseException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface SyncStatus {
    data object Local : SyncStatus
    data object Pending : SyncStatus
    data object Running : SyncStatus
    data object Synced : SyncStatus
    data object Authorizing : SyncStatus
    data object InvalidCode : SyncStatus
    data class Error(val message: Int, val httpStatus: Int? = null) : SyncStatus
}

// Never expose exception messages, response bodies, tokens or note contents to the UI.
internal fun syncError(error: Exception): SyncStatus.Error = when (error) {
    is DropboxHttpException -> when {
        error.status == 401 || error.tokenRequest && error.status == 400 -> SyncStatus.Error(R.string.sync_auth)
        error.status == 409 -> SyncStatus.Error(R.string.sync_conflict)
        else -> SyncStatus.Error(R.string.sync_http, error.status)
    }
    is ConcurrentEdit -> SyncStatus.Error(R.string.sync_conflict)
    is MissingRemoteNotes -> SyncStatus.Error(R.string.sync_missing)
    is GeneralSecurityException -> SyncStatus.Error(R.string.sync_auth)
    is IOException -> SyncStatus.Error(R.string.sync_network)
    is IllegalArgumentException, is NoSuchElementException, is DateTimeParseException ->
        SyncStatus.Error(R.string.sync_format)
    else -> SyncStatus.Error(R.string.sync_error)
}

class SyncController(
    private val account: DropboxAccount,
    private val notes: NoteRepository,
    private val scope: CoroutineScope,
) {
    private val status = MutableStateFlow(if (account.connected) SyncStatus.Pending else SyncStatus.Local)
    val state = status.asStateFlow()
    val connected get() = account.connected
    var lastSuccess = 0L
        private set
    private val gate = Mutex()
    private var scheduled: Job? = null

    fun schedule(delayMillis: Long = 0) {
        if (!connected) return
        scheduled?.cancel()
        if (!gate.isLocked) status.value = SyncStatus.Pending
        scheduled = scope.launch(start = CoroutineStart.LAZY) {
            delay(delayMillis)
            gate.withLock {
                if (!connected) return@launch
                scheduled = null
                execute { account.sync(notes) }
            }
        }
        // Main.immediate can run until the first suspension before launch returns.
        // Assign the pending job first so a new edit never cancels an active transfer.
        scheduled?.start()
    }

    fun startAuthorization() = account.startAuthorization().also { status.value = SyncStatus.Authorizing }
    fun cancelAuthorization() { status.value = SyncStatus.Local }

    fun connect(code: String) {
        scope.launch {
            gate.withLock {
                execute {
                    account.connect(code)
                    account.sync(notes)
                }
            }
        }
    }

    fun disconnect() {
        scheduled?.cancel()
        scope.launch {
            gate.withLock {
                execute { account.disconnect() }
            }
        }
    }

    private suspend fun execute(action: suspend () -> Unit) {
        status.value = SyncStatus.Running
        try {
            action()
            lastSuccess = System.currentTimeMillis()
            status.value = if (connected) SyncStatus.Synced else SyncStatus.Local
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            status.value = if (connected) syncError(error) else SyncStatus.InvalidCode
        }
    }
}
