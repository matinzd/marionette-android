// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDCrypto/SRPLogin.swift and
// DiffieHellmanLogin.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License,
// Version 2.0.
package com.itsmatin.marionette.android.ard

import java.math.BigInteger

/**
 * Security type 36 as a Mac's screensharingd serves it: SRP-6a over RFC 5054's 4096-bit group
 * (2048-bit for wayshare) with SHA-512, the password first stretched with PBKDF2. It proves both
 * ends: the Mac learns that the viewer knows the password without seeing it, and the viewer checks
 * that the Mac holds the account's verifier.
 *
 * The exchange, after the viewer picks type 36:
 * 1. viewer: `36`, a `u32` length, and a SASL buffer `{ utf8(U) utf8(I) utf8(sid) os(cn) }` with
 *    the account name as both U and I, in one write;
 * 2. Mac: `{ 0 mpi(N) mpi(g) os(salt) mpi(B) u64(iterations) utf8(L) }`;
 * 3. viewer: `{ mpi(A) os(M1) utf8(o) os(cIV) }`;
 * 4. Mac: `{ os(M2) os(sIV) utf8(sid) u32(ttl) }` then the result word; or, for a wrong proof,
 *    the result word alone.
 *
 * Every Mac message is a `u32` length around a SASL buffer that is itself a `u32` length and its
 * fields: `mpi` a `u16` length and big-endian bytes, `os` a `u8` length, `utf8` a `u16` length.
 */
object SrpLogin {
    /** An SRP group: a safe prime and its generator. */
    class Group(hexModulus: String, generator: Int) {
        val modulus = BigInteger(hexModulus, 16)
        val generator: BigInteger = BigInteger.valueOf(generator.toLong())

        /** N's length in bytes, to which every padded number is widened. */
        val length = hexModulus.length / 2

        fun pad(value: BigInteger): ByteArray = leftPadded(value.toByteArray(), length)
    }

    /** RFC 5054 appendix A, the 4096-bit group, whose generator is 5: what a Mac offers. */
    val group4096 = Group(
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74" +
            "020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F1437" +
            "4FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF05" +
            "98DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB" +
            "9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF695581718" +
            "3995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D04507A33" +
            "A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7" +
            "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864" +
            "D87602733EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E2" +
            "08E24FA074E5AB3143DB5BFCE0FD108E4B82D120A92108011A723C12A787E6D7" +
            "88719A10BDBA5B2699C327186AF4E23C1A946834B6150BDA2583E9CA2AD44CE8" +
            "DBBBC2DB04DE8EF92E8EFC141FBECAA6287C59474E6BC05D99B2964FA090C3A2" +
            "233BA186515BE7ED1F612970CEE2D7AFB81BDD762170481CD0069127D5B05AA9" +
            "93B4EA988D8FDDC186FFB7DC90A6C08F4DF435C934063199FFFFFFFFFFFFFFFF",
        5,
    )

    /** RFC 5054 appendix A, the 2048-bit group, whose generator is 2: what wayshare offers. */
    val group2048 = Group(
        "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050" +
            "A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50" +
            "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8" +
            "55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B" +
            "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748" +
            "544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6" +
            "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6" +
            "94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",
        2,
    )

    /**
     * The only groups this client accepts, each exactly as RFC 5054 gives it: a machine in the
     * middle must not be able to offer a weak or doctored one.
     */
    val groups = listOf(group4096, group2048)

    /**
     * What this viewer asks for. A Mac refuses a login that does not ask for replay detection or
     * does not name the key derivation. Neither layer is applied afterwards: the session's records
     * are the AES ones that follow the rekey.
     */
    const val OPTIONS = "mda=SHA-512,replay_detection,kdf=SALTED-SHA512-PBKDF2"

    /**
     * Below the floor a captured proof would be cheap to guess against; above the ceiling the
     * login would hang. macOS asks for about 156,250 rounds. iOS allows 20,000,000, which its
     * native PBKDF2 runs fast; over JCA's HMAC that is minutes of a CPU core, so the ceiling here
     * is about 13 times what a Mac asks for.
     */
    val iterationRange = 1_000L..2_000_000L

    sealed class LoginException(message: String) : Exception(message) {
        class CredentialTooLong : LoginException("the user name or password is too long")

        /** The Mac offered parameters this client refuses. */
        class InvalidParameters(detail: String) : LoginException(detail)

        /** The Mac's proof does not match: whatever answered does not hold this account's verifier. */
        class ServerNotAuthenticated : LoginException("the server's proof does not match")
    }

    /** Message 1, with the type byte in front: sent in one write, the type choice and message 1 together. */
    fun firstMessage(username: String, repeatsType: Boolean = true): ByteArray {
        val name = username.toByteArray()
        if (name.size > 255) throw LoginException.CredentialTooLong()
        val fields = WireWriter()
        utf8(name, fields)
        utf8(name, fields)
        utf8(ByteArray(0), fields)
        fields.u8(0)
        val message = WireWriter()
        if (repeatsType) message.u8(SecurityType.SRP)
        message.bytes(framed(fields.toByteArray()))
        return message.toByteArray()
    }

    data class Challenge(
        val modulus: ByteArray,
        val generator: ByteArray,
        val salt: ByteArray,
        val serverPublicKey: ByteArray,
        val iterations: Long,
        val options: String,
    ) {
        companion object {
            /** Message 2: the outer length and the buffer inside it. */
            fun parse(reader: WireReader): Challenge {
                val buffer = unframe(reader)
                if (buffer.u8() != 0) throw MalformedException("SRP challenge offers to reuse a session")
                val modulus = mpi(buffer)
                val generator = mpi(buffer)
                val salt = buffer.take(buffer.u8())
                val serverPublicKey = mpi(buffer)
                val iterations = buffer.u64()
                val options = String(buffer.take(buffer.u16()))
                return Challenge(modulus, generator, salt, serverPublicKey, iterations, options)
            }
        }

        override fun equals(other: Any?): Boolean = other is Challenge && modulus.contentEquals(other.modulus) &&
            generator.contentEquals(other.generator) && salt.contentEquals(other.salt) &&
            serverPublicKey.contentEquals(other.serverPublicKey) && iterations == other.iterations && options == other.options

        override fun hashCode(): Int = salt.contentHashCode()
    }

    /**
     * Message 3, the proof the Mac must answer with, and the key the rekey is wrapped under.
     * [group] is bound into both proofs (M1 starts with H(N) xor H(g)), so once the server's proof
     * checks out, nothing in the middle chose it.
     */
    class Response(val message: ByteArray, val expectedServerProof: ByteArray, val wrapKey: ByteArray, val group: Group)

    /** The Mac's answer to message 3: its proof, or `null` when it refused (a wrong password). */
    fun parseVerdict(reader: WireReader): ByteArray? {
        val length = reader.u32()
        // A real answer is at least 76 bytes; a result word is a small number with nothing after it.
        if (length < 8) return null
        if (length > MAX_MESSAGE) throw MalformedException("SRP message of $length bytes")
        val buffer = unframeInner(reader.sub(length.toInt()))
        return buffer.take(buffer.u8())
    }

    fun respond(challenge: Challenge, password: ByteArray, random: RandomSource): Response {
        val offeredModulus = BigInteger(1, challenge.modulus)
        val offeredGenerator = BigInteger(1, challenge.generator)
        val group = groups.firstOrNull { it.modulus == offeredModulus && it.generator == offeredGenerator }
            ?: throw LoginException.InvalidParameters("the server offered an SRP group other than RFC 5054's 2048- or 4096-bit one")
        val n = group.modulus
        val g = group.generator
        val offered = challenge.options.split(',').map { it.lowercase() }.toSet()
        if ("mda=sha-512" !in offered || "kdf=salted-sha512-pbkdf2" !in offered) {
            throw LoginException.InvalidParameters("the server offered SRP options ${challenge.options}")
        }
        if (challenge.iterations !in iterationRange) {
            throw LoginException.InvalidParameters("the server asked for ${challenge.iterations} rounds of PBKDF2")
        }
        if (challenge.salt.isEmpty()) throw LoginException.InvalidParameters("empty salt")
        val b = BigInteger(1, challenge.serverPublicKey)
        if (b.mod(n).signum() == 0 || b >= n) throw LoginException.InvalidParameters("degenerate server key")
        if (password.size > 1024) throw LoginException.CredentialTooLong()

        val x = passwordKey(password, challenge.salt, challenge.iterations)
        val k = BigInteger(1, Digest.sha512(group.pad(n), group.pad(g)))

        var a = BigInteger(1, random.bytes(64))
        if (a.signum() == 0) a = BigInteger.ONE
        val publicA = g.modPow(a, n)
        val paddedA = group.pad(publicA)
        val paddedB = group.pad(b)
        val u = BigInteger(1, Digest.sha512(paddedA, paddedB))
        if (u.signum() == 0) throw LoginException.InvalidParameters("degenerate scrambling parameter")

        // S = (B - k·g^x)^(a + u·x) mod N
        val kgx = k.multiply(g.modPow(x, n)).mod(n)
        val base = b.add(n).subtract(kgx).mod(n)
        val s = base.modPow(a.add(u.multiply(x)), n)
        val key = Digest.sha512(group.pad(s))

        // corecrypto's M with an empty user name, as screensharingd computes it.
        val hashN = Digest.sha512(group.pad(n))
        val hashG = Digest.sha512(group.pad(g))
        val mixed = ByteArray(hashN.size) { (hashN[it].toInt() xor hashG[it].toInt()).toByte() }
        val m1 = Digest.sha512(mixed, Digest.sha512(), challenge.salt, paddedA, paddedB, key)
        val m2 = Digest.sha512(paddedA, m1, key)

        val fields = WireWriter()
        fields.u16(paddedA.size).bytes(paddedA)
        fields.u8(m1.size).bytes(m1)
        utf8(OPTIONS.toByteArray(), fields)
        fields.u8(0)
        val wrapKey = Digest.sha256(key).copyOf(16)
        key.fill(0)
        return Response(framed(fields.toByteArray()), m2, wrapKey, group)
    }

    /** Checks the Mac's proof in constant time. */
    fun verify(serverProof: ByteArray, expected: ByteArray) {
        if (!constantTimeEquals(serverProof, expected)) throw LoginException.ServerNotAuthenticated()
    }

    /**
     * x = SHA-512(salt ‖ SHA-512(":" ‖ PBKDF2-HMAC-SHA512(password, salt, iterations, 128))). The
     * user name is left out, as in the verifiers macOS stores.
     */
    fun passwordKey(password: ByteArray, salt: ByteArray, iterations: Long): BigInteger {
        val stretched = pbkdf2HmacSha512(password, salt, iterations.toInt(), 128)
        val inner = Digest.sha512(":".toByteArray(), stretched)
        stretched.fill(0)
        val x = Digest.sha512(salt, inner)
        inner.fill(0)
        return BigInteger(1, x).also { x.fill(0) }
    }

    /**
     * The 128-byte credential block of a type-30 login: name at 0 and password at 64, each
     * NUL-terminated, the rest random; AES-128-ECB under [key]. A session-select request to log in
     * as oneself sends it under the SRP login's key.
     */
    fun sealCredentials(username: ByteArray, password: ByteArray, key: ByteArray, random: RandomSource): ByteArray {
        if (username.size >= CREDENTIAL_FIELD || password.size >= CREDENTIAL_FIELD) throw LoginException.CredentialTooLong()
        val block = random.bytes(CREDENTIAL_FIELD * 2)
        username.copyInto(block, 0)
        block[username.size] = 0
        password.copyInto(block, CREDENTIAL_FIELD)
        block[CREDENTIAL_FIELD + password.size] = 0
        return Aes128.encryptEcb(block, key).also { block.fill(0) }
    }

    const val CREDENTIAL_FIELD = 64
    private const val MAX_MESSAGE = 1L shl 16

    private fun utf8(bytes: ByteArray, writer: WireWriter) {
        writer.u16(bytes.size).bytes(bytes)
    }

    private fun mpi(reader: WireReader): ByteArray {
        val count = reader.u16()
        if (count > group4096.length) throw MalformedException("SRP number of $count bytes")
        return reader.take(count)
    }

    /** A SASL buffer inside the outer length a Mac puts around every SRP message. */
    internal fun framed(fields: ByteArray): ByteArray =
        WireWriter(fields.size + 8).u32(fields.size + 4).u32(fields.size).bytes(fields).toByteArray()

    private fun unframe(reader: WireReader): ArrayReader {
        val length = reader.u32()
        if (length > MAX_MESSAGE) throw MalformedException("SRP message of $length bytes")
        return unframeInner(reader.sub(length.toInt()))
    }

    private fun unframeInner(outer: ArrayReader): ArrayReader {
        val inner = outer.u32()
        if (inner != outer.remaining.toLong()) throw MalformedException("SRP buffer of $inner bytes in ${outer.remaining}")
        return outer.sub(inner.toInt())
    }
}

/** Big-endian bytes widened with zeros, or cut to their last [length] bytes (a sign byte). */
internal fun leftPadded(data: ByteArray, length: Int): ByteArray =
    if (data.size >= length) data.copyOfRange(data.size - length, data.size) else ByteArray(length - data.size) + data
