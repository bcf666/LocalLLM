package com.local.llm.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    enum class Transport { OFFLINE, WIFI, CELLULAR, ETHERNET, OTHER }

    val current: Transport
        get() {
            val network = cm.activeNetwork ?: return Transport.OFFLINE
            val caps = cm.getNetworkCapabilities(network) ?: return Transport.OFFLINE
            return when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.CELLULAR
                else -> Transport.OTHER
            }
        }

    val isOnline: Boolean get() = current != Transport.OFFLINE
    val isWifi: Boolean get() = current == Transport.WIFI || current == Transport.ETHERNET
    val isCellular: Boolean get() = current == Transport.CELLULAR

    val transportFlow: Flow<Transport> = callbackFlow {
        fun publish() = trySend(current)
        publish()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { publish() }
            override fun onLost(network: Network) { publish() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { publish() }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        cm.registerNetworkCallback(request, callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
