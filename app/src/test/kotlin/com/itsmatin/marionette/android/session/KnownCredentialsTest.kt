package com.itsmatin.marionette.android.session

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownCredentialsTest {
    private fun request(attempt: Int = 1, rejected: Boolean = false, fallback: Boolean = false, username: Boolean = true) =
        CredentialRequest(attempt, rejected, fromFallbackRung = fallback, needsUsername = username)

    private fun saved() = KnownCredentials().apply {
        username = "dev"
        setOwn("account".toByteArray(), saved = true)
    }

    @Test
    fun theSavedPasswordNeverReachesTheFallbackRung() {
        val known = saved()
        assertNull(known.known(fromFallbackRung = true))
        assertNull(known.withoutAsking(request(fallback = true, username = false)))
        assertArrayEquals("account".toByteArray(), known.known(fromFallbackRung = false))
    }

    @Test
    fun theOwnRungUsesTheSavedLoginOnceWithoutAsking() {
        val known = saved()
        val first = known.withoutAsking(request())!!
        assertEquals("dev", first.username)
        assertArrayEquals("account".toByteArray(), first.password)
        first.password.fill(0)
        assertArrayEquals("a rung wipes a copy only", "account".toByteArray(), known.password)
        assertNull("rejected: ask", known.withoutAsking(request(attempt = 2, rejected = true)))
        assertTrue(known.savedRejected)
        assertNull("a rejected password is not kept", known.password)
    }

    @Test
    fun anAccountLoginWithoutAUserNameAsks() {
        val known = KnownCredentials().apply { setOwn("account".toByteArray(), saved = true) }
        assertNull(known.withoutAsking(request()))
    }

    @Test
    fun anAccountPasswordTypedForTheMacDoesNotBecomeItsVncPassword() {
        val known = KnownCredentials()
        known.typed(request(), Credentials("dev", "account".toByteArray(), remember = true))
        // The Apple rung failed; plain VNC connected without a password.
        assertNull(known.connected(ownRung = false))
        assertNull(known.known(fromFallbackRung = true))
        assertNull(known.password)
    }

    @Test
    fun aPasswordTypedForTheFallbackRungIsKeptForTheSessionOnly() {
        val known = saved()
        known.typed(request(fallback = true, username = false), Credentials("", "vnc".toByteArray(), remember = false))
        assertNull("nothing to save", known.connected(ownRung = false))
        assertArrayEquals("vnc".toByteArray(), known.known(fromFallbackRung = true))
        assertArrayEquals("account".toByteArray(), known.password)
    }

    @Test
    fun aTypedLoginThatWorksBecomesTheSessionsOwn() {
        val known = KnownCredentials()
        known.typed(request(), Credentials("dev", "account".toByteArray(), remember = true))
        val kept = known.connected(ownRung = true)!!
        assertTrue(kept.remember)
        assertEquals("dev", known.username)
        assertArrayEquals("account".toByteArray(), known.password)
    }
}
