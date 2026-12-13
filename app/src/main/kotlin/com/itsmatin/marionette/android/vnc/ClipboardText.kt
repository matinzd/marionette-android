// Ported from Marionette for iOS (Packages/SwiftVNCClient/Sources/SwiftVNCClient/VNCClient.swift,
// `clipboardText`), Copyright © 2026 Turing Software, LLC, licensed under GPL-3.0-or-later.
package com.itsmatin.marionette.android.vnc

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Text as classic RFB cut text carries it. */
object ClipboardText {
    /**
     * Text a server sent. Classic cut text should be Latin-1, but many servers send UTF-8, so it is
     * read as UTF-8 when it is valid UTF-8. Line ends become line feeds and trailing NULs go.
     */
    fun decode(bytes: ByteArray): String {
        var end = bytes.size
        while (end > 0 && bytes[end - 1] == 0.toByte()) end--
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, end))
                .toString()
        } catch (_: CharacterCodingException) {
            String(bytes, 0, end, Charsets.ISO_8859_1)
        }
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    /**
     * Text to send. Classic cut text is Latin-1 with line feeds; characters Latin-1 cannot carry
     * become "?". (The extended clipboard, which is UTF-8, is not used yet: see vnc_jni.c.)
     */
    fun encode(text: String): ByteArray {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val codePoints = normalized.codePoints().toArray()
        return ByteArray(codePoints.size) { index -> codePoints[index].let { if (it <= 0xff) it.toByte() else '?'.code.toByte() } }
    }
}
