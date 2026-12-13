// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/BonjourDiscovery.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.discovery

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A machine advertising Screen Sharing or VNC (`_rfb._tcp`) on the local network. */
data class DiscoveredComputer(
    /** The instance name: for a Mac, its computer name ("Jamie’s MacBook Air"). */
    val name: String,
    /** Where a connection goes: an IP address, as Android resolves services to addresses. */
    val host: String,
    val port: Int,
    /** The machine's own name ("Studio.local"), where Android reports it; used only to match saved computers. */
    val hostName: String? = null,
) {
    val id: String get() = "$host|$port"

    /** The addresses a saved computer may use for this machine, lower case. */
    val knownHosts: Set<String> get() = setOfNotNull(host.lowercase(), hostName?.lowercase()?.removeSuffix("."))
}

sealed interface DiscoveryEvent {
    /** Every machine found so far; replaces the previous list. */
    data class Results(val computers: List<DiscoveredComputer>) : DiscoveryEvent

    /** The app may not use the local network. Terminal. */
    data object PermissionDenied : DiscoveryEvent
}

/** One advertised service, as a browser reports it: not yet somewhere a connection can go. */
data class AdvertisedService(val name: String, val type: String)

data class ServiceAddress(val host: String, val port: Int, val hostName: String? = null)

sealed interface BrowseEvent {
    data class Found(val service: AdvertisedService) : BrowseEvent

    data class Lost(val service: AdvertisedService) : BrowseEvent

    data object PermissionDenied : BrowseEvent

    /** Browsing stopped for another reason. Terminal. */
    data class Failed(val code: Int) : BrowseEvent
}

/** What discovery needs from the network. The live one is [NsdServiceBrowser]; tests script one. */
interface ServiceBrowser {
    /** Browses for one service type until the flow's collector stops. */
    fun browse(type: String): Flow<BrowseEvent>

    /** The service's address, or `null` if it did not answer. */
    suspend fun resolve(service: AdvertisedService): ServiceAddress?
}

/**
 * Finds machines that advertise `_rfb._tcp`. The iOS app also lists `_ssh._tcp` in its
 * Info.plist, but browses only `_rfb._tcp`; so does this.
 *
 * A machine that does not answer the resolve at once (one waking from sleep) is asked again for as
 * long as it is advertised. Resolves run one at a time: before Android 14, NsdManager refuses a
 * second one while one is running.
 */
class Discovery(
    private val browser: ServiceBrowser,
    private val serviceType: String = SERVICE_TYPE,
    private val retryDelayMillis: (attempt: Int) -> Long = { attempt -> minOf(1L shl minOf(attempt, 5), 30L) * 1000 },
) {
    fun browse(): Flow<DiscoveryEvent> = channelFlow {
        val inputs = Channel<Any>(Channel.UNLIMITED)
        val resolving = Mutex()
        val advertised = mutableSetOf<AdvertisedService>()
        val resolved = mutableMapOf<AdvertisedService, ServiceAddress>()
        val failures = mutableMapOf<AdvertisedService, Int>()
        var reported: List<DiscoveredComputer>? = null

        suspend fun report() {
            val computers = computers(resolved)
            if (computers == reported) return
            reported = computers
            send(DiscoveryEvent.Results(computers))
        }

        fun resolveLater(service: AdvertisedService, waitMillis: Long) {
            launch {
                if (waitMillis > 0) delay(waitMillis)
                val address = resolving.withLock { browser.resolve(service) }
                inputs.send(Resolved(service, address))
            }
        }

        launch {
            browser.browse(serviceType).collect { inputs.send(it) }
            inputs.close()
        }

        for (input in inputs) {
            when (input) {
                is BrowseEvent.Found -> if (advertised.add(input.service)) resolveLater(input.service, 0)
                is BrowseEvent.Lost -> {
                    advertised.remove(input.service)
                    failures.remove(input.service)
                    if (resolved.remove(input.service) != null) report()
                }
                BrowseEvent.PermissionDenied -> {
                    send(DiscoveryEvent.PermissionDenied)
                    break
                }
                is BrowseEvent.Failed -> {
                    // Nothing can be found any more; say so rather than show stale machines.
                    resolved.clear()
                    report()
                    break
                }
                is Resolved -> {
                    val service = input.service
                    if (service !in advertised) continue
                    if (input.address != null) {
                        failures.remove(service)
                        resolved[service] = input.address
                        report()
                    } else {
                        val attempt = (failures[service] ?: 0) + 1
                        failures[service] = attempt
                        resolveLater(service, retryDelayMillis(attempt))
                    }
                }
            }
        }
        // Stops the browser and any resolve still waiting.
        coroutineContext.cancelChildren()
    }

    private data class Resolved(val service: AdvertisedService, val address: ServiceAddress?)

    companion object {
        const val SERVICE_TYPE = "_rfb._tcp"

        /** The machines to show: one per address, sorted by name. */
        fun computers(resolved: Map<AdvertisedService, ServiceAddress>): List<DiscoveredComputer> =
            resolved
                .map { (service, address) -> DiscoveredComputer(service.name, address.host, address.port, address.hostName) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, DiscoveredComputer::name).thenBy { it.id })
                .distinctBy { it.id }
    }
}
