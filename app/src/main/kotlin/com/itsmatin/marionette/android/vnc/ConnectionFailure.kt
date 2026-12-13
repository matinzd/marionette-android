// Ported from Marionette for iOS (Packages/RemoteDesktopCore/Sources/RemoteDesktopCore/Errors.swift and
// Packages/SwiftVNCClient/Sources/VNCBackend/VNCBackend.swift), Copyright © 2026 Turing Software, LLC,
// licensed under the Apache License, Version 2.0 (VNCBackend.swift: GPL-3.0-or-later).
package com.itsmatin.marionette.android.vnc

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Something the person can do about a failure. The session screen turns these into buttons. */
enum class RecoveryAction(val helpTopic: HelpTopic? = null) {
    RETRY,
    EDIT_CREDENTIALS,
    EDIT_CONNECTION,
    CONNECT_WITHOUT_VERIFYING,

    /** Open this app's page in the system settings, where its permissions are granted. */
    OPEN_SETTINGS,
    SHOW_SCREEN_SHARING_HELP(HelpTopic.ENABLE_SCREEN_SHARING),
    SHOW_LOCAL_NETWORK_HELP(HelpTopic.LOCAL_NETWORK),
}

/** Short instructions for something done on the computer or in this device's settings. */
enum class HelpTopic { ENABLE_SCREEN_SHARING, LOCAL_NETWORK }

/** Why a connection attempt did not produce a session. */
sealed interface ConnectionFailure {
    /** The host name did not resolve, or nothing answered. */
    data class Unreachable(val host: String, val detail: String?) : ConnectionFailure

    data object TimedOut : ConnectionFailure

    /**
     * The server refused the password, or the person cancelled the sign-in ([cancelled]). [detail]
     * is the server's text, if it sent any.
     */
    data class AuthenticationFailed(val detail: String?, val cancelled: Boolean = false) : ConnectionFailure

    /** The server turned the connection away. */
    data class PermissionDenied(val detail: String?) : ConnectionFailure

    /** The server speaks something this client cannot use (for example only Apple's own logins). */
    data class UnsupportedServer(val detail: String?) : ConnectionFailure

    /** Another viewer holds the screen. */
    data class Busy(val detail: String) : ConnectionFailure

    /** The server does not speak Apple's protocol (another RFB version). Nothing was sent to it. */
    data class OtherProtocol(val detail: String?) : ConnectionFailure

    /** The server sent something that breaks the protocol. */
    data class ProtocolViolation(val detail: String?) : ConnectionFailure

    /**
     * The Mac accepted the password but could not prove it holds the account: it may not be the
     * computer meant. Nothing more was sent.
     */
    data object ServerNotAuthenticated : ConnectionFailure

    /**
     * The computer proved its identity before, and what answered now cannot. Nothing was sent.
     * The person may go ahead without the check, unless its sessions were also encrypted
     * ([encryptedBefore]): nothing but the Apple rung encrypts, so there is no way ahead in clear.
     */
    data class IdentityUnverifiable(val computerName: String, val encryptedBefore: Boolean = false) : ConnectionFailure

    /** The session would not be encrypted where it must be. Stopped before anything was sent. */
    data class NotEncrypted(val detail: String?) : ConnectionFailure

    data object Cancelled : ConnectionFailure

    val recoveryActions: List<RecoveryAction>
        get() = when (this) {
            is Unreachable -> listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION, RecoveryAction.SHOW_SCREEN_SHARING_HELP)
            TimedOut -> listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION)
            is AuthenticationFailed -> listOf(RecoveryAction.EDIT_CREDENTIALS, RecoveryAction.RETRY)
            is PermissionDenied -> listOf(RecoveryAction.EDIT_CREDENTIALS, RecoveryAction.RETRY, RecoveryAction.SHOW_SCREEN_SHARING_HELP)
            is UnsupportedServer, is OtherProtocol -> listOf(RecoveryAction.EDIT_CONNECTION)
            is Busy -> listOf(RecoveryAction.RETRY)
            is ProtocolViolation -> listOf(RecoveryAction.RETRY)
            ServerNotAuthenticated -> listOf(RecoveryAction.EDIT_CONNECTION)
            is IdentityUnverifiable -> if (encryptedBefore) {
                listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION)
            } else {
                listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION, RecoveryAction.CONNECT_WITHOUT_VERIFYING)
            }
            is NotEncrypted -> listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION)
            Cancelled -> emptyList()
        }

    companion object {
        /** A failure to open the TCP connection. */
        fun forSocket(error: IOException, host: String): ConnectionFailure = when (error) {
            is SocketTimeoutException -> TimedOut
            is UnknownHostException -> Unreachable(host, null)
            is ConnectException, is NoRouteToHostException -> Unreachable(host, error.message)
            else -> Unreachable(host, error.message)
        }

        /** A failed RFB handshake. Details are the server's own words; `null` lets the screen explain. */
        fun forHandshake(failure: HandshakeFailure, host: String): ConnectionFailure {
            val reason = failure.reason.ifBlank { null }
            return when (failure.kind) {
                HandshakeFailure.Kind.REFUSED -> forRefusal(failure.reason)
                HandshakeFailure.Kind.REJECTED -> AuthenticationFailed(reason)
                HandshakeFailure.Kind.TOO_MANY_ATTEMPTS -> AuthenticationFailed(reason)
                // Only None and VNC Authentication are offered to the server (see vnc_jni.c).
                HandshakeFailure.Kind.UNSUPPORTED_AUTHENTICATION -> UnsupportedServer(null)
                // The session asks for a password first; reaching here means none was given.
                HandshakeFailure.Kind.PASSWORD_NEEDED -> AuthenticationFailed(null)
                HandshakeFailure.Kind.OTHER -> Unreachable(host, reason)
            }
        }

        /**
         * A server that turned the connection away before authentication, by what it said. TigerVNC
         * and RealVNC refuse with "Too many security failures" for a while after wrong passwords;
         * asking for the password again would only make that longer.
         */
        fun forRefusal(reason: String): ConnectionFailure {
            val text = reason.lowercase()
            return when {
                "too many" in text -> AuthenticationFailed(reason)
                "security type" in text || "authentication scheme" in text || "not supported" in text -> UnsupportedServer(reason)
                "busy" in text || "already" in text || "in use" in text -> Busy(reason)
                else -> PermissionDenied(reason.ifEmpty { null })
            }
        }
    }
}

/** Why an established session ended. */
sealed interface DisconnectReason {
    data object UserInitiated : DisconnectReason

    /** The server closed the session (logout, shutdown, sharing turned off). */
    data class RemoteClosed(val detail: String?) : DisconnectReason

    /** The network dropped. Reconnecting may work. */
    data class ConnectionLost(val detail: String?) : DisconnectReason

    /** The server sent something the client could not read. */
    data class ProtocolViolation(val detail: String?) : DisconnectReason

    /** Whether an automatic reconnect is worth trying. */
    val isRecoverable: Boolean get() = this is ConnectionLost

    companion object {
        fun forEnd(end: SessionEnd): DisconnectReason = when {
            end.serverClosed -> RemoteClosed(null)
            end.error.startsWith("read") || end.error.startsWith("write") || end.error.contains("timed out") ->
                ConnectionLost(end.error)
            else -> ProtocolViolation(end.error.ifEmpty { null })
        }
    }
}
