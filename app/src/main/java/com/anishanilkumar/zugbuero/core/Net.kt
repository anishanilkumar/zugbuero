package com.anishanilkumar.zugbuero.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the phone has a network, for the offline look and for what needs signal. */
object Net {
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** Called with the new state whenever it changes, and once at [watch]. */
    val onChange = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Follow connectivity while the app is alive. */
    fun watch(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = set(true)
            override fun onLost(network: Network) = set(false)
        })
        set(isOnline(context))
    }

    private fun set(online: Boolean) {
        _online.value = online
        onChange.forEach { it(online) }
    }
}
