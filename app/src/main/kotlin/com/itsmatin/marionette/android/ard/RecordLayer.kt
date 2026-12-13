// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDCrypto/RecordLayer.swift and
// InputCipher.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.IOException
import java.io.InputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** The AES-128 key and IV a rekey installs. Both directions start from this pair. */
class RecordKeys(val key: ByteArray, val iv: ByteArray) {
    companion object {
        /** A rekey rectangle's body: a generation word, a wrapped key, a wrapped IV. */
        const val REKEY_LENGTH = 36

        /** Each half is one AES block decrypted on its own under the key the login produced. */
        fun unwrap(body: ByteArray, wrapKey: ByteArray): RecordKeys {
            if (body.size != REKEY_LENGTH) throw MalformedException("rekey body of ${body.size} bytes")
            val key = Aes128.decryptEcb(body.copyOfRange(4, 20), wrapKey)
            val iv = Aes128.decryptEcb(body.copyOfRange(20, 36), wrapKey)
            return RecordKeys(key, iv)
        }

        /** The generation word in front of a rekey body. */
        fun generation(body: ByteArray): Long = ArrayReader(body).u32()
    }
}

/** A record that fails its length or integrity check: corruption, tampering, or a lost record. */
class RecordException(message: String) : IOException(message)

/**
 * Record geometry shared by both directions:
 *
 *     u16 ciphertext_len
 *     AES-128-CBC( u16 body_len || body || filler || SHA1(u32 seq || everything before it) )
 */
internal object RecordFormat {
    const val TRAILER = 20
    const val BODY_LENGTH_FIELD = 2

    /** Largest ciphertext the length prefix can describe, in whole blocks: 65,520. */
    const val MAXIMUM_CIPHERTEXT = 0xffff / Aes128.BLOCK * Aes128.BLOCK
    const val MAXIMUM_BODY = MAXIMUM_CIPHERTEXT - BODY_LENGTH_FIELD - TRAILER

    fun filler(body: Int): Int = (Aes128.BLOCK - (BODY_LENGTH_FIELD + body + TRAILER) % Aes128.BLOCK) % Aes128.BLOCK

    val MINIMUM_CIPHERTEXT = BODY_LENGTH_FIELD + filler(0) + TRAILER

    fun trailer(sequence: Int, plaintext: ByteArray, length: Int): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        digest.update(byteArrayOf((sequence ushr 24).toByte(), (sequence ushr 16).toByte(), (sequence ushr 8).toByte(), sequence.toByte()))
        digest.update(plaintext, 0, length)
        return digest.digest()
    }
}

/** Wraps outgoing messages in records. Not thread-safe: seal and write in one critical section. */
class RecordSealer(keys: RecordKeys) {
    private val cipher = Aes128CbcStream(true, keys.key, keys.iv)
    private var sequence = 0

    /** One complete message as one or more records. */
    fun seal(message: ByteArray): ByteArray {
        val output = WireWriter(message.size + 64)
        var offset = 0
        do {
            val length = minOf(RecordFormat.MAXIMUM_BODY, message.size - offset)
            appendRecord(message, offset, length, output)
            offset += length
        } while (offset < message.size)
        return output.toByteArray()
    }

    private fun appendRecord(message: ByteArray, offset: Int, length: Int, output: WireWriter) {
        val covered = RecordFormat.BODY_LENGTH_FIELD + length + RecordFormat.filler(length)
        val plaintext = ByteArray(covered + RecordFormat.TRAILER)
        plaintext[0] = (length ushr 8).toByte()
        plaintext[1] = length.toByte()
        message.copyInto(plaintext, 2, offset, offset + length)
        RecordFormat.trailer(sequence, plaintext, covered).copyInto(plaintext, covered)
        sequence++
        val ciphertext = cipher.update(plaintext)
        output.u16(ciphertext.size).bytes(ciphertext)
    }
}

/** Unwraps incoming records. Not thread-safe. */
class RecordOpener(keys: RecordKeys) {
    private val cipher = Aes128CbcStream(false, keys.key, keys.iv)
    private var sequence = 0

    /** Reads one whole record from [reader] and returns the bytes it carries. */
    fun next(reader: WireReader): ByteArray {
        val length = reader.u16()
        if (length % Aes128.BLOCK != 0 || length < RecordFormat.MINIMUM_CIPHERTEXT) {
            throw RecordException("misframed record of $length bytes")
        }
        // Only decrypted with a whole record in hand: decrypting advances the chain for good.
        return open(reader.take(length))
    }

    fun open(record: ByteArray): ByteArray {
        if (record.size % Aes128.BLOCK != 0 || record.size < RecordFormat.MINIMUM_CIPHERTEXT) {
            throw RecordException("misframed record of ${record.size} bytes")
        }
        val clear = cipher.update(record)
        val current = sequence++
        val covered = clear.size - RecordFormat.TRAILER
        // The trailer first, so a bad length and a bad trailer fail the same way.
        val expected = RecordFormat.trailer(current, clear, covered)
        if (!constantTimeEquals(expected, clear.copyOfRange(covered, clear.size))) {
            throw RecordException("record $current fails its integrity check")
        }
        val bodyLength = ((clear[0].toInt() and 0xff) shl 8) or (clear[1].toInt() and 0xff)
        if (bodyLength > covered - RecordFormat.BODY_LENGTH_FIELD) throw RecordException("record $current fails its integrity check")
        return clear.copyOfRange(2, 2 + bodyLength)
    }
}

/** The byte stream the records of [source] carry. Messages may span records. */
class RecordInputStream(private val source: InputStream, keys: RecordKeys) : InputStream() {
    private val opener = RecordOpener(keys)
    private val reader = StreamReader(source)
    private var buffer = ByteArray(0)
    private var position = 0

    private fun fill(): Boolean {
        while (position == buffer.size) {
            buffer = opener.next(reader)
            position = 0
        }
        return true
    }

    override fun read(): Int {
        fill()
        return buffer[position++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        // Waits for a record only when none is in hand, as a socket waits for data.
        if (position == buffer.size) fill()
        val count = minOf(len, buffer.size - position)
        buffer.copyInto(b, off, position, position + count)
        position += count
        return count
    }

    override fun available(): Int = buffer.size - position

    override fun close() = source.close()
}

/**
 * Seals key and pointer events as `EncryptedInputEvent` messages: one AES-128-ECB block each,
 * under the record layer's key (the one the rekey installed, not the login's). Thread-safe.
 */
class InputCipher(key: ByteArray) {
    private val cipher: Cipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
        Aes128.checkKey(key)
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    }

    fun message(flags: Int, block: ByteArray): ByteArray {
        require(block.size == EncryptedInput.BLOCK_LENGTH)
        val sealed = synchronized(cipher) { cipher.doFinal(block) }
        return EncryptedInput.message(flags, sealed)
    }
}
