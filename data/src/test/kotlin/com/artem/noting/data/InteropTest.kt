package com.artem.noting.data

import com.artem.noting.data.crypto.SwiftNoteCipher
import com.artem.noting.data.sync.SyncJson
import com.artem.noting.domain.Body
import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException

class InteropTest {
    private val codec = SyncJson()

    @Test fun readsCryptoKitCombinedAndUsesNewNonceForEachSave() {
        // Fixture produced by CryptoService.swift with a UTF-8 test password.
        val payload = Body.Protected(
            "1k9IaNWjy4ssL0hEhsa8tnI+gp4cIwSHtfifvK1SSgeC1hQ7luONZF77AWwX/M1mH/TO1pc=",
            "N2LuUPEmLcZ+J7yCRp/J5g==", "1k9IaNWjy4ssL0hE",
        )
        val cipher = SwiftNoteCipher()
        val password = "тест🔑".toCharArray()
        val (session, text) = cipher.unlock(password, payload)
        assertEquals("Привет / café 🦔", text)
        val edited = session.seal("edited")
        assertNotEquals(edited.iv, session.seal("edited").iv)
        assertEquals("edited", cipher.unlock(password, edited).second)
        assertThrows(GeneralSecurityException::class.java) {
            cipher.unlock("wrong".toCharArray(), edited)
        }
    }

    @Test fun reproducesSwiftSortedJsonByteForByte() {
        val json = """{"content":"abc\n123","createdAt":"1970-01-01T00:00:00.000Z","id":"DD01B720-9243-4AAC-85CF-62B380177701","isPinned":true,"title":"Список \/ 1","updatedAt":"1970-01-01T00:00:01.550Z","version":1}"""
        val note = codec.note(json)
        assertTrue(note.matches("СПИСОК"))
        assertEquals(json, codec.encode(note))
        val secret = note.copy(body = SwiftNoteCipher().create("pass".toCharArray()).seal(note.text))
        val encoded = codec.encode(secret)
        assertTrue(encoded.startsWith("{\"content\":\"\""))
        assertEquals(secret, codec.note(encoded))
    }
}
