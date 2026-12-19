package com.artem.noting.domain

import java.util.UUID
import kotlinx.coroutines.flow.Flow

sealed interface Body {
    data class Text(val value: String) : Body
    data class Protected(val combined: String, val salt: String, val iv: String) : Body
}

data class Note(
    val id: String,
    val title: String,
    val body: Body,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Long,
    val pinned: Boolean = false,
    val deletedAt: Long? = null,
) {
    init {
        require(UUID.fromString(id).toString().uppercase() == id)
        require(version > 0)
    }

    val locked get() = body is Body.Protected
    val text get() = (body as? Body.Text)?.value.orEmpty()

    fun matches(query: String): Boolean =
        deletedAt == null && (title.contains(query, true) || text.contains(query, true))

    fun newerThan(other: Note): Boolean =
        version > other.version || (version == other.version && updatedAt > other.updatedAt)

    companion object {
        fun new(now: Long) = Note(
            UUID.randomUUID().toString().uppercase(), "", Body.Text(""), now, now, 1,
        )
    }
}

interface NoteRepository {
    val visible: Flow<List<Note>>
    suspend fun find(id: String): Note?
    suspend fun snapshot(): List<Note>
    suspend fun forgetDeletion(id: String)

    /** An absent expected value means insert only. Never replace a concurrent edit. */
    suspend fun compareAndSet(expected: Note?, replacement: Note): Boolean
}

class ConcurrentEdit : Exception()

class SaveNote(
    private val repository: NoteRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend operator fun invoke(previous: Note?, draft: Note, delete: Boolean = false): Note {
        require(previous == null || previous.id == draft.id && previous.deletedAt == null)
        if (!delete && previous == draft) return draft
        val time = now()
        val next = draft.copy(
            version = (previous?.version ?: 0) + 1,
            updatedAt = time,
            deletedAt = if (delete) time else null,
            // A deletion needs only its identity and revision to propagate.
            title = if (delete) "" else draft.title,
            body = if (delete) Body.Text("") else draft.body,
        )
        if (!repository.compareAndSet(previous, next)) throw ConcurrentEdit()
        return next
    }
}
