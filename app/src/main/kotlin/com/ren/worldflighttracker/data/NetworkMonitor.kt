package com.ren.worldflighttracker.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * Observes internet connectivity state so the UI can switch smoothly between
 * live ADS-B telemetry and offline snapshot cache indicators.
 */
interface NetworkMonitor {
    val isOnline: Flow<Boolean>
}

/**
 * Deterministic always-online monitor used in unit and Robolectric UI tests.
 */
class FakeAlwaysOnlineMonitor : NetworkMonitor {
    override val isOnline: Flow<Boolean> = flowOf(true)
}

/**
 * Production Android [ConnectivityManager] callback-based connectivity monitor.
 *
 * Tracks validated internet-capable [Network] handles in a synchronized set so `onLost(network)`
 * immediately reflects disconnection without reading a stale `cm.activeNetwork` reference.
 */
class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val appContext = context.applicationContext

    override val isOnline: Flow<Boolean> = callbackFlow {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(true)
            close()
            return@callbackFlow
        }

        val validatedNetworks = HashSet<Network>(4)

        fun hasValidatedInternet(caps: NetworkCapabilities?): Boolean =
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        val initialOnline = runCatching {
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (active != null && hasValidatedInternet(caps)) {
                synchronized(validatedNetworks) { validatedNetworks.add(active) }
                true
            } else {
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            }
        }.getOrDefault(false)
        trySend(initialOnline)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val ok = runCatching {
                    val caps = cm.getNetworkCapabilities(network)
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: true
                }.getOrDefault(true)
                if (ok) {
                    val hasAny = synchronized(validatedNetworks) {
                        validatedNetworks.add(network)
                        validatedNetworks.isNotEmpty()
                    }
                    trySend(hasAny)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val isValid = hasValidatedInternet(networkCapabilities)
                val hasAny = synchronized(validatedNetworks) {
                    if (isValid) validatedNetworks.add(network) else validatedNetworks.remove(network)
                    validatedNetworks.isNotEmpty()
                }
                trySend(hasAny)
            }

            override fun onLost(network: Network) {
                val hasAny = synchronized(validatedNetworks) {
                    validatedNetworks.remove(network)
                    validatedNetworks.isNotEmpty()
                }
                trySend(hasAny)
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()
}
