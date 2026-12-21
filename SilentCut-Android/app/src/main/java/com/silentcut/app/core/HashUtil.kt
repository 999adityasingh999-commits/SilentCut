package com.silentcut.app.core

import java.security.MessageDigest

/**
 * Privacy-first SHA-256 hashing so crowd reports never leak raw phone numbers
 * or personal contact graphs.
 */
object HashUtil {
    fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}
