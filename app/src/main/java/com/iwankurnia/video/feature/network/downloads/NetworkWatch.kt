package com.iwankurnia.video.feature.network.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NetState(val connected: Boolean = true, val metered: Boolean = false)

/** The phone's current network, kept live by a default-network callback. */
object NetworkWatch {
    private val _state = MutableStateFlow(NetState())
    val state: StateFlow<NetState> = _state
    @Volatile private var registered = false

    /** Called whenever the network changes (the downloads restart on a usable one). */
    @Volatile var onChange: (NetState) -> Unit = {}

    fun register(context: Context) {
        if (registered) return
        registered = true
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        _state.value = read(cm.getNetworkCapabilities(cm.activeNetwork))
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = publish(read(caps))
                override fun onLost(network: Network) = publish(NetState(connected = false))
            })
        }
    }

    /** Reads the network now (the callback can lag a moment behind). */
    fun now(context: Context): NetState {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return _state.value
        return read(cm.getNetworkCapabilities(cm.activeNetwork)).also { _state.value = it }
    }

    private fun publish(s: NetState) {
        if (s == _state.value) return
        _state.value = s
        runCatching { onChange(s) }
    }

    private fun read(caps: NetworkCapabilities?): NetState {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) return NetState(connected = false)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
        return NetState(connected = true, metered = !unmetered)
    }
}
