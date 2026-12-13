package com.itsmatin.marionette.android.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresExtension
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ServiceBrowser] over the platform's NsdManager. A Wi-Fi multicast lock is held while browsing,
 * so the Wi-Fi chip does not drop the mDNS answers (docs/SPEC.md section 6).
 */
class NsdServiceBrowser(context: Context) : ServiceBrowser {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)

    override fun browse(type: String): Flow<BrowseEvent> = callbackFlow {
        val lock = wifi?.createMulticastLock("marionette-discovery")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                trySend(BrowseEvent.Found(AdvertisedService(info.serviceName, info.serviceType)))
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                trySend(BrowseEvent.Lost(AdvertisedService(info.serviceName, info.serviceType)))
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.i(TAG, "Discovery failed: $errorCode")
                trySend(if (isPermissionDenied(errorCode)) BrowseEvent.PermissionDenied else BrowseEvent.Failed(errorCode))
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            lock?.release()
        }
    }

    override suspend fun resolve(service: AdvertisedService): ServiceAddress? = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
        val info = NsdServiceInfo().apply {
            serviceName = service.name
            serviceType = service.type
        }
        if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 7) resolveWithCallback(info) else resolveOnce(info)
    }

    /** Android 14, or 13 with a recent system update: the callback reports the addresses as they become known. */
    @RequiresExtension(extension = Build.VERSION_CODES.TIRAMISU, version = 7)
    private suspend fun resolveWithCallback(info: NsdServiceInfo): ServiceAddress? = suspendCancellableCoroutine { continuation ->
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceUpdated(updated: NsdServiceInfo) {
                val host = preferredAddress(updated.hostAddresses) ?: return
                if (continuation.isActive) continuation.resume(ServiceAddress(host, updated.port, hostName(updated)))
                runCatching { nsd.unregisterServiceInfoCallback(this) }
            }

            override fun onServiceLost() {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        nsd.registerServiceInfoCallback(info, { it.run() }, callback)
        continuation.invokeOnCancellation { runCatching { nsd.unregisterServiceInfoCallback(callback) } }
    }

    @Suppress("DEPRECATION") // The only way on Android 13.
    private suspend fun resolveOnce(info: NsdServiceInfo): ServiceAddress? = suspendCancellableCoroutine { continuation ->
        nsd.resolveService(
            info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.let { preferredAddress(listOf(it)) }
                    if (continuation.isActive) continuation.resume(host?.let { ServiceAddress(it, serviceInfo.port) })
                }
            },
        )
    }

    internal companion object {
        const val TAG = "NsdServiceBrowser"
        const val RESOLVE_TIMEOUT_MS = 5_000L

        /** The machine's own host name, which a recent system update reports. */
        fun hostName(info: NsdServiceInfo): String? =
            if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 17) localName(info.hostname) else null

        /** A host name as a saved computer would hold it: `studio.local`, without a trailing dot. */
        fun localName(name: String?): String? {
            val bare = name?.trim()?.removeSuffix(".")?.takeIf { it.isNotEmpty() } ?: return null
            return if (bare.endsWith(".local", ignoreCase = true)) bare else "$bare.local"
        }

        /** IPv4 first: a link-local IPv6 address needs a scope a typed address cannot carry. */
        fun preferredAddress(addresses: List<InetAddress>): String? =
            (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull { !it.isLinkLocalAddress })?.hostAddress

        /**
         * `NsdManager.FAILURE_PERMISSION_DENIED`, spelled out: the constant needs a recent system
         * update, and an older system never reports the value.
         */
        const val FAILURE_PERMISSION_DENIED = 7

        fun isPermissionDenied(errorCode: Int): Boolean = errorCode == FAILURE_PERMISSION_DENIED
    }
}
