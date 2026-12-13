// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDCrypto/Primitives.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.InterruptedIOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Where secret random bytes come from. Injected so exchanges can be replayed byte for byte in tests. */
fun interface RandomSource {
    fun bytes(count: Int): ByteArray

    companion object {
        val system = RandomSource { count -> ByteArray(count).also(SecureRandom()::nextBytes) }
    }
}

object Digest {
    fun sha1(vararg parts: ByteArray): ByteArray = digest("SHA-1", parts)

    fun sha256(vararg parts: ByteArray): ByteArray = digest("SHA-256", parts)

    fun sha512(vararg parts: ByteArray): ByteArray = digest("SHA-512", parts)

    private fun digest(algorithm: String, parts: Array<out ByteArray>): ByteArray {
        val digest = MessageDigest.getInstance(algorithm)
        parts.forEach(digest::update)
        return digest.digest()
    }
}

/** AES-128 on whole blocks. Only `NoPadding` transformations, so every provider behaves alike. */
object Aes128 {
    const val BLOCK = 16

    fun encryptEcb(data: ByteArray, key: ByteArray): ByteArray = ecb(Cipher.ENCRYPT_MODE, data, key)

    fun decryptEcb(data: ByteArray, key: ByteArray): ByteArray = ecb(Cipher.DECRYPT_MODE, data, key)

    private fun ecb(mode: Int, data: ByteArray, key: ByteArray): ByteArray {
        checkKey(key)
        if (data.size % BLOCK != 0) throw GeneralSecurityException("${data.size} bytes is not a whole number of blocks")
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    internal fun checkKey(key: ByteArray) {
        if (key.size != 16) throw GeneralSecurityException("AES-128 key of ${key.size} bytes")
    }
}

/**
 * One direction of an AES-128-CBC stream whose chain carries across calls. Driven with `update`
 * only: `doFinal` would end the chain. Not thread-safe; each direction owns one.
 */
class Aes128CbcStream(encrypt: Boolean, key: ByteArray, iv: ByteArray) {
    private val cipher: Cipher = Cipher.getInstance("AES/CBC/NoPadding").apply {
        Aes128.checkKey(key)
        if (iv.size != Aes128.BLOCK) throw GeneralSecurityException("IV of ${iv.size} bytes")
        init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    }

    fun update(data: ByteArray): ByteArray {
        if (data.size % Aes128.BLOCK != 0) throw GeneralSecurityException("${data.size} bytes is not a whole number of blocks")
        if (data.isEmpty()) return data
        // Whole blocks in, whole blocks out: CBC with no padding holds nothing back.
        return cipher.update(data) ?: ByteArray(0)
    }
}

/**
 * PBKDF2 with HMAC-SHA-512 over the password's own bytes. Written out over `Mac` rather than
 * `PBEKeySpec`, which takes a `char[]` and leaves the byte encoding to the provider. Interrupting
 * the thread stops it with an [InterruptedIOException]: a cancelled login must not keep a CPU core
 * busy.
 */
fun pbkdf2HmacSha512(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA512")
    // HMAC's key may be empty in the algorithm, but `SecretKeySpec` refuses an empty array.
    mac.init(if (password.isEmpty()) EmptyKey else SecretKeySpec(password, "HmacSHA512"))
    val output = ByteArray(length)
    var block = 1
    var written = 0
    while (written < length) {
        mac.update(salt)
        mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
        var u = mac.doFinal()
        val t = u.copyOf()
        repeat(iterations - 1) { round ->
            if (round and 0xfff == 0 && Thread.interrupted()) throw InterruptedIOException("the login was cancelled")
            u = mac.doFinal(u)
            for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
        }
        val count = minOf(t.size, length - written)
        t.copyInto(output, written, 0, count)
        written += count
        block++
    }
    return output
}

/** An HMAC key of no bytes, which `SecretKeySpec` cannot express. */
private object EmptyKey : javax.crypto.SecretKey {
    private fun readResolve(): Any = EmptyKey
    override fun getAlgorithm() = "HmacSHA512"
    override fun getFormat() = "RAW"
    override fun getEncoded() = ByteArray(0)
}

/** Compares in constant time, so a forger learns nothing from where a mismatch is. */
internal fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
