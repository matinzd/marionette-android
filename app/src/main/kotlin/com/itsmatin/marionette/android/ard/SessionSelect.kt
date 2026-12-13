// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/SessionSelect.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

// Session select: what happens when the account that logs in is not the one using the Mac's
// display. A viewer that sets ClientInit flag 0x40 gets, when someone else is at the console,
// ServerInit flag 0x04 and then an offer. It answers with a command, and the Mac answers with a
// result. A declined request carries a fresh offer, and the viewer may answer again. All of it is
// in clear, before the record layer.

/** What the viewer asks for. The bit of each in an offer is `1 shl value`. */
enum class SessionSelectCommand(val value: Int) {
    /** Ask the person at the console to share their display. The Mac sets no time limit. */
    ASK_CONSOLE_USER(0),

    /** Connect to the console's session directly. Unverified: macOS 27 offers only 0 and 2. */
    CONNECT_TO_CONSOLE(1),

    /** Log in to the viewer's own session: a new one, or the one the account already has. */
    LOG_IN_AS_SELF(2),
}

private const val NAME_LENGTH = 64

/**
 * The Mac's offer, sent straight after ServerInit when its flags include
 * [ServerInit.FLAG_SESSION_SELECT_FOLLOWS].
 *
 * `u16 length (74) | u16 version (1) | u32 commands | u32 0 | char[64] console user`
 */
data class SessionSelectOffer(val version: Int = 1, val commands: Long, val consoleUser: String) {
    fun offers(command: SessionSelectCommand): Boolean = commands and (1L shl command.value) != 0L

    val encoded: ByteArray
        get() = WireWriter().u16(BODY_LENGTH).u16(version).u32(commands).u32(0).bytes(encodeName(consoleUser)).toByteArray()

    companion object {
        const val BODY_LENGTH = 74

        /** Far more than a Mac sends; a longer claim is refused rather than waited for. */
        const val MAXIMUM_LENGTH = 1024

        fun parse(reader: WireReader): SessionSelectOffer {
            val length = reader.u16()
            if (length < BODY_LENGTH - NAME_LENGTH + 1 || length > MAXIMUM_LENGTH) {
                throw MalformedException("session-select offer of $length bytes")
            }
            val body = reader.sub(length)
            val version = body.u16()
            val commands = body.u32()
            body.skip(4)
            val name = body.take(minOf(NAME_LENGTH, body.remaining))
            return SessionSelectOffer(version, commands, decodeName(name))
        }
    }
}

/**
 * The viewer's answer: `u16 length | u16 version | u32 0 | u8 command | u8 0 | char[64] viewer
 * name`, and for [SessionSelectCommand.LOG_IN_AS_SELF] (version 2) the 128-byte credential block
 * sealed under the login's key. The viewer name is what the console user is told the request
 * comes from.
 */
class SessionSelectAnswer(val command: SessionSelectCommand, val viewerName: String, val sealedCredentials: ByteArray = ByteArray(0)) {
    val encoded: ByteArray
        get() {
            val body = WireWriter()
                .u16(if (sealedCredentials.isEmpty()) 1 else 2)
                .u32(0)
                .u8(command.value)
                .u8(0)
                .bytes(encodeName(viewerName))
                .bytes(sealedCredentials)
                .toByteArray()
            return WireWriter().u16(body.size).bytes(body).toByteArray()
        }
}

/**
 * The Mac's verdict: `u16 length (80) | u16 version (1) | u8 status | u8 0 | 76 bytes`, where the
 * 76 bytes are a new offer after a declined request and zeros otherwise.
 */
sealed interface SessionSelectResult {
    data object Accepted : SessionSelectResult

    /** The console user declined. The offer stands again, and the viewer may answer it. */
    data class Declined(val offer: SessionSelectOffer) : SessionSelectResult

    companion object {
        fun parse(reader: WireReader): SessionSelectResult {
            val length = reader.u16()
            if (length < 4 || length > SessionSelectOffer.MAXIMUM_LENGTH) throw MalformedException("session-select result of $length bytes")
            val body = reader.sub(length)
            body.u16()
            val status = body.u8()
            body.skip(1)
            if (status == 0) return Accepted
            // A refusal with no usable offer is still a refusal; the console user is unknown.
            val offer = runCatching { SessionSelectOffer.parse(body) }.getOrNull() ?: SessionSelectOffer(commands = 0, consoleUser = "")
            return Declined(offer)
        }
    }
}

/** A name field: UTF-8 cut at a character boundary to leave room for the NUL, then zero-filled. */
internal fun encodeName(name: String): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    var index = 0
    while (index < name.length) {
        val end = name.offsetByCodePoints(index, 1)
        val encoded = name.substring(index, end).toByteArray()
        if (out.size() + encoded.size >= NAME_LENGTH) break
        out.write(encoded)
        index = end
    }
    return out.toByteArray().copyOf(NAME_LENGTH)
}

internal fun decodeName(field: ByteArray): String {
    val end = field.indexOf(0).let { if (it < 0) field.size else it }
    return String(field, 0, end)
}
