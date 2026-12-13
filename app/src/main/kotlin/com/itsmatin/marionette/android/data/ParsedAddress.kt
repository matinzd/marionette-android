// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/ComputerConfiguration.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.data

/**
 * An address as typed in the editor: `host`, `host:port`, `user@host:port`, `vnc://user@host:port/`,
 * `[v6]:port` or a bare IPv6 literal.
 */
data class ParsedAddress(val host: String, val port: Int? = null, val username: String? = null) {
    companion object {
        /** Returns `null` when [text] is not a usable address. */
        fun parse(text: String): ParsedAddress? {
            var rest = text.trim()
            if (rest.isEmpty()) return null
            val scheme = rest.indexOf("://")
            if (scheme >= 0) {
                if (rest.substring(0, scheme).lowercase() !in setOf("vnc", "rfb")) return null
                rest = rest.substring(scheme + 3)
            }
            rest = rest.substringBefore('/')
            var username: String? = null
            val at = rest.lastIndexOf('@')
            if (at >= 0) {
                username = rest.substring(0, at).ifEmpty { null }
                rest = rest.substring(at + 1)
            }
            val host: String
            var port: Int? = null
            val close = rest.indexOf(']')
            if (rest.startsWith("[") && close >= 0) {
                host = rest.substring(1, close)
                val tail = rest.substring(close + 1)
                if (tail.startsWith(":")) {
                    port = parsePort(tail.substring(1)) ?: return null
                } else if (tail.isNotEmpty()) {
                    return null
                }
            } else if (rest.count { it == ':' } == 1) {
                host = rest.substringBefore(':')
                port = parsePort(rest.substringAfter(':')) ?: return null
            } else {
                // No colon, or several: a bare IPv6 literal.
                host = rest
            }
            if (host.isEmpty() || host.any { it.isWhitespace() || it == '[' || it == ']' }) return null
            return ParsedAddress(host, port, username)
        }

        /** A TCP port, 1 to 65535. */
        fun parsePort(text: String): Int? =
            text.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in 1..65535 }
    }
}
