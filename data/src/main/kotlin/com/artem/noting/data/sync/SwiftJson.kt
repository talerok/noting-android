package com.artem.noting.data.sync

import com.artem.noting.domain.Body
import com.artem.noting.domain.Manifest
import com.artem.noting.domain.Note
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID
import kotlinx.serialization.json.*

internal object SwiftJson {
    private val date = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    private fun Long.iso() = date.format(Instant.ofEpochMilli(this))
    private fun String.millis() = Instant.parse(this).toEpochMilli()

    // JSONEncoder.sortedKeys, escaped slashes and omitted nil flags are part of the sync hash.
    fun encode(note: Note) = with(note) {
        val secret = body as? Body.Protected
        buildJsonObject {
            put("content", text)
            put("createdAt", createdAt.iso())
            deletedAt?.let { put("deletedAt", it.iso()) }
            secret?.let { put("encryptedContent", it.combined) }
            put("id", id)
            if (locked) put("isEncrypted", true)
            if (pinned) put("isPinned", true)
            secret?.let {
                put("iv", it.iv)
                put("salt", it.salt)
            }
            put("title", title)
            put("updatedAt", updatedAt.iso())
            put("version", version)
        }.toString().replace("/", "\\/")
    }

    fun hash(note: Note): String = MessageDigest.getInstance("SHA-256")
        .digest(encode(note).encodeToByteArray()).toHexString()

    fun note(json: String): Note = with(Json.parseToJsonElement(json).jsonObject) {
        val body = if (get("isEncrypted")?.jsonPrimitive?.boolean == true) {
            Body.Protected(string("encryptedContent"), string("salt"), string("iv"))
        } else {
            require("encryptedContent" !in this)
            Body.Text(string("content"))
        }
        Note(
            id = string("id"), title = string("title"), body = body,
            createdAt = string("createdAt").millis(), updatedAt = string("updatedAt").millis(),
            version = getValue("version").jsonPrimitive.long,
            pinned = get("isPinned")?.jsonPrimitive?.boolean ?: false,
            deletedAt = get("deletedAt")?.jsonPrimitive?.contentOrNull?.millis(),
        )
    }

    fun manifest(json: String): Manifest = with(Json.parseToJsonElement(json).jsonObject) {
        val hashes = getValue("noteHashes").jsonObject.mapValues { it.value.jsonPrimitive.content }
        val deleted = getValue("deletedNoteIds").jsonArray.map { it.jsonPrimitive.content }.toSet()
        for (id in hashes.keys + deleted) require(UUID.fromString(id).toString().uppercase() == id)
        Manifest(hashes, deleted)
    }

    fun encode(manifest: Manifest) = buildJsonObject {
        putJsonArray("deletedNoteIds") { manifest.deleted.sorted().forEach { add(it) } }
        putJsonObject("noteHashes") { manifest.hashes.forEach { (id, hash) -> put(id, hash) } }
        put("updatedAt", System.currentTimeMillis().iso())
    }.toString()
}

internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.also {
    require(it.isString)
}.content
