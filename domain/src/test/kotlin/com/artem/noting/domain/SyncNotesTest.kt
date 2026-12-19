package com.artem.noting.domain

import java.io.IOException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SyncNotesTest {
    private val first = Note.new(10).copy(title = "local")
    private val local = Local(first)
    private val remote = Remote()
    private val sync = SyncNotes(local, remote)

    @Test fun uploadsOnceAndDoesNotDownloadMatchingHashes() = runBlocking {
        sync()
        assertEquals(first, remote.file)
        assertEquals(remote.hash(first), remote.head?.value?.hashes?.get(first.id))
        val operations = remote.operations
        sync()
        assertEquals(operations, remote.operations)
    }

    @Test fun higherVersionWinsEvenWithEarlierTimestamp() = runBlocking {
        val newer = first.copy(title = "other", updatedAt = 1, version = 2)
        remote.seed(newer)
        sync()
        assertEquals(newer, local.note)
        assertEquals(newer, remote.file)
    }

    @Test fun equalVersionUsesTimestampAndUploadsConditionally() = runBlocking {
        remote.seed(first.copy(updatedAt = 1))
        sync()
        assertEquals(first, remote.file)
    }

    @Test fun doesNotOverwriteAnEditMadeDuringDownload() {
        val concurrent = first.copy(title = "keystroke", version = 2)
        remote.seed(first.copy(title = "remote", version = 3))
        remote.onRead = { local.note = concurrent }
        assertThrows(ConcurrentEdit::class.java) { runBlocking { sync() } }
        assertEquals(concurrent, local.note)
        assertEquals("remote", remote.file?.title)
    }

    @Test fun remoteDeletionPreventsResurrection() = runBlocking {
        remote.head = Revision(Manifest(deleted = setOf(first.id)), "r1")
        sync()
        assertNull(local.note)
        assertNull(remote.file)
        assertTrue(first.id in remote.head!!.value.deleted)
    }

    @Test fun interruptedDeleteRetriesAfterTombstoneIsPublished() {
        remote.seed(first)
        runBlocking { SaveNote(local) { 20 }(first, first, delete = true) }
        assertEquals("", local.note?.title)
        remote.failDelete = true
        assertThrows(IOException::class.java) { runBlocking { sync() } }
        assertTrue(first.id in remote.head!!.value.deleted)
        assertNotNull(local.note?.deletedAt)
        remote.failDelete = false
        runBlocking { sync() }
        assertNull(remote.file)
        assertNull(local.note)
    }

    @Test fun saveRejectsStaleRevision() {
        runBlocking { SaveNote(local) { 30 }(first, first.copy(pinned = true)) }
        assertThrows(ConcurrentEdit::class.java) {
            runBlocking { SaveNote(local)(first, first.copy(title = "stale")) }
        }
        assertTrue(local.note!!.pinned)
        assertEquals(2L, local.note!!.version)
    }

    private class Local(var note: Note?) : NoteRepository {
        override val visible get() = flowOf(listOfNotNull(note).filter { it.deletedAt == null })
        override suspend fun find(id: String) = note?.takeIf { it.id == id }
        override suspend fun snapshot() = listOfNotNull(note)
        override suspend fun forgetDeletion(id: String) {
            if (find(id)?.deletedAt != null) note = null
        }
        override suspend fun compareAndSet(expected: Note?, replacement: Note): Boolean {
            if (note != expected) return false
            note = replacement
            return true
        }
    }

    private class Remote : RemoteNotes {
        var file: Note? = null
        var head: Revision<Manifest>? = null
        var operations = 0
        var failDelete = false
        var onRead: () -> Unit = {}

        fun seed(note: Note) {
            file = note
            head = Revision(Manifest(mapOf(note.id to hash(note))), "r1")
        }

        override fun hash(note: Note) = note.hashCode().toString()
        override suspend fun manifest() = head
        override suspend fun publish(manifest: Manifest, expectedRevision: String?) {
            assertEquals(head?.revision, expectedRevision)
            head = Revision(manifest, "r${++operations}")
        }

        override suspend fun download(id: String): Revision<Note>? {
            operations++
            onRead()
            return file?.let { Revision(it, "rev") }
        }

        override suspend fun upload(note: Note, expectedRevision: String?) {
            assertEquals(if (file == null) null else "rev", expectedRevision)
            operations++
            file = note
        }

        override suspend fun delete(id: String, expectedRevision: String) {
            assertEquals("rev", expectedRevision)
            if (failDelete) throw IOException()
            file = null
        }
    }
}
