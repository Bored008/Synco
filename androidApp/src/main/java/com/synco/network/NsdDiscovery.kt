package com.synco.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import com.synco.protocol.WireProtocol
import java.net.Inet4Address
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

class NsdDiscovery(context: Context) {

    data class DiscoveredRoom(
        val serviceName: String,
        val hostIp: String,
        val port: Int
    )

    private val nsdManager: NsdManager =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val lock = Any()
    private val discovering = AtomicBoolean(false)

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var registeredServiceName: String? = null

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discoveryGeneration = 0L

    // API 34+ active ServiceInfoCallback tracking
    private val serviceInfoCallbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private val callbackExecutor = Executor { command -> command.run() }

    // API < 34 serialized resolve queue (NsdManager allows only one active resolveService at a time)
    private val legacyResolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolvingLegacy = false
    private var legacyOnRoomFound: ((DiscoveredRoom) -> Unit)? = null
    private var legacyOnError: ((Int) -> Unit)? = null

    fun registerHost(
        roomName: String,
        port: Int = WireProtocol.CONTROL_PORT,
        onRegistered: (String) -> Unit = {},
        onError: (Int) -> Unit = {}
    ) {
        require(roomName.isNotBlank()) { "roomName must not be blank" }
        require(port in 1..65535) { "port must be in 1..65535" }

        unregisterHost()

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = roomName
            serviceType = SERVICE_TYPE
            this.port = port
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                val active = synchronized(lock) {
                    if (registrationListener === this) {
                        registeredServiceName = info.serviceName
                        true
                    } else {
                        false
                    }
                }
                if (active) {
                    onRegistered(info.serviceName)
                }
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                val active = synchronized(lock) {
                    if (registrationListener === this) {
                        registrationListener = null
                        registeredServiceName = null
                        true
                    } else {
                        false
                    }
                }
                if (active) {
                    onError(errorCode)
                }
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                synchronized(lock) {
                    if (registrationListener === this) {
                        registrationListener = null
                        registeredServiceName = null
                    }
                }
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                synchronized(lock) {
                    if (registrationListener === this) {
                        registrationListener = null
                        registeredServiceName = null
                    }
                }
            }
        }

        synchronized(lock) {
            registrationListener = listener
        }

        try {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: IllegalArgumentException) {
            synchronized(lock) {
                if (registrationListener === listener) {
                    registrationListener = null
                    registeredServiceName = null
                }
            }
            onError(NsdManager.FAILURE_INTERNAL_ERROR)
        }
    }

    fun unregisterHost() {
        val listener = synchronized(lock) {
            val active = registrationListener
            registrationListener = null
            registeredServiceName = null
            active
        } ?: return

        try {
            nsdManager.unregisterService(listener)
        } catch (_: IllegalArgumentException) {
            // Already unregistered by the platform.
        }
    }

    fun startDiscovery(
        onRoomFound: (DiscoveredRoom) -> Unit,
        onRoomLost: (String) -> Unit = {},
        onError: (Int) -> Unit = {}
    ) {
        stopDiscovery()

        val sessionGeneration = synchronized(lock) {
            discoveryGeneration += 1
            discoveryGeneration
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!discovering.get()) return
                if (!matchesServiceType(service.serviceType)) return
                val isSelf = synchronized(lock) {
                    registeredServiceName != null && service.serviceName == registeredServiceName
                }
                if (isSelf) return

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    registerInfoCallback(service, sessionGeneration, onRoomFound, onRoomLost, onError)
                } else {
                    enqueueLegacyResolve(service, sessionGeneration)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val active = synchronized(lock) {
                    discovering.get() && discoveryGeneration == sessionGeneration
                }
                if (!active) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    unregisterInfoCallback(service.serviceName)
                }
                onRoomLost(service.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) {
                synchronized(lock) {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        discovering.set(false)
                    }
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                val active = synchronized(lock) {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        discovering.set(false)
                        true
                    } else {
                        false
                    }
                }
                if (active) {
                    onError(errorCode)
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                synchronized(lock) {
                    if (discoveryListener === this) {
                        discoveryListener = null
                        discovering.set(false)
                    }
                }
            }
        }

        synchronized(lock) {
            discoveryListener = listener
            discovering.set(true)
            legacyOnRoomFound = onRoomFound
            legacyOnError = onError
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: IllegalArgumentException) {
            synchronized(lock) {
                if (discoveryListener === listener) {
                    discoveryListener = null
                    discovering.set(false)
                    legacyOnRoomFound = null
                    legacyOnError = null
                }
            }
            onError(NsdManager.FAILURE_INTERNAL_ERROR)
        }
    }

    fun stopDiscovery() {
        val listener: NsdManager.DiscoveryListener?
        val callbacksToUnregister: List<NsdManager.ServiceInfoCallback>

        synchronized(lock) {
            discovering.set(false)
            discoveryGeneration += 1
            listener = discoveryListener
            discoveryListener = null
            legacyResolveQueue.clear()
            resolvingLegacy = false
            legacyOnRoomFound = null
            legacyOnError = null
            callbacksToUnregister = if (serviceInfoCallbacks.isNotEmpty()) {
                val snapshot = serviceInfoCallbacks.values.toList()
                serviceInfoCallbacks.clear()
                snapshot
            } else {
                emptyList()
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            callbacksToUnregister.forEach { callback ->
                safeUnregisterInfoCallback(callback)
            }
        }

        if (listener != null) {
            try {
                nsdManager.stopServiceDiscovery(listener)
            } catch (_: IllegalArgumentException) {
                // Already stopped by the platform.
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerInfoCallback(
        service: NsdServiceInfo,
        sessionGeneration: Long,
        onRoomFound: (DiscoveredRoom) -> Unit,
        onRoomLost: (String) -> Unit,
        onError: (Int) -> Unit
    ) {
        val serviceName = service.serviceName
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                val active = synchronized(lock) {
                    if (serviceInfoCallbacks[serviceName] === this) {
                        serviceInfoCallbacks.remove(serviceName)
                    }
                    discovering.get() && discoveryGeneration == sessionGeneration
                }
                if (active) {
                    onError(errorCode)
                }
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val active = synchronized(lock) {
                    discovering.get() && discoveryGeneration == sessionGeneration
                }
                if (!active) return
                val addresses = serviceInfo.hostAddresses
                val preferred = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
                val hostIp = preferred?.hostAddress?.substringBefore('%') ?: return
                onRoomFound(DiscoveredRoom(serviceInfo.serviceName, hostIp, serviceInfo.port))
            }

            override fun onServiceLost() {
                val active = synchronized(lock) {
                    if (serviceInfoCallbacks[serviceName] === this) {
                        serviceInfoCallbacks.remove(serviceName)
                    }
                    discovering.get() && discoveryGeneration == sessionGeneration
                }
                if (active) {
                    onRoomLost(serviceName)
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                synchronized(lock) {
                    if (serviceInfoCallbacks[serviceName] === this) {
                        serviceInfoCallbacks.remove(serviceName)
                    }
                }
            }
        }

        val previous = synchronized(lock) {
            if (!discovering.get() || discoveryGeneration != sessionGeneration) return
            serviceInfoCallbacks.put(serviceName, callback)
        }
        if (previous != null) {
            safeUnregisterInfoCallback(previous)
        }

        try {
            nsdManager.registerServiceInfoCallback(service, callbackExecutor, callback)
        } catch (_: IllegalArgumentException) {
            val active = synchronized(lock) {
                if (serviceInfoCallbacks[serviceName] === callback) {
                    serviceInfoCallbacks.remove(serviceName)
                }
                discovering.get() && discoveryGeneration == sessionGeneration
            }
            if (active) {
                onError(NsdManager.FAILURE_INTERNAL_ERROR)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun unregisterInfoCallback(serviceName: String) {
        val callback = synchronized(lock) {
            serviceInfoCallbacks.remove(serviceName)
        } ?: return
        safeUnregisterInfoCallback(callback)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun safeUnregisterInfoCallback(callback: NsdManager.ServiceInfoCallback) {
        try {
            nsdManager.unregisterServiceInfoCallback(callback)
        } catch (_: IllegalArgumentException) {
            // Already unregistered by the platform.
        }
    }

    private fun enqueueLegacyResolve(service: NsdServiceInfo, sessionGeneration: Long) {
        val next = synchronized(lock) {
            if (!discovering.get() || discoveryGeneration != sessionGeneration) return
            legacyResolveQueue.addLast(service)
            if (resolvingLegacy) {
                null
            } else {
                resolvingLegacy = true
                legacyResolveQueue.removeFirstOrNull()
            }
        } ?: return

        resolveLegacy(next, sessionGeneration)
    }

    private fun resolveLegacy(service: NsdServiceInfo, sessionGeneration: Long) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                val callback = synchronized(lock) {
                    if (discovering.get() && discoveryGeneration == sessionGeneration) {
                        legacyOnError
                    } else {
                        null
                    }
                }
                callback?.invoke(errorCode)
                drainNextLegacy(sessionGeneration)
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val callback = synchronized(lock) {
                    if (discovering.get() && discoveryGeneration == sessionGeneration) {
                        legacyOnRoomFound
                    } else {
                        null
                    }
                }
                if (callback != null) {
                    @Suppress("DEPRECATION")
                    val hostIp = serviceInfo.host?.hostAddress?.substringBefore('%')
                    if (!hostIp.isNullOrEmpty()) {
                        callback.invoke(DiscoveredRoom(serviceInfo.serviceName, hostIp, serviceInfo.port))
                    }
                }
                drainNextLegacy(sessionGeneration)
            }
        }

        try {
            @Suppress("DEPRECATION")
            nsdManager.resolveService(service, resolveListener)
        } catch (_: IllegalArgumentException) {
            drainNextLegacy(sessionGeneration)
        }
    }

    private fun drainNextLegacy(sessionGeneration: Long) {
        val next = synchronized(lock) {
            if (!discovering.get() || discoveryGeneration != sessionGeneration) {
                null
            } else {
                val candidate = legacyResolveQueue.removeFirstOrNull()
                if (candidate == null) {
                    resolvingLegacy = false
                }
                candidate
            }
        } ?: return

        resolveLegacy(next, sessionGeneration)
    }

    private fun matchesServiceType(rawType: String?): Boolean {
        if (rawType.isNullOrEmpty()) return false
        return rawType.trimEnd('.') == SERVICE_TYPE_NO_DOT
    }

    companion object {
        const val SERVICE_TYPE = "_synco._tcp."
        private const val SERVICE_TYPE_NO_DOT = "_synco._tcp"
    }
}
