package com.itsmatin.marionette.android.ard

import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Reads a real server's version and security types, and nothing more: it sends only its own
 * version line, never a type choice or a login. Runs only when `MARIONETTE_PROBE` names a
 * `host:port`, for example `MARIONETTE_PROBE=localhost:5900 ./gradlew testDebugUnitTest`.
 */
class HandshakeProbeTest {
    @Test
    fun readsTheServersVersionAndSecurityTypes() {
        val target = System.getenv("MARIONETTE_PROBE")
        assumeTrue("set MARIONETTE_PROBE=host:port to probe a server", !target.isNullOrBlank())
        val host = target!!.substringBeforeLast(':')
        val port = target.substringAfterLast(':').toInt()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 5_000)
            socket.soTimeout = 5_000
            val reader = StreamReader(socket.getInputStream())
            val version = ProtocolVersion.parse(reader)
            println("probe: $target answers RFB $version")
            assertEquals(ProtocolVersion.APPLE, version)
            socket.getOutputStream().write(ProtocolVersion.APPLE.encoded)
            val offer = SecurityOffer.parse(reader)
            println("probe: security offer $offer, a Mac: ${(offer as? SecurityOffer.Types)?.types?.let(SecurityType::isMac)}")
        }
    }
}
