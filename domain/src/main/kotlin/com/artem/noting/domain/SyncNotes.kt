package com.artem.noting.domain

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class Manifest(
    val hashes: Map<String, String> = emptyMap(),
    val deleted: Set<String> = emptySet(),
)

class MissingRemoteNotes : Exception()

data class Revision<T>(val value: T, val revision: String)

interface RemoteNotes {
    suspend fun manifest(): Revision<Manifest>?
    suspend fun publish(manifest: Manifest, expectedRevision: String?)
    suspend fun download(id: String): Revision<Note>?
    suspend fun upload(note: Note, expectedRevision: String?)
    suspend fun delete(id: String, expectedRevision: String)
    fun hash(note: Note): String
    fun matches(note: Note, digest: String) = hash(note) == digest
}

/** Swift-compatible ordering. All writes use the revision that was actually read. */
class SyncNotes(private val local: NoteRepository, private val remote: RemoteNotes) {
    suspend operator fun invoke() {
        val head = remote.manifest()
        val before = head?.value ?: Manifest()
        val hashes = before.hashes.toMutableMap()
        val deleted = before.deleted.toMutableSet()
        val notes = local.snapshot().associateBy(Note::id)
        val removals = mutableMapOf<String, String>()
        var missingFiles = false

        for (id in notes.keys + hashes.keys) {
            currentCoroutineContext().ensureActive()
            val note = notes[id]
            when {
                id in deleted || note?.deletedAt != null -> {
                    if (note != null && note.deletedAt == null) {
                        SaveNote(local)(note, note, delete = true)
                    }
                    // Retry interrupted cleanup even when the tombstone is already published.
                    if (note != null || id in hashes) {
                        remote.download(id)?.let { removals[id] = it.revision }
                    }
                    hashes.remove(id)
                    deleted.add(id)
                }
                note != null && hashes[id]?.let { remote.matches(note, it) } == true -> continue
                else -> {
                    val file = remote.download(id)
                    val incoming = file?.value
                    require(incoming == null || incoming.id == id)
                    if (note != null && (incoming == null || note.newerThan(incoming))) {
                        remote.upload(note, file?.revision)
                        hashes[id] = remote.hash(note)
                    } else if (incoming != null) {
                        if (note != incoming && !local.compareAndSet(note, incoming)) throw ConcurrentEdit()
                        hashes[id] = remote.hash(incoming)
                    } else {
                        // A stale manifest must not block other notes or erase the missing entry.
                        missingFiles = true
                    }
                }
            }
        }
        val after = Manifest(hashes, deleted)
        if (after != before) remote.publish(after, head?.revision)
        for (id in (notes.keys + removals.keys).intersect(deleted)) {
            removals[id]?.let { remote.delete(id, it) }
            local.forgetDeletion(id)
        }
        if (missingFiles) throw MissingRemoteNotes()
    }
}
