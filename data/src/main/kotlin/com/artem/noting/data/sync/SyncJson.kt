package com.artem.noting.data.sync

import com.artem.noting.domain.Body
import com.artem.noting.domain.Manifest
import com.artem.noting.domain.Note
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID
import kotlinx.serialization.json.*

/**
 * One instance per sync. Keep the local UUID canonical, but retain the spellings used in
 * Dropbox so a PWA client can still find its keys after Android publishes a change.
 */
internal class SyncJson {
    private var spellings: Map<String, List<String>> = emptyMap()
    private var originalHashes: Map<String, String> = emptyMap()
    private val payloadIds = mutableMapOf<String, String>()

    private fun canonical(id: String): String {
        val uuid = UUID.fromString(id).toString()
        require(uuid.equals(id, ignoreCase = true))
        return uuid.uppercase()
    }

    private fun aliases(id: String) = spellings[id] ?: listOf(id)

    fun remoteId(id: String) = payloadIds[id] ?: spellings[id]?.first() ?: id

    // Two manifest keys can point to just one file. Re-read it if the clients disagree.
    fun consistent(id: String): Boolean {
        val ids = spellings[id] ?: return true
        return ids.size == 1 || ids.all { originalHashes[it] == originalHashes[ids.first()] }
    }

    private val date = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    private fun Long.iso() = date.format(Instant.ofEpochMilli(this))
    private fun String.millis() = Instant.parse(this).toEpochMilli()

    private fun json(note: Note, wireId: String) = with(note) {
        val secret = body as? Body.Protected
        buildJsonObject {
            put("content", text)
            put("createdAt", createdAt.iso())
            deletedAt?.let { put("deletedAt", it.iso()) }
            secret?.let { put("encryptedContent", it.combined) }
            put("id", wireId)
            if (locked) put("isEncrypted", true)
            if (pinned) put("isPinned", true)
            secret?.let {
                put("iv", it.iv)
                put("salt", it.salt)
            }
            put("title", title)
            put("updatedAt", updatedAt.iso())
            put("version", version)
        }.toString()
    }

    // Swift escapes slashes, JSON.stringify does not. Either client can edit either ID.
    // Prefer the existing bytes if they match, including for URLs and Base64 ciphertext.
    private fun serialized(note: Note): Pair<String, String> {
        val id = remoteId(note.id)
        val plain = json(note, id)
        val swift = plain.replace("/", "\\/")
        val preferred = if (id == note.id) swift else plain
        val digest = sha256(preferred)
        val expected = originalHashes[id]
        if (plain != swift && expected != null && digest != expected) {
            val alternative = if (preferred == swift) plain else swift
            if (sha256(alternative) == expected) return alternative to expected
        }
        return preferred to digest
    }

    fun encode(note: Note) = serialized(note).first
    fun hash(note: Note) = serialized(note).second

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.encodeToByteArray()).toHexString()

    fun note(json: String): Note = with(Json.parseToJsonElement(json).jsonObject) {
        val body = if (get("isEncrypted")?.jsonPrimitive?.boolean == true) {
            Body.Protected(string("encryptedContent"), string("salt"), string("iv"))
        } else {
            require("encryptedContent" !in this)
            Body.Text(string("content"))
        }
        val rawId = string("id")
        val id = canonical(rawId)
        if (id !in spellings || rawId in aliases(id)) payloadIds[id] = rawId
        Note(
            id = id, title = string("title"), body = body,
            createdAt = string("createdAt").millis(), updatedAt = string("updatedAt").millis(),
            version = getValue("version").jsonPrimitive.long,
            pinned = get("isPinned")?.jsonPrimitive?.boolean ?: false,
            deletedAt = get("deletedAt")?.jsonPrimitive?.contentOrNull?.millis(),
        )
    }

    fun manifest(json: String): Manifest = with(Json.parseToJsonElement(json).jsonObject) {
        val hashes = getValue("noteHashes").jsonObject.mapValues { it.value.jsonPrimitive.content }
        val deleted = get("deletedNoteIds")?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        payloadIds.clear()
        spellings = (hashes.keys + deleted).groupBy(::canonical)
        originalHashes = hashes
        Manifest(
            hashes.keys.map(::canonical).associateWith { hashes.getValue(remoteId(it)) },
            deleted.mapTo(mutableSetOf(), ::canonical),
        )
    }

    fun encode(manifest: Manifest) = buildJsonObject {
        putJsonArray("deletedNoteIds") { manifest.deleted.flatMap(::aliases).sorted().forEach { add(it) } }
        putJsonObject("noteHashes") {
            manifest.hashes.forEach { (id, hash) -> aliases(id).forEach { put(it, hash) } }
        }
        put("updatedAt", System.currentTimeMillis().iso())
    }.toString()
}

internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.also {
    require(it.isString)
}.content
