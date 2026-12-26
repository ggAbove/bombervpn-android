package com.v2ray.ang.service

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Watches the network that carries the tunnel and reports topology changes.
 *
 * Cellular -> Wi-Fi is a make-before-break handover: the new network is announced while the old one
 * is still connected, so the socket to the server is never reset and the core keeps using a dead
 * connection. Deciding that a handover happened is what this class is for, acting on it is not.
 *
 * Only used from Android P and above, see CoreServiceManager.startNetworkMonitor().
 * [onHandover] is invoked on a background thread after the debounce window and may block.
 */
class NetworkMonitor(
    private val connectivity: ConnectivityManager,
    private val onUnderlyingNetworksChanged: (Array<Network>?) -> Unit,
    private val onHandover: () -> Unit,
) {
    private companion object {
        const val HANDOVER_DEBOUNCE_MS = 1000L
    }

    private var callback: UpstreamCallback? = null

    /**
     * Unfortunately registerDefaultNetworkCallback is going to return our VPN interface:
     * https://android.googlesource.com/platform/frameworks/base/+/dda156ab0c5d66ad82bdcf76cda07cbc0a9c8a2e
     *
     * This makes doing a requestNetwork with REQUEST necessary so that we don't get ALL possible networks that
     * satisfies default network capabilities but only THE default network. Unfortunately we need to have
     * android.permission.CHANGE_NETWORK_STATE to be able to call requestNetwork.
     *
     * Source: https://android.googlesource.com/platform/frameworks/base/+/2df4c7d/services/core/java/com/android/server/ConnectivityService.java#887
     */
    private val request by lazy {
        NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .build()
    }

    private inner class UpstreamCallback : ConnectivityManager.NetworkCallback() {
        val tracker = UpstreamTracker<Network>(
            onChanged = { network -> onUnderlyingNetworksChanged(network?.let { arrayOf(it) }) },
            debounce = { delay(HANDOVER_DEBOUNCE_MS) },
            onHandover = {
                try {
                    onHandover()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "NetworkMonitor: Failed to handle upstream change", e)
                }
            },
        )

        override fun onAvailable(network: Network) = tracker.available(network)

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
            tracker.changed(network)

        override fun onLost(network: Network) = tracker.lost(network)
    }

    @Synchronized
    fun register() {
        if (callback != null) return
        val next = UpstreamCallback()
        try {
            connectivity.requestNetwork(request, next)
            callback = next
        } catch (e: Exception) {
            next.tracker.close()
            LogUtil.e(AppConfig.TAG, "NetworkMonitor: Failed to request network", e)
        }
    }

    @Synchronized
    fun unregister() {
        val current = callback ?: return
        current.tracker.close()
        callback = null
        try {
            connectivity.unregisterNetworkCallback(current)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NetworkMonitor: Failed to unregister callback", e)
        }
    }
}

/** One registration owns its callback, latest upstream and debounce job, even after re-registering. */
internal class UpstreamTracker<T : Any>(
    private val onChanged: (T?) -> Unit,
    private val debounce: suspend () -> Unit,
    private val onHandover: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var upstream: T? = null
    private var handover: Job? = null
    private var closed = false
    private var seenNetwork = false

    @Synchronized
    fun available(network: T) {
        if (closed || upstream == network) return
        upstream = network
        onChanged(network)
        handover?.cancel()
        if (seenNetwork) {
            handover = scope.launch {
                debounce()
                synchronized(this@UpstreamTracker) {
                    if (!closed && upstream == network && handover === coroutineContext[Job]) onHandover()
                }
            }
        }
        seenNetwork = true
    }

    @Synchronized
    fun changed(network: T) {
        if (!closed && upstream == network) onChanged(network)
    }

    @Synchronized
    fun lost(network: T) {
        if (closed || upstream != network) return
        handover?.cancel()
        handover = null
        upstream = null
        onChanged(null)
    }

    @Synchronized
    fun close() {
        closed = true
        upstream = null
        handover = null
        scope.cancel()
    }
}
