package com.artem.noting.data

import com.artem.noting.data.crypto.SwiftNoteCipher
import com.artem.noting.data.sync.DropboxFiles
import com.artem.noting.data.sync.DropboxTransport
import com.artem.noting.data.sync.Response
import com.artem.noting.data.sync.SyncJson
import com.artem.noting.data.sync.string
import com.artem.noting.domain.*
import java.security.MessageDigest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PwaInteropTest {
    private val codec = SyncJson()

    // Produced by noting-pwa d625680: createNote, encrypt, noteToDtoJson, sha256hex, manifestToJson.
    private val id = "c6701175-6899-4b23-8880-f1867e0d93e3"
    private val secretId = "3339f5c6-9242-405f-8293-328ebd5d2bd2"
    private val removed = "7b77f069-b936-4540-8039-a8a88e8d9603"
    private val plain = """{"content":"https://example.com/заметки","createdAt":"2026-12-19T12:24:23.552Z","id":"$id","isPinned":true,"title":"PWA / тест","updatedAt":"2026-12-19T12:24:23.552Z","version":1}"""
    private val encrypted = """{"content":"","createdAt":"2026-12-19T12:24:23.563Z","encryptedContent":"cc7P0EVbtf1Yrwc/tYQT6kzvuMkVKesJhagERpIoTiTUzFxUtpZaSTWY9ijoQfU=","id":"$secretId","isEncrypted":true,"iv":"cc7P0EVbtf1Yrwc/","salt":"GOnH/9P3Y8FfznhPmLQjCQ==","title":"Секрет","updatedAt":"2026-12-19T12:24:23.563Z","version":1}"""
    private val index = """{"deletedNoteIds":["$removed"],"noteHashes":{"$secretId":"f9bfb7bc0236913ac1263a4fd2ef19fb8533b4acddfb96616d3759b22514300d","$id":"7af7aef723b751eab59567f820dd3fa9f6327c9a6eeff4d710e5d6524ccc0513"},"updatedAt":"2026-12-19T12:24:23.552Z"}"""

    @Test fun importsPwaNotesAndPreservesWireHashes() {
        val manifest = codec.manifest(index)
        assertEquals(setOf(removed.uppercase()), manifest.deleted)
        for (json in listOf(plain, encrypted)) {
            val note = codec.note(json)
            assertEquals(json, codec.encode(note))
            assertEquals(manifest.hashes.getValue(note.id), codec.hash(note))
        }
        val secret = codec.note(encrypted).body as Body.Protected
        assertEquals("Текст из PWA", SwiftNoteCipher().unlock("тест🔑".toCharArray(), secret).second)
    }

    @Test fun acceptsLowercaseEvenWhenOnlyTheTombstoneCameFromPwa() {
        val input = """{"noteHashes":{},"deletedNoteIds":["$removed"]}"""
        assertEquals(setOf(removed.uppercase()), codec.manifest(input).deleted)
    }

    @Test fun acceptsPwaPayloadWhenManifestUsesUppercase() {
        codec.manifest(index.replace(id, id.uppercase()))
        assertEquals(id.uppercase(), codec.note(plain).id)
    }

    @Test fun pwaEditOfSwiftIdDoesNotTriggerRepublishing() {
        val json = plain.replace(id, id.uppercase())
        val hash = MessageDigest.getInstance("SHA-256").digest(json.encodeToByteArray()).toHexString()
        codec.manifest("""{"noteHashes":{"${id.uppercase()}":"$hash"}}""")
        assertEquals(hash, codec.hash(codec.note(json)))
    }

    @Test fun missingFileDoesNotPreventTheRemainingDownloads() {
        val local = Local()
        val cloud = Cloud()
        cloud.files.remove("/Noting/notes/$secretId.json")
        assertThrows(MissingRemoteNotes::class.java) {
            runBlocking { SyncNotes(local, DropboxFiles(cloud))() }
        }
        assertEquals(codec.note(plain), local.notes[id.uppercase()])
        assertEquals(index, cloud.files[cloud.manifest])
    }

    @Test fun syncPreservesPwaIdsThroughEditAndDeleteAndDoesNotReuploadOnRead() = runBlocking {
        val local = Local()
        val cloud = Cloud()
        suspend fun sync() = SyncNotes(local, DropboxFiles(cloud))()
        sync()
        assertEquals(setOf(id.uppercase(), secretId.uppercase()), local.notes.keys)
        assertEquals(index, cloud.files[cloud.manifest])
        cloud.requests.clear()
        sync()
        assertEquals(listOf("download ${cloud.manifest}"), cloud.requests)

        val before = local.notes.getValue(id.uppercase())
        val save = SaveNote(local) { before.updatedAt + 1000 }
        val edited = save(before, before.copy(title = "Android / edit"))
        sync()
        val uploaded = cloud.files.getValue("/Noting/notes/$id.json")
        assertEquals(edited, codec.note(uploaded))
        assertEquals(id, Json.parseToJsonElement(uploaded).jsonObject.string("id"))
        val updated = Json.parseToJsonElement(cloud.files.getValue(cloud.manifest)).jsonObject
        assertEquals(setOf(id, secretId), updated.getValue("noteHashes").jsonObject.keys)
        assertEquals(
            MessageDigest.getInstance("SHA-256").digest(uploaded.encodeToByteArray()).toHexString(),
            updated.getValue("noteHashes").jsonObject.string(id),
        )

        save(edited, edited, delete = true)
        sync()
        assertFalse("/Noting/notes/$id.json" in cloud.files)
        val deleted = Json.parseToJsonElement(cloud.files.getValue(cloud.manifest)).jsonObject
        assertEquals(setOf(removed, id), deleted.getValue("deletedNoteIds").jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertEquals(setOf(secretId), deleted.getValue("noteHashes").jsonObject.keys)
        assertEquals(encrypted, cloud.files.getValue("/Noting/notes/$secretId.json"))
    }

    @Test fun mixedCaseKeysReferenceOneLocalNote() = runBlocking {
        val cloud = Cloud()
        val local = Local()
        cloud.files[cloud.manifest] = index.replace(
            """"noteHashes":{""", """"noteHashes":{"${id.uppercase()}":"stale",""",
        )
        SyncNotes(local, DropboxFiles(cloud))()
        assertEquals(2, local.notes.size)
        assertEquals(1, cloud.requests.count { it.equals("download /Noting/notes/$id.json", true) })
        val note = local.notes.getValue(id.uppercase())
        SaveNote(local) { note.updatedAt + 1 }(note, note.copy(title = "Updated"))
        SyncNotes(local, DropboxFiles(cloud))()
        val actual = Json.parseToJsonElement(cloud.files.getValue("/Noting/notes/$id.json"))
        assertEquals(id, actual.jsonObject.string("id"))
    }

    @Test fun rejectsMalformedIdsBeforeUsingThemAsPaths() {
        assertThrows(IllegalArgumentException::class.java) {
            codec.manifest(index.replace(id, "../invalid"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            codec.note(plain.replace(id, "1-1-1-1-1"))
        }
    }

    private class Local : NoteRepository {
        val notes = mutableMapOf<String, Note>()
        override val visible get() = flowOf(notes.values.filter { it.deletedAt == null })
        override suspend fun find(id: String) = notes[id]
        override suspend fun snapshot() = notes.values.toList()
        override suspend fun forgetDeletion(id: String) { notes.remove(id) }
        override suspend fun compareAndSet(expected: Note?, replacement: Note): Boolean {
            if (notes[replacement.id] != expected) return false
            notes[replacement.id] = replacement
            return true
        }
    }

    private inner class Cloud : DropboxTransport {
        val manifest = "/Noting/manifest.json"
        val files = sortedMapOf(
            String.CASE_INSENSITIVE_ORDER,
            manifest to index,
            "/Noting/notes/$id.json" to plain,
            "/Noting/notes/$secretId.json" to encrypted,
        )
        val requests = mutableListOf<String>()

        override suspend fun send(url: String, type: String?, body: String, argument: JsonObject?): Response {
            val method = url.substringAfterLast('/')
            val args = argument ?: Json.parseToJsonElement(body).jsonObject
            val path = args.string("path")
            requests += "$method $path"
            when (method) {
                "download" -> {
                    assertNull(type)
                    assertTrue(body.isEmpty())
                    val contents = files[path] ?: return Response(409, """{"error_summary":"path/not_found/"}""", null)
                    return Response(200, contents, """{"rev":"r1"}""")
                }
                "upload" -> {
                    assertEquals("application/octet-stream", type)
                    assertEquals("r1", args.getValue("mode").jsonObject.string("update"))
                    files[path] = body
                }
                "delete_v2" -> {
                    assertEquals("r1", args.string("parent_rev"))
                    files.remove(path)
                }
                else -> error("Unexpected API call: $method")
            }
            return Response(200, "{}", null)
        }
    }
}
