// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/ClientMessages.swift and
// EncryptedInput.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

/** Client-to-server message type bytes this client uses or checks for. */
object ClientMessageType {
    const val SET_PIXEL_FORMAT = 0x00
    const val SET_ENCODINGS = 0x02
    const val FRAMEBUFFER_UPDATE_REQUEST = 0x03
    const val KEY_EVENT = 0x04
    const val POINTER_EVENT = 0x05
    const val AUTO_FRAMEBUFFER_UPDATE = 0x09
    const val SET_MODE = 0x0a
    const val SET_DISPLAY = 0x0d
    const val ENCRYPTED_INPUT_EVENT = 0x10
    const val SET_ENCRYPTION = 0x12
    const val AUTO_PASTEBOARD = 0x15
    const val EVENT2 = 0x17
    const val VIEWER_INFO = 0x21
}

/** Framebuffer encodings and pseudo-encodings. */
object Encoding {
    const val RAW = 0
    const val ZLIB = 6
    const val ZRLE = 16
    const val DESKTOP_SIZE = -223
    const val LAST_RECT = -224

    const val APPLE_MEDIA_STREAM = 0x3f2
    const val APPLE_ADAPTIVE = 0x3f3
    const val APPLE_CURSOR_POSITION = 0x44c
    const val APPLE_DISPLAY_INFO = 0x44d
    const val APPLE_USER_INFO = 0x44e
    const val APPLE_REKEY = 0x44f
    const val APPLE_CURSOR_IMAGE = 0x450
    const val APPLE_DISPLAY_LAYOUT = 0x451
    const val APPLE_VENDOR_KEYSYMS = 0x453
    const val APPLE_KEYBOARD_SOURCE = 0x455
    const val APPLE_DEVICE_INFO = 0x456

    /** What every Apple session lists besides its picture codec. Each is decoded or stepped over. */
    private val appleMetadata = listOf(
        RAW, APPLE_CURSOR_POSITION, APPLE_DISPLAY_INFO, APPLE_REKEY, APPLE_CURSOR_IMAGE,
        APPLE_DISPLAY_LAYOUT, APPLE_VENDOR_KEYSYMS, APPLE_KEYBOARD_SOURCE, DESKTOP_SIZE, LAST_RECT,
    )

    /** Standard mode at Full quality: zlib alone, so the Mac has no codec in reserve that this client cannot decode. */
    val standardFull: List<Int> = appleMetadata + ZLIB
}

enum class ViewerMode(val value: Int) { OBSERVE(0), CONTROL(1) }

/** Builders for everything the viewer sends. Each returns the complete message. */
object ClientMessage {
    fun clientInit(flags: Int): ByteArray = byteArrayOf(flags.toByte())

    fun setPixelFormat(format: PixelFormat): ByteArray =
        WireWriter(20).u8(ClientMessageType.SET_PIXEL_FORMAT).zeros(3).also(format::write).toByteArray()

    fun setEncodings(encodings: List<Int>): ByteArray {
        val writer = WireWriter(4 + encodings.size * 4).u8(ClientMessageType.SET_ENCODINGS).u8(0).u16(encodings.size)
        encodings.forEach { writer.i32(it) }
        return writer.toByteArray()
    }

    fun framebufferUpdateRequest(incremental: Boolean, x: Int, y: Int, width: Int, height: Int): ByteArray =
        WireWriter(10).u8(ClientMessageType.FRAMEBUFFER_UPDATE_REQUEST).u8(if (incremental) 1 else 0)
            .u16(x).u16(y).u16(width).u16(height).toByteArray()

    fun keyEvent(keysym: Int, isDown: Boolean): ByteArray =
        WireWriter(8).u8(ClientMessageType.KEY_EVENT).u8(if (isDown) 1 else 0).u16(0).u32(keysym).toByteArray()

    /** [buttonMask] in Apple's numbering on this revision: bit 0 left, bit 1 right, bit 2 centre. */
    fun pointerEvent(buttonMask: Int, x: Int, y: Int): ByteArray =
        WireWriter(6).u8(ClientMessageType.POINTER_EVENT).u8(buttonMask).u16(x).u16(y).toByteArray()

    /**
     * A scroll by a distance, at the pointer (message `0x17`, kind 11). [deltaX] and [deltaY] are in
     * points with the Mac's sign: positive scrolls up and to the left. [continuous]: precise
     * distances from a trackpad rather than wheel notches.
     */
    fun scroll(deltaX: Int, deltaY: Int, x: Int, y: Int, phase: Int = 0, momentumPhase: Int = 0, continuous: Boolean = true): ByteArray {
        val pointsPerLine = 10
        val axes = listOf(deltaX, deltaY, 0)
        val writer = WireWriter(58).u8(ClientMessageType.EVENT2).u8(0).u16(54).u16(1).u16(SCROLL_WHEEL)
        for (points in axes) writer.i16((points / pointsPerLine).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()))
        for (points in axes) writer.i32((points.toLong() * 65536 / pointsPerLine).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
        for (points in axes) writer.i32(points)
        writer.u32(phase).u32(momentumPhase).u32(0).u32(if (continuous) SCROLL_CONTINUOUS else 0)
        writer.u16(x).u16(y)
        return writer.toByteArray()
    }

    private const val SCROLL_WHEEL = 11
    private const val SCROLL_CONTINUOUS = 1 shl 1

    /** The versions Screen Sharing.app gives, which the Mac reads as a capable viewer. */
    private val applicationVersion = listOf<Long>(6, 1, 0)
    private val systemVersion = listOf<Long>(26, 6, 2)

    /** Who the viewer is, and which server messages it handles, as Apple's viewer states them. */
    fun viewerInfo(): ByteArray {
        val writer = WireWriter(66).u8(ClientMessageType.VIEWER_INFO).u8(0).u16(62)
        writer.u16(1) // application class: generic viewer
        writer.u32(2) // application id: Screen Sharing
        (applicationVersion + systemVersion).forEach { writer.u32(it) }
        val bitmap = ByteArray(32)
        bitmap[0] = 0xb0.toByte()
        bitmap[2] = 0x0c
        bitmap[3] = 0x03
        bitmap[4] = 0x90.toByte()
        bitmap[10] = 0x40
        return writer.bytes(bitmap).toByteArray()
    }

    fun setMode(mode: ViewerMode): ByteArray = WireWriter(4).u8(ClientMessageType.SET_MODE).u8(0).u16(mode.value).toByteArray()

    /** `SetEncryption 1`: the viewer will seal what it sends from the rekey on. */
    fun startEncryption(): ByteArray = hex("120000010001000100000001")

    /** `SetEncryption 2`: the Mac may seal what it sends. */
    fun enableInboundDecryption(): ByteArray = hex("1200000200010000")

    fun autoPasteboard(enabled: Boolean): ByteArray =
        byteArrayOf(ClientMessageType.AUTO_PASTEBOARD.toByte(), 0, 0, if (enabled) 1 else 2, 0, 0, 0, 0)

    /**
     * Arms the Mac's automatic updates over an area. [intervalMicros] `null` turns them off
     * (`0xffffffff`).
     */
    fun autoFramebufferUpdate(intervalMicros: Long?, width: Int, height: Int): ByteArray =
        WireWriter(16).u8(ClientMessageType.AUTO_FRAMEBUFFER_UPDATE).u8(0).u16(1)
            .u32(intervalMicros?.coerceIn(0, 0xfffffffeL) ?: 0xffffffffL)
            .u16(0).u16(0).u16(width).u16(height).toByteArray()

    /** Shows one display, or every display side by side with [id] `null`. */
    fun setDisplay(id: Long?): ByteArray =
        WireWriter(8).u8(ClientMessageType.SET_DISPLAY).u8(if (id == null) 1 else 0).u16(0).u32(id ?: 0).toByteArray()
}

/**
 * `EncryptedInputEvent` (`0x10`): a key or pointer event as Screen Sharing.app sends every one of
 * them, `10 | u8 flags | one AES-128-ECB block under the record layer's key`.
 */
object EncryptedInput {
    const val BLOCK_LENGTH = 16

    /**
     * The flag byte this client sends: nothing but the event. The Mac then counts clicks itself, from
     * the elapsed times, and maps a key by its keysym.
     */
    const val PLAIN_FLAGS = 0x00

    /** Six zero bytes, microseconds since the previous event, `ff`, Apple's button mask, x, y. */
    fun pointerBlock(buttonMask: Int, x: Int, y: Int, elapsedMicroseconds: Long): ByteArray =
        WireWriter(BLOCK_LENGTH).zeros(6).u32(elapsedMicroseconds).u8(0xff).u8(buttonMask).u16(x).u16(y).toByteArray()

    /** `ff`, the down flag, the keysym, microseconds since the previous event, six zero bytes for a key code. */
    fun keyBlock(keysym: Int, isDown: Boolean, elapsedMicroseconds: Long): ByteArray =
        WireWriter(BLOCK_LENGTH).u8(0xff).u8(if (isDown) 1 else 0).u32(keysym).u32(elapsedMicroseconds).zeros(6).toByteArray()

    fun message(flags: Int, sealedBlock: ByteArray): ByteArray =
        WireWriter(2 + BLOCK_LENGTH).u8(ClientMessageType.ENCRYPTED_INPUT_EVENT).u8(flags).bytes(sealedBlock).toByteArray()

    sealed interface Event {
        data class Pointer(val buttonMask: Int, val x: Int, val y: Int) : Event

        data class Key(val keysym: Int, val isDown: Boolean) : Event
    }

    /** Reads a decrypted block; `null` when it carries neither marker. */
    fun parse(block: ByteArray): Event? {
        if (block.size != BLOCK_LENGTH) return null
        val b = IntArray(BLOCK_LENGTH) { block[it].toInt() and 0xff }
        if (b[10] == 0xff && b[0] == 0) return Event.Pointer(b[11], (b[12] shl 8) or b[13], (b[14] shl 8) or b[15])
        if (b[0] == 0xff) return Event.Key((b[2] shl 24) or (b[3] shl 16) or (b[4] shl 8) or b[5], b[1] != 0)
        return null
    }
}
