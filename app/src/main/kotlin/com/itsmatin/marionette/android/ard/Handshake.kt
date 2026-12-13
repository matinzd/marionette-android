// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/Handshake.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

/** The twelve bytes each side opens with. */
data class ProtocolVersion(val major: Int, val minor: Int) {
    override fun toString(): String = "%03d.%03d".format(major, minor)

    val encoded: ByteArray get() = "RFB $this\n".toByteArray(Charsets.US_ASCII)

    companion object {
        /** Apple's own revision. A Mac only speaks its extensions to a viewer that answers with it. */
        val APPLE = ProtocolVersion(3, 889)

        const val LENGTH = 12

        fun parse(reader: WireReader): ProtocolVersion {
            val bytes = reader.take(LENGTH)
            if (bytes.any { it < 0 }) throw MalformedException("not an RFB version line")
            val text = String(bytes, Charsets.US_ASCII)
            if (!text.startsWith("RFB ") || !text.endsWith("\n")) throw MalformedException("not an RFB version line")
            val parts = text.substring(4, 11).split('.')
            val major = parts.getOrNull(0)?.takeIf { it.length == 3 && it.all(Char::isDigit) }?.toInt()
            val minor = parts.getOrNull(1)?.takeIf { it.length == 3 && it.all(Char::isDigit) }?.toInt()
            if (parts.size != 2 || major == null || minor == null) throw MalformedException("unreadable RFB version")
            return ProtocolVersion(major, minor)
        }
    }
}

/** RFB security types a Mac lists. */
object SecurityType {
    const val NONE = 1
    const val VNC_PASSWORD = 2
    const val DIFFIE_HELLMAN = 30
    const val RSA = 33
    const val KERBEROS = 35
    const val SRP = 36

    /**
     * A Mac rather than another server of Apple's protocol (wayshare on Linux): every Mac seen
     * offers types 30 and 33 beside 36; wayshare offers 36 alone.
     */
    fun isMac(offered: List<Int>): Boolean = DIFFIE_HELLMAN in offered || RSA in offered
}

/** The server's list of security types, or its refusal. */
sealed interface SecurityOffer {
    data class Types(val types: List<Int>) : SecurityOffer

    data class Refused(val reason: String) : SecurityOffer

    companion object {
        fun parse(reader: WireReader): SecurityOffer {
            val count = reader.u8()
            if (count == 0) {
                val length = reader.u32()
                if (length > 4096) throw MalformedException("refusal reason of $length bytes")
                return Refused(String(reader.take(length.toInt())))
            }
            return Types(reader.take(count).map { it.toInt() and 0xff })
        }
    }
}

data class PixelFormat(
    val bitsPerPixel: Int,
    val depth: Int,
    val isBigEndian: Boolean,
    val isTrueColour: Boolean,
    val redMax: Int,
    val greenMax: Int,
    val blueMax: Int,
    val redShift: Int,
    val greenShift: Int,
    val blueShift: Int,
) {
    val bytesPerPixel: Int get() = bitsPerPixel / 8

    fun write(writer: WireWriter) {
        writer.u8(bitsPerPixel).u8(depth).u8(if (isBigEndian) 1 else 0).u8(if (isTrueColour) 1 else 0)
        writer.u16(redMax).u16(greenMax).u16(blueMax)
        writer.u8(redShift).u8(greenShift).u8(blueShift).zeros(3)
    }

    companion object {
        /**
         * 32 bits, little-endian, blue in the low byte: B, G, R, X. A Mac's native format. Read as a
         * little-endian int it is `0xXXRRGGBB`, an Android colour once the top byte is made opaque.
         */
        val BGRX = PixelFormat(32, 24, false, true, 255, 255, 255, 16, 8, 0)

        fun parse(reader: WireReader): PixelFormat {
            val format = PixelFormat(
                reader.u8(), reader.u8(), reader.u8() != 0, reader.u8() != 0,
                reader.u16(), reader.u16(), reader.u16(), reader.u8(), reader.u8(), reader.u8(),
            )
            reader.skip(3)
            if (format.bitsPerPixel !in listOf(8, 16, 32)) throw MalformedException("${format.bitsPerPixel} bits per pixel")
            return format
        }
    }
}

object ClientInitFlags {
    /** Leave other viewers connected. */
    const val SHARED = 0x01

    /** Ask for the session-select exchange when someone else is at the console. */
    const val SESSION_SELECT = 0x40

    /** Ask for Apple's extended ServerInit. */
    const val EXTENDED = 0x80
}

/** A set of message types, one bit each, most significant bit first within each byte. */
class MessageBitmap(val bytes: ByteArray) {
    fun contains(type: Int): Boolean {
        val index = type / 8
        return index < bytes.size && bytes[index].toInt() and (0x80 ushr (type % 8)) != 0
    }

    val types: List<Int> get() = (0 until minOf(bytes.size * 8, 256)).filter(::contains)

    companion object {
        fun of(types: Iterable<Int>, byteCount: Int): MessageBitmap {
            val bytes = ByteArray(byteCount)
            for (type in types) if (type / 8 < byteCount) bytes[type / 8] = (bytes[type / 8].toInt() or (0x80 ushr (type % 8))).toByte()
            return MessageBitmap(bytes)
        }
    }
}

/** What a Mac says about itself once the login is accepted. */
class ServerInit(
    val framebufferWidth: Int,
    val framebufferHeight: Int,
    val pixelFormat: PixelFormat,
    val name: String,
    /** The flags word of the extended form; `null` in the plain form. */
    val flags: Long?,
    /** One bit per client message type the Mac accepts; `null` in the plain form. */
    val acceptedMessages: MessageBitmap?,
) {
    fun hasFlag(flag: Long): Boolean = flags != null && flags and flag != 0L

    companion object {
        /** Control is refused; the viewer may only watch. */
        const val FLAG_OBSERVE_ONLY = 0x01L
        const val FLAG_MAY_CONTROL = 0x02L

        /** A session-select offer follows ServerInit. */
        const val FLAG_SESSION_SELECT_FOLLOWS = 0x04L
        const val FLAG_CAPTURE_NOT_PERMITTED = 0x08L
        const val FLAG_EXTENDED = 0x10L

        private const val MAXIMUM_NAME_LENGTH = 4096
        private const val EXTENDED_HEADER_LENGTH = 22

        fun parse(reader: WireReader, extended: Boolean): ServerInit {
            val width = reader.u16()
            val height = reader.u16()
            val format = PixelFormat.parse(reader)
            val length = reader.u32()
            if (length > MAXIMUM_NAME_LENGTH) throw MalformedException("ServerInit name of $length bytes")
            var name = reader.take(length.toInt())
            var flags: Long? = null
            var bitmap: MessageBitmap? = null
            // In the extended form the "name" is a zero word, a flags word and a bitmap, then the name.
            // A Mac sets the extended flag; wayshare's word is only its display count.
            if (extended && length >= EXTENDED_HEADER_LENGTH) {
                val probe = ArrayReader(name)
                if (probe.u16() == 0) {
                    flags = probe.u32()
                    bitmap = MessageBitmap(probe.take(16))
                    name = probe.rest()
                }
            }
            return ServerInit(width, height, format, String(name), flags, bitmap)
        }
    }
}
