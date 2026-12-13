// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/AppleScreenSharing/ARDConnection.swift and
// ARDError.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Why the opening exchange with a Mac failed. Each is an [IOException], so stream errors travel with them. */
sealed class ArdException(message: String) : IOException(message) {
    /** The Mac refused the connection before any login, with its reason. */
    class Refused(val reason: String) : ArdException("refused: $reason")

    /**
     * The login was rejected. A Mac gives no reason, and answers the same way for a wrong password
     * and for an account without screen sharing permission.
     */
    class AuthenticationFailed : ArdException("the login was rejected")

    class CredentialTooLong : ArdException("the user name or password is too long")

    /** The login went through but whatever answered does not hold the account's SRP verifier. */
    class ServerNotAuthenticated : ArdException("the server could not prove its identity")

    /** The session would not be encrypted where it must be. Nothing beyond the login was sent. */
    class NotEncrypted(detail: String) : ArdException(detail)

    /** The server is not something this client can talk to. */
    class Unsupported(detail: String) : ArdException(detail)

    /** The server does not speak Apple's protocol at all (another RFB version): nothing was sent. */
    class OtherProtocol(val version: ProtocolVersion) : ArdException("the server speaks RFB $version")

    class ProtocolViolation(detail: String) : ArdException(detail)
}

/**
 * Writes whole messages, sealed in records once the record layer starts. Thread-safe: sealing and
 * writing happen under one lock, so records leave in the order of their sequence numbers.
 */
class MessageSender(private val output: OutputStream) {
    private var sealer: RecordSealer? = null

    @Synchronized
    fun send(message: ByteArray) {
        output.write(sealer?.seal(message) ?: message)
        output.flush()
    }

    @Synchronized
    fun startSealing(keys: RecordKeys) {
        sealer = RecordSealer(keys)
    }
}

/**
 * The opening exchange with a Mac, over blocking streams: version, SRP login, ClientInit and
 * ServerInit, session select, the viewer's prelude, and the switch to the encrypted record layer.
 *
 * [input] must be the only reader of the connection and must not read ahead of what is asked
 * (a `BufferedInputStream` is fine): after the rekey the same stream carries records.
 */
class AppleHandshake(private val input: InputStream, output: OutputStream, private val config: Config = Config()) {
    class Config(
        val viewerMode: ViewerMode = ViewerMode.CONTROL,
        /** Have the Mac watch its pasteboard and announce changes. */
        val watchesPasteboard: Boolean = true,
        /** Ask for the session-select exchange when someone else is at the console. */
        val requestsSessionSelect: Boolean = true,
        /**
         * Refuse a session that would not be encrypted, before anything but the login is sent. For
         * a computer whose sessions were encrypted before.
         */
        val requiresEncryption: Boolean = false,
        val random: RandomSource = RandomSource.system,
    )

    class LoggedIn(
        val serverInit: ServerInit,
        val offeredSecurityTypes: List<Int>,
        /** Present when someone else is using the Mac's display and the viewer asked to choose. */
        val sessionSelect: SessionSelectOffer?,
        /** A Mac rather than another server of Apple's protocol (wayshare). */
        val isMac: Boolean = SecurityType.isMac(offeredSecurityTypes),
    ) {
        /** ServerInit lists `SetEncryption`. It travels in clear, so a missing bit proves nothing. */
        val offersEncryption: Boolean get() = serverInit.acceptedMessages?.contains(ClientMessageType.SET_ENCRYPTION) == true
    }

    class Established(
        val serverInit: ServerInit,
        val offeredSecurityTypes: List<Int>,
        val isEncrypted: Boolean,
        /** Seals key and pointer events, when the session is encrypted and the Mac takes them. */
        val inputCipher: InputCipher?,
        /** The Mac's messages, decrypted. */
        val reader: WireReader,
        /** Already past the rekey: the next event it gives is the end of that update. */
        val parser: ServerMessageParser,
        val sender: MessageSender,
        val isMac: Boolean = SecurityType.isMac(offeredSecurityTypes),
    )

    private val clear = StreamReader(input)
    private val sender = MessageSender(output)
    private val parser = ServerMessageParser()
    private var checkedVersion = false
    private var wrapKey: ByteArray? = null
    private var loggedIn: LoggedIn? = null

    /**
     * Reads the version the server opens with and refuses anything but Apple's 003.889 before
     * anything is sent: what is not a Mac is left to another rung, without a question about a
     * Mac's account first.
     */
    fun expectAppleServer() {
        if (checkedVersion) return
        val version = ProtocolVersion.parse(clear)
        if (version != ProtocolVersion.APPLE) throw ArdException.OtherProtocol(version)
        checkedVersion = true
    }

    /** Version, login, ClientInit and ServerInit, and the session-select offer if one follows. */
    fun logIn(username: String, password: ByteArray): LoggedIn {
        expectAppleServer()
        sender.send(ProtocolVersion.APPLE.encoded)
        val offered = when (val offer = SecurityOffer.parse(clear)) {
            is SecurityOffer.Refused -> throw ArdException.Refused(offer.reason)
            is SecurityOffer.Types -> offer.types
        }
        // Only SRP: it proves the Mac as well as the viewer and never exposes the password. Type 30
        // proves nothing about the Mac, and type 2 agrees no key; neither is used here.
        if (SecurityType.SRP !in offered) {
            throw ArdException.Unsupported("the server offers no login that proves its identity (offered $offered)")
        }
        val (key, group) = logInWithSrp(username, password)
        if (clear.u32() != 0L) throw ArdException.AuthenticationFailed()
        // The offer travels in clear: types 30 and 33 can be stripped on the way. The group cannot,
        // as the proofs cover it, and only a Mac logs in with the 4096-bit one.
        val isMac = SecurityType.isMac(offered) || group === SrpLogin.group4096

        var flags = ClientInitFlags.SHARED or ClientInitFlags.EXTENDED
        if (config.requestsSessionSelect) flags = flags or ClientInitFlags.SESSION_SELECT
        sender.send(ClientMessage.clientInit(flags))
        val serverInit = ServerInit.parse(clear, extended = true)
        if (serverInit.flags == null) throw ArdException.Unsupported("the server did not answer with Apple's extended initialisation")
        parser.pixelFormat = serverInit.pixelFormat
        var offer: SessionSelectOffer? = null
        if (serverInit.hasFlag(ServerInit.FLAG_SESSION_SELECT_FOLLOWS)) {
            if (!config.requestsSessionSelect) throw ArdException.ProtocolViolation("a session-select offer that was not asked for")
            offer = SessionSelectOffer.parse(clear)
        }
        wrapKey = key
        return LoggedIn(serverInit, offered, offer, isMac).also { loggedIn = it }
    }

    /**
     * Answers the session-select offer and waits for the verdict. Asking the console user waits
     * for as long as they take; close the socket to give up. After a refusal the offer stands again.
     */
    fun selectSession(command: SessionSelectCommand, viewerName: String, username: String, password: ByteArray): SessionSelectResult {
        if (loggedIn?.sessionSelect == null) throw ArdException.ProtocolViolation("no session-select offer to answer")
        val credentials = if (command == SessionSelectCommand.LOG_IN_AS_SELF) {
            try {
                SrpLogin.sealCredentials(username.toByteArray(), password, wrapKey!!, config.random)
            } catch (_: SrpLogin.LoginException.CredentialTooLong) {
                throw ArdException.CredentialTooLong()
            }
        } else {
            ByteArray(0)
        }
        sender.send(SessionSelectAnswer(command, viewerName, credentials).encoded)
        return SessionSelectResult.parse(clear)
    }

    /** Wipes the login key. [open] does it too; call it when the handshake stops before. */
    fun forgetKeys() {
        wrapKey?.fill(0)
        wrapKey = null
    }

    /** The viewer's prelude and the switch to the encrypted record layer. The login key is wiped after. */
    fun open(): Established = try {
        openRecords()
    } finally {
        forgetKeys()
    }

    private fun openRecords(): Established {
        val loggedIn = loggedIn ?: throw ArdException.ProtocolViolation("the connection is not logged in")
        val wrapKey = wrapKey!!
        val serverInit = loggedIn.serverInit
        val isMac = loggedIn.isMac
        val offersRecords = loggedIn.offersEncryption
        // A Mac always offers the record layer after a login with a key. One that says otherwise was
        // told to by something between it and this device: ServerInit is not covered by the proof.
        // (iOS decides "a Mac" by the offered types alone, which travel in clear too.)
        if (!offersRecords && isMac) throw ArdException.NotEncrypted("the Mac says it will not encrypt the session, which a Mac always does")
        if (!offersRecords && config.requiresEncryption) throw ArdException.NotEncrypted("the server will not encrypt the session")

        // The prelude goes out in clear, back to back. Status notifications flow only once the Mac
        // has seen the viewer's identity, mode and pasteboard request, in that order.
        sender.send(ClientMessage.viewerInfo())
        sender.send(ClientMessage.setMode(config.viewerMode))
        if (config.watchesPasteboard) sender.send(ClientMessage.autoPasteboard(true))
        if (!offersRecords) {
            // wayshare without stream encryption: its choice, and the session says it is not secure.
            return Established(serverInit, loggedIn.offeredSecurityTypes, false, null, clear, parser, sender, isMac)
        }
        sender.send(ClientMessage.startEncryption())
        // wayshare drops the connection if the switch of its own input overtakes its keys.
        if (isMac) sender.send(ClientMessage.enableInboundDecryption())
        val keys = awaitRekey(wrapKey)
        if (!isMac) sender.send(ClientMessage.enableInboundDecryption())
        sender.startSealing(keys)
        val inputCipher = if (serverInit.acceptedMessages?.contains(ClientMessageType.ENCRYPTED_INPUT_EVENT) == true) InputCipher(keys.key) else null
        return Established(
            serverInit, loggedIn.offeredSecurityTypes, true, inputCipher,
            StreamReader(RecordInputStream(input, keys)), parser, sender, isMac,
        )
    }

    /**
     * Security type 36. The type byte and message 1 go in one write: screensharingd parses message 1
     * by what arrived with the type byte, and macOS 15.6 loops on "SRP invalid step" otherwise.
     */
    private fun logInWithSrp(username: String, password: ByteArray): Pair<ByteArray, SrpLogin.Group> {
        try {
            sender.send(SrpLogin.firstMessage(username))
            val challenge = SrpLogin.Challenge.parse(clear)
            val response = SrpLogin.respond(challenge, password, config.random)
            sender.send(response.message)
            val proof = SrpLogin.parseVerdict(clear) ?: throw ArdException.AuthenticationFailed()
            SrpLogin.verify(proof, response.expectedServerProof)
            return response.wrapKey to response.group
        } catch (_: SrpLogin.LoginException.CredentialTooLong) {
            throw ArdException.CredentialTooLong()
        } catch (error: SrpLogin.LoginException.InvalidParameters) {
            throw ArdException.ProtocolViolation(error.message ?: "unusable SRP parameters")
        } catch (_: SrpLogin.LoginException.ServerNotAuthenticated) {
            throw ArdException.ServerNotAuthenticated()
        }
    }

    /** Reads the clear stream up to the rekey. All a Mac may send first is a bell or a status. */
    private fun awaitRekey(wrapKey: ByteArray): RecordKeys {
        while (true) {
            when (val event = parser.next(clear)) {
                is ServerEvent.Bell, is ServerEvent.Status, is ServerEvent.UpdateEnded, is ServerEvent.Notice -> continue
                is ServerEvent.UpdateBegan -> if (event.rectangleCount > 1) {
                    // Everything after the rekey rectangle is ciphertext, so it must be alone.
                    throw ArdException.ProtocolViolation("the rekey update carries ${event.rectangleCount} rectangles")
                }
                is ServerEvent.Rect -> {
                    val body = event.rectangle.body as? RectangleBody.Rekey
                        ?: throw ArdException.ProtocolViolation("rectangle 0x%x arrived before the record layer".format(event.rectangle.encoding))
                    return RecordKeys.unwrap(body.body, wrapKey)
                }
                else -> throw ArdException.ProtocolViolation("unexpected message before the record layer")
            }
        }
    }

    companion object {
        /** What the console user is told a request to share comes from. */
        const val VIEWER_NAME = "Marionette"
    }
}
