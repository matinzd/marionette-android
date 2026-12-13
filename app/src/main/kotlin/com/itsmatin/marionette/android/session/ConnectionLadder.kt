// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/ConnectionLadder.swift and
// SessionModel.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.vnc.ConnectionFailure
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The protocols this build speaks. */
@Serializable
enum class Backend {
    /** Apple's Screen Sharing protocol: SRP login and encrypted records (Kotlin, `ard`). */
    @SerialName("apple") APPLE,

    /** Plain VNC over LibVNCClient. Proves nothing about the server and never encrypts. */
    @SerialName("vnc") VNC,
}

/** A rung that did not produce a session. [failure] says why. */
class ConnectionException(val failure: ConnectionFailure) : Exception(failure.toString())

/** What a connected rung tells the ladder about its session. */
interface LadderSession {
    val isEncrypted: Boolean

    /** The server proved it holds the account's password (SRP), not only the viewer. */
    val isServerAuthenticated: Boolean

    fun close()
}

/**
 * How one rung is to connect. [isOwn]: the rung speaks the computer's own protocol. One that
 * does not (plain VNC for a Mac) is never given the computer's saved credentials, and asks.
 */
data class RungRequest(
    val isOwn: Boolean,
    val requiresServerAuthentication: Boolean,
    val requiresEncryption: Boolean,
    /** The computer was never connected to. */
    val isFirstContact: Boolean = false,
)

/**
 * Tries the ways of reaching a computer from best to most compatible: Apple Standard, then plain
 * VNC. Which protocol a computer speaks is found out, not asked: a Mac's first words say RFB
 * 003.889, so a server that is not a Mac is told apart on the first rung before anything is sent.
 *
 * Each rung is a complete, separate connection. The ladder steps down only when the failure says
 * another protocol could work: never after a cancel, a wrong password or an unreachable host, and
 * never after a server failed to prove itself or would not encrypt.
 */
object ConnectionLadder {
    data class Fallback(val backend: Backend, val failure: ConnectionFailure)

    class Outcome<S : LadderSession>(
        val session: S,
        val backend: Backend,
        val fallbacks: List<Fallback>,
        /** The rung speaks the computer's own protocol. */
        val usesOwnProtocol: Boolean,
    ) {
        /** An earlier rung found that the computer does not speak Apple's protocol. */
        val foundOtherProtocol: Boolean get() = fallbacks.any { it.failure is ConnectionFailure.OtherProtocol }
    }

    /**
     * The rungs, in the order they are tried. A computer last found to be a VNC server is asked
     * again whether it is a Mac now: the first words of a connection say so, at the cost of one
     * connection that sends nothing.
     */
    val steps: List<Backend> = listOf(Backend.APPLE, Backend.VNC)

    /** Whether a failure on one rung justifies trying the next. */
    fun shouldFallBack(failure: ConnectionFailure, from: Backend, to: Backend): Boolean = when (failure) {
        is ConnectionFailure.Busy, is ConnectionFailure.UnsupportedServer -> true
        // Another mode of the same protocol cannot help.
        is ConnectionFailure.OtherProtocol, is ConnectionFailure.ProtocolViolation -> to != from
        is ConnectionFailure.Unreachable, ConnectionFailure.TimedOut, is ConnectionFailure.AuthenticationFailed,
        is ConnectionFailure.PermissionDenied, ConnectionFailure.Cancelled,
        -> false
        // Whatever answered could not prove it knows the password; any other rung would hand
        // that password to it.
        ConnectionFailure.ServerNotAuthenticated, is ConnectionFailure.IdentityUnverifiable -> false
        // The encryption may have been stripped on the way; a rung without it is what that is after.
        is ConnectionFailure.NotEncrypted -> false
    }

    /**
     * Connects on the first rung that works.
     *
     * With [requiresServerAuthentication] (a Mac that proved its identity before) or
     * [requiresEncryption] (sessions that were encrypted before), only the computer's own back end
     * is tried. A server that then cannot prove itself ends the attempt with
     * [ConnectionFailure.IdentityUnverifiable] before anything is sent to it.
     *
     * [isFirstContact]: the computer was never connected to, so nothing has shown it to be a Mac.
     * If its first words say it is not one, it is a VNC server, and the VNC rung is its own. Plain
     * VNC on first contact runs only after [allowUnencrypted] says yes.
     */
    suspend fun <S : LadderSession> connect(
        own: Backend,
        computerName: String,
        isFirstContact: Boolean,
        requiresServerAuthentication: Boolean,
        requiresEncryption: Boolean,
        allowUnencrypted: suspend (UnencryptedReason) -> Boolean,
        rung: suspend (Backend, RungRequest) -> S,
    ): Outcome<S> {
        var steps = steps
        if (requiresServerAuthentication || requiresEncryption) steps = steps.filter { it == own }
        val fallbacks = mutableListOf<Fallback>()
        var foundOtherProtocol = false
        for ((index, step) in steps.withIndex()) {
            val isOwn = step == own || (step == Backend.VNC && isFirstContact && foundOtherProtocol)
            // A first session in clear: the words that sent it here (a VNC version line, an offer
            // without SRP) travel in clear, so a Mac's may have been changed on the way. The person
            // agrees before plain VNC gets anything, the saved password included.
            if (step == Backend.VNC && isFirstContact) {
                val reason = if (foundOtherProtocol || own == Backend.VNC) UnencryptedReason.NOT_A_MAC else UnencryptedReason.NO_ENCRYPTED_LOGIN
                if (!allowUnencrypted(reason)) throw ConnectionException(ConnectionFailure.Cancelled)
            }
            try {
                val session = rung(step, RungRequest(isOwn, requiresServerAuthentication, requiresEncryption, isFirstContact))
                // Whatever a rung let through, a session that must be encrypted and is not ends
                // here, before the person types into it.
                if (requiresEncryption && !session.isEncrypted) {
                    session.close()
                    throw ConnectionException(ConnectionFailure.NotEncrypted(null))
                }
                return Outcome(session, step, fallbacks.toList(), isOwn)
            } catch (error: ConnectionException) {
                val failure = error.failure
                if (failure is ConnectionFailure.OtherProtocol) foundOtherProtocol = true
                val next = steps.getOrNull(index + 1)
                if (next == null || !shouldFallBack(failure, step, next)) {
                    if (requiresServerAuthentication &&
                        (failure is ConnectionFailure.UnsupportedServer || failure is ConnectionFailure.OtherProtocol)
                    ) {
                        throw ConnectionException(ConnectionFailure.IdentityUnverifiable(computerName, requiresEncryption))
                    }
                    throw ConnectionException(explanation(failure, step, own, fallbacks))
                }
                fallbacks += Fallback(step, failure)
            }
        }
        throw ConnectionException(fallbacks.lastOrNull()?.failure ?: ConnectionFailure.UnsupportedServer(null))
    }

    /**
     * The failure to show when the last rung failed. A server that refuses the computer's own
     * protocol usually refuses the plainer one too, in vaguer words; the computer's own back end
     * said what was actually wrong, so its words win.
     */
    fun explanation(failure: ConnectionFailure, at: Backend, own: Backend, fallbacks: List<Fallback>): ConnectionFailure {
        if (failure !is ConnectionFailure.UnsupportedServer && failure !is ConnectionFailure.ProtocolViolation) return failure
        if (at == own) return failure
        return fallbacks.lastOrNull { it.backend == own && it.failure is ConnectionFailure.UnsupportedServer }?.failure ?: failure
    }

    /**
     * What the computer turned out to speak, to remember, or `null` to leave it. It becomes a VNC
     * server only when that was found on first contact (it said it is not a Mac); a computer known
     * as a Mac that stops answering as one stays a Mac, and its fallback keeps asking.
     */
    fun detectedBackend(outcome: Outcome<*>, own: Backend, isFirstContact: Boolean): Backend? = when {
        outcome.backend == own -> null
        outcome.backend == Backend.VNC && outcome.foundOtherProtocol && isFirstContact -> Backend.VNC
        outcome.backend == Backend.APPLE -> Backend.APPLE
        else -> null
    }
}
