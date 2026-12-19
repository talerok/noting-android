package com.artem.noting.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import com.artem.noting.domain.Body
import com.artem.noting.domain.Note
import com.artem.noting.domain.NoteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class PublicHeading(val id: String, val title: String, val pinned: Boolean)

@Entity(tableName = "notes")
internal data class Row(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val combined: String?,
    val salt: String?,
    val iv: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Long,
    val pinned: Boolean,
    val deletedAt: Long?,
) {
    fun note() = Note(
        id, title,
        combined?.let { Body.Protected(it, checkNotNull(salt), checkNotNull(iv)) } ?: Body.Text(content),
        createdAt, updatedAt, version, pinned, deletedAt,
    )
}

private fun Note.row(): Row {
    val secret = body as? Body.Protected
    return Row(
        id, title, text, secret?.combined, secret?.salt, secret?.iv,
        createdAt, updatedAt, version, pinned, deletedAt,
    )
}

@Dao
internal interface NotesDao {
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY pinned DESC, updatedAt DESC, id")
    fun observe(): Flow<List<Row>>

    @Query(
        """
        SELECT id, title, pinned FROM notes
        WHERE deletedAt IS NULL AND combined IS NULL
        ORDER BY pinned DESC, updatedAt DESC, id LIMIT 5
        """,
    )
    fun headings(): Flow<List<PublicHeading>>

    @Query("SELECT * FROM notes")
    suspend fun snapshot(): List<Row>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun find(id: String): Row?

    @Query("DELETE FROM notes WHERE id = :id AND deletedAt IS NOT NULL")
    suspend fun forgetDeletion(id: String)

    @Upsert
    suspend fun put(row: Row)

    @Transaction
    suspend fun replace(expected: Row?, next: Row): Boolean {
        if (find(next.id) != expected) return false
        put(next)
        return true
    }
}

@Database(entities = [Row::class], version = 1)
internal abstract class NotesDatabase : RoomDatabase() {
    abstract fun notes(): NotesDao
}

class RoomNotes(context: Context) : NoteRepository {
    private val dao = Room.databaseBuilder(
        context.applicationContext, NotesDatabase::class.java, "noting.db",
    ).build().notes()

    val headings = dao.headings().distinctUntilChanged()
    override val visible = dao.observe().map { rows -> rows.map(Row::note) }
    override suspend fun find(id: String) = dao.find(id)?.note()
    override suspend fun snapshot() = dao.snapshot().map(Row::note)
    override suspend fun forgetDeletion(id: String) = dao.forgetDeletion(id)
    override suspend fun compareAndSet(expected: Note?, replacement: Note) =
        dao.replace(expected?.row(), replacement.row())
}
