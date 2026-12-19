package com.artem.noting

import com.artem.noting.data.sync.DropboxAccount
import com.artem.noting.domain.NoteRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SyncStatus { Local, Pending, Running, Synced, Error, Authorizing, InvalidCode }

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
        } catch (_: Exception) {
            status.value = if (connected) SyncStatus.Error else SyncStatus.InvalidCode
        }
    }
}
