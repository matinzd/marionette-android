package com.itsmatin.marionette.android.vnc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardTest {
    @Test
    fun decodeReadsUtf8WhenValidAndLatin1Otherwise() {
        assertEquals("héllo", ClipboardText.decode("héllo".toByteArray(Charsets.UTF_8)))
        assertEquals("héllo", ClipboardText.decode(byteArrayOf(0x68, 0xe9.toByte(), 0x6c, 0x6c, 0x6f)))
        assertEquals("a\nb\nc", ClipboardText.decode("a\r\nb\rc\u0000\u0000".toByteArray()))
    }

    @Test
    fun encodeIsLatin1WithLineFeeds() {
        assertArrayEquals(byteArrayOf(0x61, 0x0a, 0xe9.toByte(), '?'.code.toByte(), '?'.code.toByte()), ClipboardText.encode("a\r\né€👍"))
    }

    @Test
    fun remoteCopiesArriveOnceAndEchoesAreDropped() {
        val bridge = ClipboardBridge(enabled = true)
        assertEquals("one", bridge.fromRemote("one"))
        assertNull("a repeat is not news", bridge.fromRemote("one"))
        assertEquals("pasted", bridge.toRemote("pasted"))
        assertNull("the server announcing our own text", bridge.fromRemote("pasted"))
        assertEquals("after a paste, the server's old text is news again", "one", bridge.fromRemote("one"))
        assertNull(bridge.fromRemote(""))
    }

    @Test
    fun sharingOffCarriesNothing() {
        val bridge = ClipboardBridge(enabled = false)
        assertNull(bridge.fromRemote("one"))
        assertNull(bridge.toRemote("two"))
    }
}
