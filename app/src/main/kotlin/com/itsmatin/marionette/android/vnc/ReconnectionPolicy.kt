// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/SessionSupport.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.vnc

/**
 * When to try again after a connection was lost: [attempts] tries, waiting [initialDelayMs] before
 * the first and twice as long before each next one, up to [maximumDelayMs]. [jitter] is the share
 * of each wait left to chance: with 0.5, a wait is between half and all of it.
 */
data class ReconnectionPolicy(
    val attempts: Int = 4,
    val initialDelayMs: Long = 1_000,
    val maximumDelayMs: Long = 8_000,
    val jitter: Double = 0.5,
) {
    /** The wait before [attempt] (counted from 1). [random] is drawn from 0..1. */
    fun delayBefore(attempt: Int, random: Double): Long {
        val doublings = (attempt - 1).coerceIn(0, 30)
        val full = minOf(initialDelayMs shl doublings, maximumDelayMs)
        return (full * (1 - jitter.coerceIn(0.0, 1.0) * random.coerceIn(0.0, 1.0))).toLong()
    }
}
