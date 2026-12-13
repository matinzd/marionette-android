// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/ServerMessages.swift and
// FileTransfer.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

/** Server-to-client message type bytes. */
object ServerMessageType {
    const val FRAMEBUFFER_UPDATE = 0x00
    const val BELL = 0x02
    const val CUT_TEXT = 0x03
    const val STATUS = 0x14
    const val ACCESSIBILITY = 0x15
    const val DROP_DESTINATION = 0x1e
    const val PASTEBOARD = 0x1f
    const val DRAG_PASTEBOARD = 0x20
    const val FILE_TRANSFER = 0x22
    const val USER_REQUEST = 0x23
    const val SYSTEM_INFO = 0x51
}

/** Status notifications a Mac sends once the viewer has identified itself. */
object MiscStatus {
    /** The Mac's user ended the session; the connection closes next. */
    const val SESSION_ENDED_BY_USER = 1
    const val PASTEBOARD_CHANGED = 2

    /** Sent when nothing else has been for two seconds. */
    const val HEARTBEAT = 4
    const val CONTROL_ALLOWED = 9
    const val OBSERVE_ONLY = 10
    const val POINTER_HIDDEN = 11
    const val POINTER_SHOWN = 12
}

sealed interface RectangleBody {
    /** Uncompressed pixels in the session's pixel format. */
    class Raw(val pixels: ByteArray) : RectangleBody

    /** The next chunk of the session's shared deflate stream, inflating to raw pixels. */
    class Zlib(val deflated: ByteArray) : RectangleBody

    /** A wrapped key and IV for the record layer. */
    class Rekey(val body: ByteArray) : RectangleBody

    /** Stores a cursor shape (non-empty [deflated]) or selects a stored one (empty). */
    class CursorImage(val cacheId: Long, val deflated: ByteArray) : RectangleBody

    /** The pointer's position, in the header's x and y. */
    data object CursorPosition : RectangleBody

    data class Layout(val layout: DisplayLayout) : RectangleBody

    data object DesktopSize : RectangleBody

    data object LastRectangle : RectangleBody

    /** Something this client lists or must frame but has no use for; already stepped over. */
    data object Ignored : RectangleBody

    /** Length-framed metadata whose fields could not be read, stepped over by its length. */
    data class Unusable(val reason: String) : RectangleBody
}

class Rectangle(val x: Int, val y: Int, val width: Int, val height: Int, val encoding: Int, val body: RectangleBody)

sealed interface ServerEvent {
    data class UpdateBegan(val rectangleCount: Int) : ServerEvent

    class Rect(val rectangle: Rectangle) : ServerEvent

    data object UpdateEnded : ServerEvent

    data object Bell : ServerEvent

    data class CutText(val text: String) : ServerEvent

    data class Status(val code: Int) : ServerEvent

    /**
     * A pasteboard archive, stepped over: this client does not read Apple's archive format yet.
     * [isPromisesOnly] says it lists flavours without their data.
     */
    data class Pasteboard(val token: Long, val isPromisesOnly: Boolean, val compressedLength: Int) : ServerEvent

    /** Something the Mac said that this client does not act on, already stepped over; for logs. */
    data class Notice(val description: String) : ServerEvent
}

/**
 * Turns the server's byte stream into events, one rectangle or message at a time, reading
 * exactly as many bytes as each needs: after a rekey rectangle the next byte is ciphertext.
 *
 * Sizes taken from the wire are capped before anything is read or allocated, so a hostile length
 * ends the session instead of exhausting memory.
 */
class ServerMessageParser {
    /** The format rectangles arrive in; set to whatever the client last asked for. */
    var pixelFormat: PixelFormat = PixelFormat.BGRX

    private var rectanglesRemaining: Int? = null

    /** True between the header of a framebuffer update and its last rectangle. */
    val isInsideUpdate: Boolean get() = rectanglesRemaining != null

    fun next(reader: WireReader): ServerEvent {
        val remaining = rectanglesRemaining
        if (remaining != null) {
            if (remaining == 0) {
                rectanglesRemaining = null
                return ServerEvent.UpdateEnded
            }
            val rectangle = parseRectangle(reader)
            rectanglesRemaining = if (rectangle.body == RectangleBody.LastRectangle) 0 else remaining - 1
            return ServerEvent.Rect(rectangle)
        }
        val event = parseMessage(reader)
        if (event is ServerEvent.UpdateBegan) rectanglesRemaining = event.rectangleCount
        return event
    }

    private fun parseMessage(reader: WireReader): ServerEvent {
        val type = reader.u8()
        when (type) {
            ServerMessageType.FRAMEBUFFER_UPDATE -> {
                reader.skip(1)
                return ServerEvent.UpdateBegan(reader.u16())
            }
            ServerMessageType.BELL -> return ServerEvent.Bell
            ServerMessageType.CUT_TEXT -> {
                reader.skip(3)
                val length = capped(reader.u32(), MAXIMUM_CUT_TEXT, "cut text")
                return ServerEvent.CutText(String(reader.take(length), Charsets.ISO_8859_1))
            }
            ServerMessageType.STATUS -> {
                reader.skip(1)
                val body = reader.sub(reader.u16())
                if (body.remaining < 4) return ServerEvent.Notice("status of ${body.remaining} bytes stepped over")
                body.skip(2) // version
                return ServerEvent.Status(body.u16())
            }
            ServerMessageType.ACCESSIBILITY -> {
                // Feature, message and reply-to words, then a length: host order, little-endian.
                reader.skip(12)
                val length = reader.u8() or (reader.u8() shl 8)
                reader.skip(length)
                return ServerEvent.Notice("accessibility message of $length bytes")
            }
            ServerMessageType.USER_REQUEST -> {
                reader.skip(1)
                // The fixed part is read whatever the length says.
                reader.skip(maxOf(reader.u16(), 14))
                return ServerEvent.Notice("user request")
            }
            ServerMessageType.SYSTEM_INFO -> {
                reader.skip(1)
                reader.skip(capped(reader.u32(), MAXIMUM_SYSTEM_INFO, "system info"))
                return ServerEvent.Notice("system info")
            }
            ServerMessageType.PASTEBOARD -> {
                reader.skip(1)
                val flags = reader.u8()
                reader.skip(1)
                val token = reader.u32()
                capped(reader.u32(), MAXIMUM_PASTEBOARD, "pasteboard archive")
                val compressed = capped(reader.u32(), MAXIMUM_PASTEBOARD, "pasteboard")
                reader.skip(compressed)
                return ServerEvent.Pasteboard(token, flags and 1 != 0, compressed)
            }
            ServerMessageType.DROP_DESTINATION -> {
                reader.skip(3 + 4)
                reader.skip(capped(reader.u32(), 4096, "drop path"))
                return ServerEvent.Notice("drop destination")
            }
            ServerMessageType.DRAG_PASTEBOARD -> {
                reader.skip(3 + 4)
                capped(reader.u32(), MAXIMUM_PASTEBOARD, "drag archive")
                reader.skip(capped(reader.u32(), MAXIMUM_PASTEBOARD, "drag"))
                return ServerEvent.Notice("drag")
            }
            ServerMessageType.FILE_TRANSFER -> {
                reader.skip(1)
                val length = reader.u32()
                if (length < 8 || length > MAXIMUM_FILE_TRANSFER) throw MalformedException("file transfer message of $length bytes")
                reader.skip(length.toInt())
                return ServerEvent.Notice("file transfer")
            }
            // The stream has no framing above the record layer, so an unknown type cannot be
            // stepped over: there is no telling where the next message starts.
            else -> throw MalformedException("server message type 0x%02x".format(type))
        }
    }

    private fun parseRectangle(reader: WireReader): Rectangle {
        val x = reader.u16()
        val y = reader.u16()
        val width = reader.u16()
        val height = reader.u16()
        val encoding = reader.i32()
        val body: RectangleBody = when (encoding) {
            Encoding.RAW -> {
                val length = width.toLong() * height * pixelFormat.bytesPerPixel
                RectangleBody.Raw(reader.take(capped(length, MAXIMUM_PIXEL_PAYLOAD, "raw rectangle")))
            }
            Encoding.ZLIB -> RectangleBody.Zlib(reader.take(capped(reader.u32(), MAXIMUM_PIXEL_PAYLOAD, "zlib rectangle")))
            Encoding.ZRLE, Encoding.APPLE_ADAPTIVE -> {
                reader.skip(capped(reader.u32(), MAXIMUM_PIXEL_PAYLOAD, "rectangle"))
                RectangleBody.Ignored
            }
            Encoding.APPLE_REKEY -> RectangleBody.Rekey(reader.take(RecordKeys.REKEY_LENGTH))
            Encoding.APPLE_CURSOR_IMAGE -> {
                val cacheId = reader.u32()
                RectangleBody.CursorImage(cacheId, reader.take(capped(reader.u32(), MAXIMUM_CURSOR_PAYLOAD, "cursor image")))
            }
            Encoding.APPLE_CURSOR_POSITION -> RectangleBody.CursorPosition
            Encoding.APPLE_DISPLAY_LAYOUT -> {
                val payload = reader.sub(reader.u16())
                try {
                    RectangleBody.Layout(DisplayLayout.parse(payload))
                } catch (error: java.io.IOException) {
                    // Its length still frames it, so the stream after it is intact.
                    RectangleBody.Unusable(error.message ?: "cut short")
                }
            }
            Encoding.APPLE_KEYBOARD_SOURCE, Encoding.APPLE_VENDOR_KEYSYMS, Encoding.APPLE_DEVICE_INFO,
            Encoding.APPLE_USER_INFO, Encoding.APPLE_MEDIA_STREAM,
            -> {
                reader.skip(reader.u16())
                RectangleBody.Ignored
            }
            Encoding.APPLE_DISPLAY_INFO -> {
                // The older display list: ten bytes of header ending in a count, then 0x1c per screen.
                reader.skip(8)
                reader.skip(reader.u16() * 0x1c)
                RectangleBody.Ignored
            }
            Encoding.DESKTOP_SIZE -> RectangleBody.DesktopSize
            Encoding.LAST_RECT -> RectangleBody.LastRectangle
            else -> throw MalformedException("rectangle encoding 0x%x was never requested".format(encoding))
        }
        return Rectangle(x, y, width, height, encoding, body)
    }

    private fun capped(length: Long, limit: Int, what: String): Int {
        if (length > limit) throw MalformedException("$what of $length bytes")
        return length.toInt()
    }

    companion object {
        /** Largest pixel payload accepted for one rectangle: an uncompressed 5K frame with headroom. */
        const val MAXIMUM_PIXEL_PAYLOAD = 96 shl 20
        const val MAXIMUM_CURSOR_PAYLOAD = 1 shl 20
        const val MAXIMUM_PASTEBOARD = 100 shl 20
        const val MAXIMUM_CUT_TEXT = 1 shl 20
        const val MAXIMUM_SYSTEM_INFO = 16 shl 20
        const val MAXIMUM_FILE_TRANSFER = 65536 + 16384
    }
}
