// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/Wire.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Bytes from the peer that can never be a valid message. */
class MalformedException(message: String) : IOException(message)

/**
 * Reads big-endian fields. Every length taken from the wire goes through [take] or [skip]; callers
 * cap a length before they take it, so a hostile one cannot cause a huge allocation.
 *
 * The package has no Android imports, so all of it runs in plain JVM tests.
 */
abstract class WireReader {
    abstract fun u8(): Int

    /** The next [count] bytes. */
    abstract fun take(count: Int): ByteArray

    open fun skip(count: Int) {
        take(count)
    }

    fun u16(): Int = (u8() shl 8) or u8()

    fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

    fun u64(): Long = (u32() shl 32) or u32()

    fun i16(): Int = u16().toShort().toInt()

    fun i32(): Int = u32().toInt()

    fun f64(): Double = Double.fromBits(u64())

    /** A bounded reader over the next [count] bytes, which are consumed from this one. */
    fun sub(count: Int): ArrayReader = ArrayReader(take(count))
}

/**
 * A reader over bytes in hand: the end of a length-framed field. Reading past it is malformed,
 * never a wait for more.
 */
class ArrayReader(private val data: ByteArray, private var offset: Int = 0) : WireReader() {
    val remaining: Int get() = data.size - offset
    val isAtEnd: Boolean get() = remaining == 0

    private fun require(count: Int) {
        if (count < 0) throw MalformedException("negative length")
        if (count > remaining) throw MalformedException("a field runs ${count - remaining} bytes past the end of its ${data.size}-byte message")
    }

    override fun u8(): Int {
        require(1)
        return data[offset++].toInt() and 0xff
    }

    override fun take(count: Int): ByteArray {
        require(count)
        return data.copyOfRange(offset, offset + count).also { offset += count }
    }

    override fun skip(count: Int) {
        require(count)
        offset += count
    }

    fun rest(): ByteArray = take(remaining)
}

/** A reader over a live stream: a field that has not arrived is waited for. */
class StreamReader(private val input: InputStream) : WireReader() {
    override fun u8(): Int {
        val value = input.read()
        if (value < 0) throw EOFException("the connection closed")
        return value
    }

    override fun take(count: Int): ByteArray {
        if (count < 0) throw MalformedException("negative length")
        val bytes = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(bytes, read, count - read)
            if (n < 0) throw EOFException("the connection closed")
            read += n
        }
        return bytes
    }

    override fun skip(count: Int) {
        if (count < 0) throw MalformedException("negative length")
        // In pieces, so a large skip does not allocate its whole length.
        var left = count
        while (left > 0) {
            val piece = minOf(left, 1 shl 16)
            take(piece)
            left -= piece
        }
    }
}

/** Builds a message from big-endian fields. */
class WireWriter(capacity: Int = 64) {
    private val out = ByteArrayOutputStream(capacity)

    val size: Int get() = out.size()

    fun u8(value: Int) = apply { out.write(value and 0xff) }

    fun u16(value: Int) = apply {
        u8(value shr 8)
        u8(value)
    }

    fun u32(value: Long) = apply {
        u16((value shr 16).toInt())
        u16(value.toInt())
    }

    fun u32(value: Int) = u32(value.toLong() and 0xffffffffL)

    fun u64(value: Long) = apply {
        u32(value ushr 32)
        u32(value and 0xffffffffL)
    }

    fun i16(value: Int) = u16(value and 0xffff)

    fun i32(value: Int) = u32(value)

    fun f32(value: Float) = u32(value.toRawBits())

    fun f64(value: Double) = u64(value.toRawBits())

    fun bytes(bytes: ByteArray) = apply { out.write(bytes) }

    fun zeros(count: Int) = apply { out.write(ByteArray(count)) }

    /** Pads with zeros up to [length] total bytes. */
    fun pad(length: Int) = apply { if (size < length) zeros(length - size) }

    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Hex with spaces and line breaks ignored, for fixtures. */
internal fun hex(text: String): ByteArray {
    val digits = text.filter { !it.isWhitespace() }
    require(digits.length % 2 == 0) { "odd hex length" }
    return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
