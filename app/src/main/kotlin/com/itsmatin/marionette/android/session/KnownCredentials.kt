package com.itsmatin.marionette.android.session

/**
 * The passwords one session knows, and which rung may use them without asking.
 *
 * The computer's own password (saved, or typed for its own protocol) never goes to a rung of
 * another protocol: a Mac's account password is not offered to its plain VNC rung, which proves
 * nothing about what answers. A password typed for that rung is kept for this session only.
 * Every password handed out is a copy, which the rung may wipe.
 */
class KnownCredentials {
    var username: String = ""

    /** The computer's own password. */
    var password: ByteArray? = null
        private set

    /** [password] came from the secret store. */
    var isSaved = false
        private set

    /** The saved password was turned down in this session. */
    var savedRejected = false

    private var fallbackPassword: ByteArray? = null
    private var typed: Credentials? = null
    private var typedForFallback = false

    fun setOwn(value: ByteArray?, saved: Boolean) {
        password?.fill(0)
        password = value
        isSaved = saved && value != null
    }

    fun known(fromFallbackRung: Boolean): ByteArray? = (if (fromFallbackRung) fallbackPassword else password)?.copyOf()

    /** The answer to [request] from memory, or `null` when the person must be asked. */
    fun withoutAsking(request: CredentialRequest): Credentials? {
        if (request.fromFallbackRung) {
            val known = fallbackPassword
            if (request.rejected) {
                known?.fill(0)
                fallbackPassword = null
            } else if (request.attempt == 1 && known != null) {
                return Credentials("", known.copyOf(), false)
            }
            return null
        }
        if (request.rejected) {
            // What was tried did not work: it is not offered again, nor typed by "Type Login Password".
            if (isSaved) savedRejected = true
            setOwn(null, saved = false)
            return null
        }
        val known = password ?: return null
        if (request.attempt != 1 || (request.needsUsername && username.isEmpty())) return null
        return Credentials(username, known.copyOf(), false)
    }

    /** The person typed [given] for [request]. Returns a copy for the rung. */
    fun typed(request: CredentialRequest, given: Credentials): Credentials {
        discardTyped()
        typed = given
        typedForFallback = request.fromFallbackRung
        return Credentials(given.username, given.password.copyOf(), given.remember)
    }

    fun discardTyped() {
        typed?.password?.fill(0)
        typed = null
    }

    /**
     * A connection worked on a rung of the computer's own protocol ([ownRung]) or not. What was
     * typed for that rung becomes this session's. Returns what was typed for the computer's own
     * protocol, for the caller to save; its password is the caller's to wipe.
     */
    fun connected(ownRung: Boolean): Credentials? {
        val given = typed ?: return null
        typed = null
        if (typedForFallback == ownRung) {
            // Typed for a rung that did not connect: an account password must not become a VNC one.
            given.password.fill(0)
            return null
        }
        if (typedForFallback) {
            fallbackPassword?.fill(0)
            fallbackPassword = given.password
            return null
        }
        setOwn(given.password.copyOf(), saved = false)
        if (given.username.isNotEmpty()) username = given.username
        return given
    }

    /** The typed password was saved; it is now the saved one. */
    fun markSaved() {
        isSaved = password != null
        savedRejected = false
    }

    fun wipe() {
        setOwn(null, saved = false)
        fallbackPassword?.fill(0)
        fallbackPassword = null
        discardTyped()
    }
}
