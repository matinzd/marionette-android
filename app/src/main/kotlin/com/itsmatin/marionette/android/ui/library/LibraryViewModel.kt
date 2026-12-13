package com.itsmatin.marionette.android.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.ThumbnailStore
import com.itsmatin.marionette.android.discovery.DiscoveredComputer
import com.itsmatin.marionette.android.discovery.Discovery
import com.itsmatin.marionette.android.discovery.DiscoveryEvent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DiscoveryStatus {
    /** Not looking (not started, or the screen is not shown). */
    IDLE,
    SEARCHING,

    /** The app may not use the local network. */
    DENIED,
}

data class LibraryUiState(
    val isLoading: Boolean = true,
    val computers: List<Computer> = emptyList(),
    /** Machines on the network that are not saved yet. */
    val discovered: List<DiscoveredComputer> = emptyList(),
    /** Saved computers seen on the network by the current search. */
    val onlineIds: Set<String> = emptySet(),
    /** Each computer's last frame file, which exists once a session kept one. */
    val thumbnails: Map<String, File> = emptyMap(),
    /** Moves when a thumbnail file is written again under the same name. */
    val thumbnailVersion: Long = 0,
    val discovery: DiscoveryStatus = DiscoveryStatus.IDLE,
)

/** [forgetSecrets] removes a deleted computer's saved passwords. */
class LibraryViewModel(
    private val repository: ComputerRepository,
    private val forgetSecrets: suspend (String) -> Unit = {},
    private val discovery: Discovery? = null,
    private val thumbnails: ThumbnailStore? = null,
    private val retryDelayMillis: Long = 2_000,
) : ViewModel() {
    private val found = MutableStateFlow<List<DiscoveredComputer>>(emptyList())
    private val status = MutableStateFlow(DiscoveryStatus.IDLE)
    private var discoveryJob: Job? = null

    val uiState: StateFlow<LibraryUiState> =
        combine(repository.computers, found, status, thumbnails?.version ?: flowOf(0L)) { computers, found, status, version ->
            state(computers, found, status).copy(
                // Where each picture would be; one not written yet simply does not load.
                thumbnails = thumbnails?.let { store -> computers.associate { it.id to store.file(it.id) } }.orEmpty(),
                thumbnailVersion = version,
            )
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun duplicate(id: String) {
        viewModelScope.launch { repository.duplicate(id) }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            repository.delete(id)
            forgetSecrets(id)
            thumbnails?.let { withContext(Dispatchers.IO) { it.delete(id) } }
        }
    }

    /** Saves a machine found on the network as it is; [then] gets the new computer's id. */
    fun add(computer: DiscoveredComputer, then: (String) -> Unit = {}) {
        viewModelScope.launch {
            val config = ComputerConfig(
                host = computer.host,
                port = computer.port.takeIf { it != ComputerConfig.DEFAULT_PORT },
            )
            then(repository.add(computer.name, config).id)
        }
    }

    /** Adds the demo computer (address "demo"); [then] gets its id. */
    fun addDemo(then: (String) -> Unit = {}) {
        viewModelScope.launch { then(repository.add(DEMO_NAME, ComputerConfig(host = Computer.DEMO_HOST)).id) }
    }

    /** Starts looking for machines, if not looking already. Needs local network access. */
    fun startDiscovery() {
        val discovery = discovery ?: return
        if (discoveryJob?.isActive == true) return
        status.value = DiscoveryStatus.SEARCHING
        discoveryJob = viewModelScope.launch {
            while (true) {
                discovery.browse().collect { event ->
                    when (event) {
                        is DiscoveryEvent.Results -> found.value = event.computers
                        DiscoveryEvent.PermissionDenied -> {
                            found.value = emptyList()
                            status.value = DiscoveryStatus.DENIED
                        }
                    }
                }
                if (status.value == DiscoveryStatus.DENIED) return@launch
                // Browsing stopped by itself (the network went away): look again in a moment.
                delay(retryDelayMillis)
            }
        }
    }

    /** Stops looking, as when the library is no longer shown. */
    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        found.value = emptyList()
        status.value = DiscoveryStatus.IDLE
    }

    /** Local network access is off: nothing is looked for until it is turned on. */
    fun discoveryDenied() {
        stopDiscovery()
        status.value = DiscoveryStatus.DENIED
    }

    companion object {
        const val DEMO_NAME = "Demo"

        /** Saved and found machines are matched by address or, where Android reports it, host name, ignoring case. */
        internal fun state(computers: List<Computer>, found: List<DiscoveredComputer>, status: DiscoveryStatus): LibraryUiState {
            val foundHosts = found.flatMap { it.knownHosts }.toSet()
            val savedHosts = computers.map { it.config.host.lowercase() }.toSet()
            return LibraryUiState(
                isLoading = false,
                computers = computers,
                discovered = found.filter { it.knownHosts.none(savedHosts::contains) },
                onlineIds = computers.filter { it.config.host.lowercase() in foundHosts }.map { it.id }.toSet(),
                discovery = status,
            )
        }
    }
}
