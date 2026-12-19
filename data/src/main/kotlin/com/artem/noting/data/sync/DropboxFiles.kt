package com.artem.noting.data.sync

import com.artem.noting.domain.Manifest
import com.artem.noting.domain.Note
import com.artem.noting.domain.RemoteNotes
import com.artem.noting.domain.Revision
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

class DropboxHttpException(val status: Int, val tokenRequest: Boolean) : IOException("Dropbox HTTP $status")

internal data class Response(val status: Int, val body: String, val metadata: String?) {
    fun checkSuccess(tokenRequest: Boolean = false): String {
        if (status !in 200..299) throw DropboxHttpException(status, tokenRequest)
        return body
    }

    fun conflict(prefix: String) = status == 409 &&
        Json.parseToJsonElement(body).jsonObject.string("error_summary").startsWith(prefix)
}

internal suspend fun post(
    url: String,
    type: String?,
    body: String = "",
    bearer: String? = null,
    argument: JsonObject? = null,
): Response = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        with(connection) {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            useCaches = false
            requestMethod = "POST"
            type?.let { setRequestProperty("Content-Type", it) }
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            argument?.let { setRequestProperty("Dropbox-API-Arg", it.toString()) }
            if (body.isNotEmpty()) {
                doOutput = true
                outputStream.use { it.write(body.encodeToByteArray()) }
            }
            val status = responseCode
            val stream = if (status in 200..299) inputStream else errorStream
            Response(
                status,
                stream?.bufferedReader()?.use { it.readText() }.orEmpty(),
                getHeaderField("Dropbox-API-Result"),
            )
        }
    } finally {
        connection.disconnect()
    }
}

internal fun interface DropboxTransport {
    suspend fun send(url: String, type: String?, body: String, argument: JsonObject?): Response
}

internal class DropboxFiles(private val transport: DropboxTransport) : RemoteNotes {
    constructor(token: String) : this(DropboxTransport { url, type, body, argument ->
        post(url, type, body, token, argument)
    })

    private val codec = SyncJson()
    private val content = "https://content.dropboxapi.com/2/files"
    private val api = "https://api.dropboxapi.com/2/files"
    private val index = "/Noting/manifest.json"
    private fun path(id: String) = "/Noting/notes/${codec.remoteId(id)}.json"

    override fun hash(note: Note) = codec.hash(note)
    override fun matches(note: Note, digest: String) = codec.consistent(note.id) && hash(note) == digest

    override suspend fun manifest(): Revision<Manifest>? {
        val file = read(index)
        if (file != null) return Revision(codec.manifest(file.value), file.revision)
        for (folder in listOf("/Noting", "/Noting/notes")) {
            val args = buildJsonObject { put("path", folder) }
            val result = transport.send("$api/create_folder_v2", "application/json", args.toString(), null)
            if (!result.conflict("path/conflict/folder")) result.checkSuccess()
        }
        return null
    }

    override suspend fun publish(manifest: Manifest, expectedRevision: String?) =
        write(index, codec.encode(manifest), expectedRevision)

    override suspend fun download(id: String): Revision<Note>? = read(path(id))?.let {
        Revision(codec.note(it.value).also { note -> require(note.id == id) }, it.revision)
    }

    override suspend fun upload(note: Note, expectedRevision: String?) =
        write(path(note.id), codec.encode(note), expectedRevision)

    override suspend fun delete(id: String, expectedRevision: String) {
        val args = buildJsonObject {
            put("path", path(id))
            put("parent_rev", expectedRevision)
        }
        val result = transport.send("$api/delete_v2", "application/json", args.toString(), null)
        if (!result.conflict("path_lookup/not_found")) result.checkSuccess()
    }

    private suspend fun read(path: String): Revision<String>? {
        val args = buildJsonObject { put("path", path) }
        val result = transport.send("$content/download", null, "", args)
        if (result.conflict("path/not_found")) return null
        val body = result.checkSuccess()
        val rev = Json.parseToJsonElement(checkNotNull(result.metadata)).jsonObject.string("rev")
        return Revision(body, rev)
    }

    private suspend fun write(path: String, json: String, revision: String?) {
        val args = buildJsonObject {
            put("path", path)
            put("strict_conflict", true)
            put("mute", true)
            if (revision == null) put("mode", "add")
            else putJsonObject("mode") {
                put(".tag", "update")
                put("update", revision)
            }
        }
        transport.send("$content/upload", "application/octet-stream", json, args).checkSuccess()
    }
}
