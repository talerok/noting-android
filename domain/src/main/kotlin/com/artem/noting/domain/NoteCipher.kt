package com.artem.noting.domain

interface NoteCipher {
    fun create(password: CharArray): Session
    fun unlock(password: CharArray, body: Body.Protected): Pair<Session, String>

    interface Session {
        fun seal(plaintext: String): Body.Protected
    }
}
