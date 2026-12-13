package com.itsmatin.marionette.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A saved computer: the Room row's own columns plus its settings. */
data class Computer(
    val id: String,
    /** As typed; empty means "show the host". */
    val name: String,
    val createdAt: Long,
    val lastConnected: Long? = null,
    /** The mode the last session used, for the library card. Set by the session (later phase). */
    val lastMode: String? = null,
    val config: ComputerConfig,
) {
    val displayName: String
        get() = name.trim().ifEmpty { config.host }
}

/**
 * A computer's settings, stored as one JSON column (`configJson`) so a new option needs no
 * database migration. Every field has a default, and unknown keys are ignored when read.
 * Passwords are not stored here: they go to the Keystore-backed secret store (later phase).
 */
@Serializable
data class ComputerConfig(
    val host: String = "",
    /** `null` means the default, [DEFAULT_PORT]. */
    val port: Int? = null,
    val username: String = "",
    val mode: ConnectionMode = ConnectionMode.AUTOMATIC,
    val viewOnly: Boolean = false,
    val shareClipboard: Boolean = true,
) {
    companion object {
        const val DEFAULT_PORT = 5900
    }
}

/** v1 offers Automatic and Standard; High Performance comes with v2. */
@Serializable
enum class ConnectionMode {
    @SerialName("automatic") AUTOMATIC,
    @SerialName("standard") STANDARD,
}
