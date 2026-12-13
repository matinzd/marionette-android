// Ported from Marionette for iOS (Packages/AppleScreenSharing/Tests/ARDCryptoTests/CryptoTests.swift and
// InputCipherTests.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.security.GeneralSecurityException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrimitiveTest {
    @Test
    fun aesEcbKnownAnswer() {
        assertArrayEquals(FIPS_CIPHER, Aes128.encryptEcb(FIPS_PLAIN, FIPS_KEY))
        assertArrayEquals(FIPS_PLAIN, Aes128.decryptEcb(FIPS_CIPHER, FIPS_KEY))
        // ECB: equal blocks encrypt equally, independent of position.
        assertArrayEquals(FIPS_CIPHER + FIPS_CIPHER, Aes128.encryptEcb(FIPS_PLAIN + FIPS_PLAIN, FIPS_KEY))
    }

    @Test
    fun aesRejectsBadSizes() {
        assertThrows<GeneralSecurityException> { Aes128.encryptEcb(FIPS_PLAIN, ByteArray(5)) }
        assertThrows<GeneralSecurityException> { Aes128.encryptEcb(ByteArray(15), FIPS_KEY) }
        assertThrows<GeneralSecurityException> { Aes128CbcStream(true, FIPS_KEY, ByteArray(8)) }
    }

    /** NIST SP 800-38A F.2.1, CBC-AES128, whole and in pieces: the chain carries across calls. */
    @Test
    fun cbcKnownAnswerAndChainCarriesAcrossCalls() {
        assertArrayEquals(CBC_CIPHER, Aes128CbcStream(true, CBC_KEY, CBC_IV).update(CBC_PLAIN))
        val pieces = Aes128CbcStream(true, CBC_KEY, CBC_IV)
        val joined = (0 until 64 step 16).map { pieces.update(CBC_PLAIN.copyOfRange(it, it + 16)) }.reduce(ByteArray::plus)
        assertArrayEquals(CBC_CIPHER, joined)
        val decryptor = Aes128CbcStream(false, CBC_KEY, CBC_IV)
        assertArrayEquals(CBC_PLAIN, decryptor.update(CBC_CIPHER.copyOf(32)) + decryptor.update(CBC_CIPHER.copyOfRange(32, 64)))
    }

    @Test
    fun digestsKnownAnswers() {
        val abc = "abc".toByteArray()
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Digest.sha1(abc).hex())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Digest.sha256(abc).hex())
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd" +
                "454d4423643ce80e2a9ac94fa54ca49f",
            Digest.sha512(abc).hex(),
        )
    }

    /** Finding #21: a short or misaligned record is refused as a record, not with an index error. */
    @Test
    fun theOpenerRefusesARecordTooShortToHoldItsTrailer() {
        val keys = RecordKeys(ByteArray(16) { 1 }, ByteArray(16) { 2 })
        for (size in listOf(0, 16, 33)) {
            val error = runCatching { RecordOpener(keys).open(ByteArray(size)) }.exceptionOrNull()
            assertTrue("$size bytes: $error", error is RecordException)
        }
    }

    /** Finding #13: a cancelled login stops stretching the password instead of running on. */
    @Test
    fun pbkdf2StopsWhenItsThreadIsInterrupted() {
        Thread.currentThread().interrupt()
        val started = System.nanoTime()
        val stopped = try {
            pbkdf2HmacSha512("password".toByteArray(), "salt".toByteArray(), 20_000_000, 128)
            false
        } catch (_: java.io.InterruptedIOException) {
            true
        } finally {
            Thread.interrupted()
        }
        assertTrue(stopped)
        assertTrue("stopped at once", System.nanoTime() - started < 2_000_000_000L)
    }

    /** The hand-written PBKDF2 against the platform's, which takes only characters. */
    @Test
    fun pbkdf2AgreesWithThePlatformAndAKnownAnswer() {
        // The platform's PBKDF2 takes characters; on ASCII its byte encoding is plain, so it can check this one.
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        for ((password, iterations) in listOf("password" to 1, "password" to 2, "passwordPASSWORDpassword" to 4096)) {
            val salt = "salt".toByteArray()
            val expected = factory.generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 128 * 8)).encoded
            assertArrayEquals(expected, pbkdf2HmacSha512(password.toByteArray(), salt, iterations, 128))
        }
        assertEquals(
            "867f70cf1ade02cff3752599a3a53dc4af34c7a669815ae5d513554e1c8cf252" +
                "c02d470a285a0501bad999bfe943c08f050235d7d68b1da55e63f73b60a57fce",
            pbkdf2HmacSha512("password".toByteArray(), "salt".toByteArray(), 1, 64).hex(),
        )
    }

    companion object {
        // FIPS-197 appendix C.1.
        val FIPS_KEY = hex("000102030405060708090a0b0c0d0e0f")
        val FIPS_PLAIN = hex("00112233445566778899aabbccddeeff")
        val FIPS_CIPHER = hex("69c4e0d86a7b0430d8cdb78070b4c55a")

        val CBC_KEY = hex("2b7e151628aed2a6abf7158809cf4f3c")
        val CBC_IV = hex("000102030405060708090a0b0c0d0e0f")
        val CBC_PLAIN = hex(
            "6bc1bee22e409f96e93d7e117393172a ae2d8a571e03ac9c9eb76fac45af8e51 " +
                "30c81c46a35ce411e5fbc1191a0a52ef f69f2445df4f9b17ad2b417be66c3710",
        )
        val CBC_CIPHER = hex(
            "7649abac8119b246cee98e9b12e9197d 5086cb9b507219ee95db113a917678b2 " +
                "73bed6b8e3c1743b7116e69e22229516 3ff1caa1681fac09120eca307586e1a7",
        )
    }
}

class RecordLayerTest {
    private val keys = RecordKeys(hex("00112233445566778899aabbccddeeff"), hex("0f0e0d0c0b0a09080706050403020100"))

    /** Everything [ciphertext] carries, read through the stream the session reads. */
    private fun open(ciphertext: ByteArray, keys: RecordKeys = this.keys, chunk: Int = ciphertext.size): ByteArray {
        val stream = RecordInputStream(TrickleStream(ciphertext, chunk), keys)
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1000)
        try {
            while (true) {
                val n = stream.read(buffer, 0, buffer.size)
                out.write(buffer, 0, n)
            }
        } catch (_: EOFException) {
        }
        return out.toByteArray()
    }

    @Test
    fun rekeyHalvesAreUnwrappedIndependently() {
        val wrapKey = hex("000102030405060708090a0b0c0d0e0f")
        val key = hex("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf")
        val iv = hex("b0b1b2b3b4b5b6b7b8b9babbbcbdbebf")
        val body = hex("00000003") + Aes128.encryptEcb(key, wrapKey) + Aes128.encryptEcb(iv, wrapKey)
        val unwrapped = RecordKeys.unwrap(body, wrapKey)
        assertEquals(3L, RecordKeys.generation(body))
        assertArrayEquals(key, unwrapped.key)
        assertArrayEquals(iv, unwrapped.iv)
        assertThrows<MalformedException> { RecordKeys.unwrap(body.copyOf(35), wrapKey) }
    }

    @Test
    fun recordHasTheSpecifiedShape() {
        // Body of 4: 2 + 4 + filler + 20 rounds up to 32, so filler is 6.
        val message = byteArrayOf(0x0a, 0x00, 0x00, 0x01)
        val sealed = RecordSealer(keys).seal(message)
        assertEquals(2 + 32, sealed.size)
        assertArrayEquals(byteArrayOf(0x00, 0x20), sealed.copyOf(2))
        val clear = Aes128CbcStream(false, keys.key, keys.iv).update(sealed.copyOfRange(2, sealed.size))
        assertArrayEquals(byteArrayOf(0x00, 0x04), clear.copyOf(2))
        assertArrayEquals(message, clear.copyOfRange(2, 6))
        assertArrayEquals(ByteArray(6), clear.copyOfRange(6, 12))
        // The trailer covers the big-endian sequence number, then everything before the trailer.
        assertArrayEquals(Digest.sha1(byteArrayOf(0, 0, 0, 0), clear.copyOf(12)), clear.copyOfRange(12, 32))
    }

    @Test
    fun roundTripsSingleRecordSizes() {
        for (length in listOf(0, 1, 9, 10, 11, 26, 27, 4096, 65_497, 65_498)) {
            val message = ByteArray(length) { it.toByte() }
            val sealed = RecordSealer(keys).seal(message)
            val recordLength = ((sealed[0].toInt() and 0xff) shl 8) or (sealed[1].toInt() and 0xff)
            assertEquals(0, recordLength % 16)
            assertEquals(sealed.size - 2, recordLength)
            assertTrue(recordLength <= 65_520)
            assertArrayEquals("length $length", message, open(sealed))
        }
    }

    @Test
    fun largeMessageSpansRecordsAndReassembles() {
        val message = ByteArray(200_000) { (it * 31).toByte() }
        val sealed = RecordSealer(keys).seal(message)
        // 200,000 bytes at 65,498 per record is four records.
        var count = 0
        var offset = 0
        while (offset < sealed.size) {
            offset += 2 + (((sealed[offset].toInt() and 0xff) shl 8) or (sealed[offset + 1].toInt() and 0xff))
            count++
        }
        assertEquals(4, count)
        assertArrayEquals(message, open(sealed, chunk = 1))
        assertArrayEquals(message, open(sealed, chunk = 7919))
    }

    @Test
    fun consecutiveMessagesChainAndCount() {
        val sealer = RecordSealer(keys)
        val first = sealer.seal("one".toByteArray())
        val second = sealer.seal("one".toByteArray())
        // Same plaintext, different ciphertext: the chain and the sequence number both moved.
        assertFalse(first.contentEquals(second))
        assertEquals("oneone", String(open(first + second, chunk = 5)))
    }

    @Test
    fun outOfOrderRecordFailsIntegrity() {
        val sealer = RecordSealer(keys)
        sealer.seal("first".toByteArray())
        val second = sealer.seal("second".toByteArray())
        assertThrows<RecordException> { RecordOpener(keys).next(ArrayReader(second)) }
    }

    @Test
    fun tamperingAnywhereYieldsNoPlaintext() {
        val sealed = RecordSealer(keys).seal("attack at dawn, bring snacks".toByteArray())
        for (index in 2 until sealed.size) {
            val tampered = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertThrows<RecordException> { RecordOpener(keys).next(ArrayReader(tampered)) }
        }
    }

    @Test
    fun misframedLengthIsRefusedBeforeDecrypting() {
        for (length in listOf(0, 16, 17, 31, 33)) {
            val record = byteArrayOf((length shr 8).toByte(), length.toByte()) + ByteArray(length)
            assertThrows<RecordException> { RecordOpener(keys).next(ArrayReader(record)) }
        }
    }

    @Test
    fun wrongKeyFailsIntegrity() {
        val sealed = RecordSealer(keys).seal("secret".toByteArray())
        val other = RecordKeys(keys.key.copyOf().also { it[0] = (it[0].toInt() xor 0xff).toByte() }, keys.iv)
        assertThrows<RecordException> { RecordOpener(other).next(ArrayReader(sealed)) }
    }

    /** Damaged records are refused with an exception, never a crash or a hang. */
    @Test
    fun theRecordLayerRefusesDamageWithoutTrapping() {
        val random = Random(30)
        val sealed = RecordSealer(keys).seal(ByteArray(3000) { it.toByte() })
        repeat(1500) {
            val damaged = damage(sealed, random)
            try {
                open(damaged)
            } catch (_: RecordException) {
            }
        }
    }
}

class InputCipherTest {
    /** FIPS-197 appendix C.1, as an input message. */
    @Test
    fun sealsOneBlockUnderItsKey() {
        val cipher = InputCipher(PrimitiveTest.FIPS_KEY)
        assertArrayEquals(byteArrayOf(0x10, 0x00) + PrimitiveTest.FIPS_CIPHER, cipher.message(0x00, PrimitiveTest.FIPS_PLAIN))
        assertArrayEquals(byteArrayOf(0x10, 0x03) + PrimitiveTest.FIPS_CIPHER, cipher.message(0x03, PrimitiveTest.FIPS_PLAIN))
        // Every message stands alone: ECB carries nothing from one to the next.
        cipher.message(1, ByteArray(16))
        assertArrayEquals(byteArrayOf(0x10, 0x00) + PrimitiveTest.FIPS_CIPHER, cipher.message(0x00, PrimitiveTest.FIPS_PLAIN))
    }

    @Test
    fun agreesWithTheBlockPrimitiveForEventBlocks() {
        val key = hex("3c4fcf098815f7aba6d2ae2816157e2b")
        val cipher = InputCipher(key)
        val blocks = listOf(
            EncryptedInput.pointerBlock(1, 1914, 140, 159_218),
            EncryptedInput.pointerBlock(0, 0, 0, 0),
            EncryptedInput.keyBlock(0x63, true, 1_595_257),
            EncryptedInput.keyBlock(0xffeb, false, 0xffffffffL),
        )
        for (block in blocks) {
            val message = cipher.message(EncryptedInput.PLAIN_FLAGS, block)
            assertEquals(18, message.size)
            assertArrayEquals(Aes128.encryptEcb(block, key), message.copyOfRange(2, 18))
            assertEquals(EncryptedInput.parse(block), EncryptedInput.parse(Aes128.decryptEcb(message.copyOfRange(2, 18), key)))
        }
    }

    @Test
    fun onlyAnAes128KeyIsTaken() {
        for (size in listOf(0, 15, 32)) assertThrows<GeneralSecurityException> { InputCipher(ByteArray(size)) }
    }
}

/** Hands out [data] at most [chunk] bytes per read, as a network does; then the end. */
internal class TrickleStream(private val data: ByteArray, private val chunk: Int) : java.io.InputStream() {
    private val source = ByteArrayInputStream(data)

    override fun read(): Int = source.read()

    override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, minOf(len, chunk))
}

/** A copy of [data] with a few random bytes changed, cut, inserted or set to `ff`. */
internal fun damage(data: ByteArray, random: Random): ByteArray {
    val bytes = data.toMutableList()
    repeat(random.nextInt(1, 6)) {
        if (bytes.isEmpty()) return@repeat
        val index = random.nextInt(bytes.size)
        when (random.nextInt(4)) {
            0 -> bytes[index] = random.nextInt(256).toByte()
            1 -> while (bytes.size > index) bytes.removeAt(bytes.size - 1)
            2 -> bytes.add(index, random.nextInt(256).toByte())
            else -> for (offset in index until minOf(bytes.size, index + 4)) bytes[offset] = -1
        }
    }
    return bytes.toByteArray()
}
