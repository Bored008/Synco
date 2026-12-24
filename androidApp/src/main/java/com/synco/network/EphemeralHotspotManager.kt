package com.synco.network

import android.content.Context
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicInteger

sealed interface EphemeralHotspotState {
    data object Inactive : EphemeralHotspotState
    data object Starting : EphemeralHotspotState
    data class Active(
        val ssid: String,
        val passphrase: String,
        val security: String,
        val hostIp: String,
    ) : EphemeralHotspotState

    data class Error(val message: String) : EphemeralHotspotState
}

class EphemeralHotspotManager(context: Context) {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)
    private val lock = Any()
    private val generation = AtomicInteger(0)

    @Volatile
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    private val _state = MutableStateFlow<EphemeralHotspotState>(EphemeralHotspotState.Inactive)
    val state: StateFlow<EphemeralHotspotState> = _state.asStateFlow()

    fun start() {
        val currentGen: Int
        synchronized(lock) {
            if (_state.value is EphemeralHotspotState.Starting ||
                _state.value is EphemeralHotspotState.Active
            ) {
                return
            }
            val wm = wifiManager
            if (wm == null) {
                _state.value = EphemeralHotspotState.Error("Wi-Fi service unavailable on this device")
                return
            }
            currentGen = generation.incrementAndGet()
            _state.value = EphemeralHotspotState.Starting
        }

        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                synchronized(lock) {
                    if (generation.get() != currentGen) {
                        runCatching { res.close() }
                        return
                    }
                    reservation = res
                }

                val creds = extractCredentials(res)
                if (creds == null) {
                    Log.w(TAG, "LocalOnlyHotspot started without readable credentials")
                    stopWithError("Temporary hotspot started, but credentials could not be read")
                    return
                }

                Thread({
                    val hostIp = resolveHostApIpv4WithRetry()
                    synchronized(lock) {
                        if (generation.get() != currentGen) return@Thread
                        if (hostIp == null) {
                            Log.w(TAG, "Could not resolve AP IPv4 address for ephemeral hotspot")
                            stopLocked()
                            _state.value = EphemeralHotspotState.Error(
                                "Temporary hotspot started, but AP IP address was unavailable"
                            )
                        } else {
                            _state.value = EphemeralHotspotState.Active(
                                ssid = creds.ssid,
                                passphrase = creds.passphrase,
                                security = creds.security,
                                hostIp = hostIp,
                            )
                        }
                    }
                }, "synco-hotspot-ip").apply {
                    isDaemon = true
                    start()
                }
            }

            override fun onStopped() {
                synchronized(lock) {
                    if (generation.get() != currentGen) return
                    reservation = null
                    _state.value = EphemeralHotspotState.Inactive
                }
            }

            override fun onFailed(reason: Int) {
                synchronized(lock) {
                    if (generation.get() != currentGen) return
                    reservation = null
                    _state.value = EphemeralHotspotState.Error(failureReasonMessage(reason))
                }
            }
        }

        try {
            wifiManager?.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            Log.e(TAG, "Missing permission to start local-only hotspot", e)
            stopWithError("Location or Nearby Wi-Fi permission required for temporary hotspot")
        } catch (e: IllegalStateException) {
            Log.e(TAG, "IllegalStateException starting local-only hotspot", e)
            stopWithError(e.message ?: "Temporary hotspot cannot start right now")
        } catch (e: UnsupportedOperationException) {
            Log.e(TAG, "Local-only hotspot unsupported", e)
            stopWithError("Temporary hotspot is not supported on this device")
        }
    }

    fun stop() {
        synchronized(lock) {
            generation.incrementAndGet()
            stopLocked()
            _state.value = EphemeralHotspotState.Inactive
        }
    }

    private fun stopWithError(message: String) {
        synchronized(lock) {
            generation.incrementAndGet()
            stopLocked()
            _state.value = EphemeralHotspotState.Error(message)
        }
    }

    private fun stopLocked() {
        val current = reservation
        reservation = null
        if (current != null) {
            runCatching { current.close() }
                .onFailure { Log.w(TAG, "Failed to close LocalOnlyHotspotReservation", it) }
        }
    }

    private data class Credentials(
        val ssid: String,
        val passphrase: String,
        val security: String,
    )

    private fun extractCredentials(res: WifiManager.LocalOnlyHotspotReservation): Credentials? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = res.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.toString()?.removeSurrounding("\"").orEmpty()
            } else {
                @Suppress("DEPRECATION")
                config.ssid.orEmpty()
            }
            if (ssid.isBlank()) return null
            val passphrase = config.passphrase.orEmpty()
            val security = when (config.securityType) {
                SoftApConfiguration.SECURITY_TYPE_OPEN -> "OPEN"
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> "WPA3"
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION -> "WPA2"
                else -> "WPA2"
            }
            Credentials(ssid = ssid, passphrase = passphrase, security = security)
        } else {
            @Suppress("DEPRECATION")
            val config = res.wifiConfiguration ?: return null
            @Suppress("DEPRECATION")
            val ssid = config.SSID?.removeSurrounding("\"").orEmpty()
            if (ssid.isBlank()) return null
            @Suppress("DEPRECATION")
            val passphrase = config.preSharedKey?.removeSurrounding("\"").orEmpty()
            val security = if (passphrase.isBlank()) "OPEN" else "WPA2"
            Credentials(ssid = ssid, passphrase = passphrase, security = security)
        }
    }

    private fun resolveHostApIpv4WithRetry(): String? {
        repeat(IP_RESOLVE_MAX_ATTEMPTS) {
            val ip = resolveHostApIpv4()
            if (ip != null) return ip
            try {
                Thread.sleep(IP_RESOLVE_RETRY_MS)
            } catch (_: InterruptedException) {
                return null
            }
        }
        return null
    }

    private fun resolveHostApIpv4(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty().lowercase()
                val isApLike = name.contains("ap") || name.contains("wlan") || name.contains("swlan")
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    val priority = when {
                        isApLike && ip.startsWith("192.168.") -> 0
                        ip.startsWith("192.168.") -> 1
                        isApLike && addr.isSiteLocalAddress -> 2
                        addr.isSiteLocalAddress -> 3
                        else -> 4
                    }
                    candidates.add(priority to ip)
                }
            }
        }.onFailure {
            Log.w(TAG, "Error inspecting network interfaces", it)
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun failureReasonMessage(reason: Int): String = when (reason) {
        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL ->
            "No Wi-Fi channel available for temporary hotspot"
        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE ->
            "Turn off personal hotspot or Wi-Fi Direct to start a temporary hotspot"
        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED ->
            "Temporary hotspot is disallowed by system policy"
        else -> "Failed to start temporary hotspot (code $reason)"
    }

    companion object {
        private const val TAG = "EphemeralHotspotManager"
        private const val IP_RESOLVE_MAX_ATTEMPTS = 16
        private const val IP_RESOLVE_RETRY_MS = 150L
    }
}
