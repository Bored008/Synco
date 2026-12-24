package com.synco.service

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.synco.SyncoApp
import com.synco.audio.NativeAudioBridge
import com.synco.network.TcpControlClient
import com.synco.network.UdpAudioTransport
import com.synco.network.UdpSyncClient
import com.synco.protocol.ControlMessage
import com.synco.protocol.KalmanClockSync
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.RoomMember
import com.synco.protocol.SessionState
import com.synco.protocol.WireProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class ListenerAudioService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var becomingNoisyRegistered = false

    private val running = AtomicBoolean(false)
    private val mutedByNoisy = AtomicBoolean(false)
    private val loggedOpusUnavailable = AtomicBoolean(false)

    private val kalman = KalmanClockSync()
    private val latencySamples = ArrayDeque<Float>(MAX_LATENCY_SAMPLES)
    private val clientId: String = UUID.randomUUID().toString()

    @Volatile
    private var clientDisplayName: String = deviceName()
    @Volatile
    private var clientAvatarId: Int = 0
    @Volatile
    private var lastRoomId: String = ""
    @Volatile
    private var lastHostName: String = ""
    @Volatile
    private var lastHostAvatarId: Int = 0

    @Volatile
    private var earbudOffsetMs: Int = 0
    @Volatile
    private var targetPlayDelayMs: Int = ControlMessage.DEFAULT_TARGET_PLAY_DELAY_MS
    @Volatile
    private var controlClient: TcpControlClient? = null
    @Volatile
    private var audioTransport: UdpAudioTransport? = null
    @Volatile
    private var hotspotCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var boundNetwork: Network? = null
    private val callbackLock = Any()

    private var controlThread: Thread? = null
    private var syncThread: Thread? = null
    private var audioThread: Thread? = null

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mutedByNoisy.set(true)
                if (NativeAudioBridge.isAvailable()) {
                    NativeAudioBridge.nativeSetGain(0.0f)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_SET_EARBUD_OFFSET -> {
                val updated = ControlMessage.clampEarbudOffsetMs(
                    intent.getIntExtra(EXTRA_OFFSET_MS, earbudOffsetMs)
                )
                earbudOffsetMs = updated
                sendEarbudOffsetUpdate(updated)
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val hostIp = intent?.getStringExtra(EXTRA_HOST_IP)?.trim()
                if (hostIp.isNullOrEmpty()) {
                    Log.w(TAG, "ACTION_START missing EXTRA_HOST_IP")
                    if (!running.get()) {
                        stopSelf(startId)
                    }
                    return START_NOT_STICKY
                }
                if (intent.hasExtra(EXTRA_OFFSET_MS)) {
                    earbudOffsetMs = ControlMessage.clampEarbudOffsetMs(
                        intent.getIntExtra(EXTRA_OFFSET_MS, earbudOffsetMs)
                    )
                }
                clientDisplayName = intent.getStringExtra(EXTRA_CLIENT_NAME)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: deviceName()
                clientAvatarId = intent.getIntExtra(EXTRA_CLIENT_AVATAR_ID, 0)
                val hotspotSsid = intent.getStringExtra(EXTRA_HOTSPOT_SSID)?.trim().orEmpty()
                val hotspotPassphrase = intent.getStringExtra(EXTRA_HOTSPOT_PASSPHRASE).orEmpty()
                val hotspotSecurity = intent.getStringExtra(EXTRA_HOTSPOT_SECURITY).orEmpty()
                startForegroundWithNotification("Connecting to $hostIp")
                acquireLocks()
                registerBecomingNoisyIfNeeded()
                if (hotspotSsid.isNotBlank()) {
                    requestHotspotAndStart(
                        hostIp = hostIp,
                        ssid = hotspotSsid,
                        passphrase = hotspotPassphrase,
                        security = hotspotSecurity,
                    )
                } else {
                    startSession(hostIp, network = null)
                }
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf(startId)
    }

    override fun onDestroy() {
        if (running.get() || hotspotCallback != null || audioTransport != null || controlClient != null) {
            stopSession()
        } else {
            unregisterHotspotCallback()
            stopNativeEngine()
        }
        if (becomingNoisyRegistered) {
            runCatching { unregisterReceiver(becomingNoisyReceiver) }
            becomingNoisyRegistered = false
        }
        releaseLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithNotification(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerBecomingNoisyIfNeeded() {
        if (!becomingNoisyRegistered) {
            registerReceiver(
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            )
            becomingNoisyRegistered = true
        }
    }

    private fun requestHotspotAndStart(
        hostIp: String,
        ssid: String,
        passphrase: String,
        security: String,
    ) {
        stopSession()
        _state.value = SessionState.Connecting("hotspot: $ssid")

        val cm = getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            _state.value = SessionState.Error("Temporary hotspot connection cancelled or unavailable")
            stopSelf()
            return
        }

        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
        if (passphrase.isNotBlank()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                security.equals("WPA3", ignoreCase = true)
            ) {
                specifierBuilder.setWpa3Passphrase(passphrase)
            } else {
                specifierBuilder.setWpa2Passphrase(passphrase)
            }
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val isActiveCallback = synchronized(callbackLock) {
                    hotspotCallback === this
                }
                if (!isActiveCallback) return
                boundNetwork = network
                startSession(hostIp = hostIp, network = network, keepHotspotCallback = true)
            }

            override fun onUnavailable() {
                val wasActive = synchronized(callbackLock) {
                    if (hotspotCallback === this) {
                        hotspotCallback = null
                        true
                    } else {
                        false
                    }
                }
                if (!wasActive) return
                _state.value = SessionState.Error("Temporary hotspot connection cancelled or unavailable")
                stopSession(preserveError = true)
                stopSelf()
            }

            override fun onLost(network: Network) {
                if (boundNetwork == network && running.get()) {
                    Log.w(TAG, "Temporary hotspot network lost")
                }
            }
        }

        synchronized(callbackLock) {
            hotspotCallback = callback
        }
        try {
            cm.requestNetwork(request, callback)
        } catch (e: SecurityException) {
            Log.e(TAG, "Missing permission for WifiNetworkSpecifier request", e)
            synchronized(callbackLock) {
                if (hotspotCallback === callback) {
                    hotspotCallback = null
                }
            }
            _state.value = SessionState.Error("Temporary hotspot connection cancelled or unavailable")
            stopSelf()
        }
    }

    private fun unregisterHotspotCallback() {
        val cb = synchronized(callbackLock) {
            val current = hotspotCallback
            hotspotCallback = null
            boundNetwork = null
            current
        }
        if (cb != null) {
            runCatching {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            }.onFailure {
                Log.w(TAG, "Failed to unregister hotspot NetworkCallback", it)
            }
        }
    }

    private fun startSession(
        hostIp: String,
        network: Network? = null,
        keepHotspotCallback: Boolean = false,
    ) {
        stopSession(keepHotspotCallback = keepHotspotCallback)

        mutedByNoisy.set(false)
        loggedOpusUnavailable.set(false)
        targetPlayDelayMs = ControlMessage.DEFAULT_TARGET_PLAY_DELAY_MS
        synchronized(kalman) {
            kalman.reset()
        }

        val nativeReady = NativeAudioBridge.isAvailable()
        val usingOpus = if (nativeReady) {
            NativeAudioBridge.nativeStart()
            val opus = NativeAudioBridge.nativeIsUsingOpus()
            if (opus) {
                NativeAudioBridge.nativeInitDecoder(WireProtocol.SAMPLE_RATE, WireProtocol.CHANNELS)
            } else {
                Log.w(TAG, "libopus unavailable; decoded playback disabled")
                loggedOpusUnavailable.set(true)
            }
            opus
        } else {
            false
        }

        val transport = try {
            UdpAudioTransport(0, network = network)
        } catch (e: IOException) {
            Log.e(TAG, "Failed to bind UDP audio transport", e)
            stopNativeEngine()
            stopSelf()
            return
        }
        audioTransport = transport
        running.set(true)
        _state.value = SessionState.Connecting(hostIp)

        val syncClient = UdpSyncClient(hostIp, WireProtocol.SYNC_PORT, network = network)

        controlThread = Thread({ runControlLoop(hostIp, transport.localPort, network) }, "Synco-ListenerControl").apply {
            start()
        }
        syncThread = Thread({ runSyncLoop(syncClient) }, "Synco-ListenerSync").apply {
            start()
        }
        audioThread = Thread({ runAudioLoop(transport, usingOpus) }, "Synco-ListenerAudio").apply {
            start()
        }
    }

    private fun stopSession(
        keepHotspotCallback: Boolean = false,
        preserveError: Boolean = false,
    ) {
        running.set(false)

        if (!keepHotspotCallback) {
            unregisterHotspotCallback()
        }

        val client = controlClient
        controlClient = null
        val port = audioTransport?.localPort ?: 0
        if (client != null) {
            Thread({
                try {
                    if (client.isConnected) {
                        val leave = ControlMessage.Leave(
                            clientId = clientId,
                            deviceName = clientDisplayName,
                            udpAudioPort = port,
                            earbudOffsetMs = earbudOffsetMs,
                            avatarId = clientAvatarId,
                        )
                        client.writeFrame(leave.encodeJson())
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { client.close() }
                }
            }, "Synco-ListenerLeave").apply {
                isDaemon = true
                start()
            }
        }

        runCatching { audioTransport?.close() }
        audioTransport = null

        val threads = listOfNotNull(controlThread, syncThread, audioThread)
        controlThread = null
        syncThread = null
        audioThread = null
        threads.forEach { it.interrupt() }
        threads.forEach { thread ->
            if (thread !== Thread.currentThread()) {
                runCatching { thread.join(THREAD_JOIN_TIMEOUT_MS) }
            }
        }

        stopNativeEngine()
        lastRoomId = ""
        lastHostName = ""
        lastHostAvatarId = 0
        _roomMembers.value = emptyList()
        synchronized(latencySamples) {
            latencySamples.clear()
        }
        _latencyTelemetry.value = LatencyTelemetry()
        if (!preserveError || _state.value !is SessionState.Error) {
            _state.value = SessionState.Idle
        }
    }

    private fun stopNativeEngine() {
        if (NativeAudioBridge.isAvailable()) {
            NativeAudioBridge.nativeStop()
            NativeAudioBridge.nativeRelease()
        }
    }

    private fun runControlLoop(hostIp: String, localAudioPort: Int, network: Network?) {
        var backoffMs = RECONNECT_INITIAL_MS
        while (running.get()) {
            val client = TcpControlClient(hostIp, WireProtocol.CONTROL_PORT, network = network)
            controlClient = client
            try {
                client.connect()
                backoffMs = RECONNECT_INITIAL_MS
                val joinMsg = ControlMessage.Join(
                    clientId = clientId,
                    deviceName = clientDisplayName,
                    udpAudioPort = localAudioPort,
                    earbudOffsetMs = earbudOffsetMs,
                    avatarId = clientAvatarId,
                )
                client.writeFrame(joinMsg.encodeJson())

                while (running.get()) {
                    val raw = client.readFrame() ?: break
                    when (val msg = ControlMessage.decodeJson(raw)) {
                        is ControlMessage.Welcome -> {
                            if (msg.targetPlayDelayMs > 0) {
                                targetPlayDelayMs = msg.targetPlayDelayMs
                            }
                            lastRoomId = msg.roomId
                            lastHostName = msg.hostName
                            lastHostAvatarId = msg.hostAvatarId
                            _roomMembers.value = buildRoomMembers(
                                roomId = msg.roomId,
                                hostName = msg.hostName,
                                hostAvatarId = msg.hostAvatarId,
                                clients = emptyList(),
                            )
                            _state.value = if (synchronized(kalman) { kalman.isConverged }) {
                                SessionState.Listening(msg.hostName)
                            } else {
                                SessionState.Syncing(msg.hostName)
                            }
                        }
                        is ControlMessage.RoomState -> {
                            val gain = msg.globalGain.toFloat().coerceAtLeast(0.0f)
                            if (!mutedByNoisy.get() && NativeAudioBridge.isAvailable()) {
                                NativeAudioBridge.nativeSetGain(gain)
                            }
                            val effectiveHostName = msg.hostName.ifBlank { lastHostName }
                            val effectiveHostAvatarId = if (msg.hostName.isNotBlank()) {
                                lastHostName = msg.hostName
                                lastHostAvatarId = msg.hostAvatarId
                                msg.hostAvatarId
                            } else {
                                lastHostAvatarId
                            }
                            _roomMembers.value = buildRoomMembers(
                                roomId = lastRoomId,
                                hostName = effectiveHostName,
                                hostAvatarId = effectiveHostAvatarId,
                                clients = msg.clients,
                            )
                        }
                        else -> Unit
                    }
                }
            } catch (e: IOException) {
                if (running.get()) {
                    Log.w(TAG, "Control connection lost (${e.message}); retrying in ${backoffMs}ms")
                    _state.value = SessionState.Reconnecting(hostIp)
                }
            } finally {
                if (controlClient === client) {
                    controlClient = null
                }
                runCatching { client.close() }
            }

            if (!running.get()) break
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                break
            }
            backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_MS)
        }
    }

    private fun runSyncLoop(syncClient: UdpSyncClient) {
        while (running.get()) {
            val best = try {
                syncClient.runBurst(kalman)
            } catch (e: IOException) {
                if (running.get()) {
                    Log.w(TAG, "Sync burst failed: ${e.message}")
                }
                null
            }
            if (!running.get()) break

            val (converged, driftUsPerSec) = synchronized(kalman) {
                kalman.isConverged to kalman.driftUsPerSec
            }
            if (best != null) {
                val rttMs = ((best.maxErrorUs * 2.0) / 1000.0).toFloat().coerceAtLeast(0f)
                val snapshot = synchronized(latencySamples) {
                    if (latencySamples.size >= MAX_LATENCY_SAMPLES) {
                        latencySamples.removeFirst()
                    }
                    latencySamples.addLast(rttMs)
                    latencySamples.toList()
                }
                _latencyTelemetry.value = LatencyTelemetry(
                    samplesMs = snapshot,
                    currentMs = rttMs,
                    driftUsPerSec = driftUsPerSec,
                    isLocked = converged,
                )
            }
            if (converged && _state.value !is SessionState.Listening) {
                val hostName = (_state.value as? SessionState.Syncing)?.hostName
                _state.value = SessionState.Listening(hostName)
            }
            val sleepMs = if (converged) SYNC_INTERVAL_MS else SYNC_RETRY_MS
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun runAudioLoop(transport: UdpAudioTransport, usingOpus: Boolean) {
        val pcmBuffer = FloatArray(WireProtocol.FRAME_SAMPLES * WireProtocol.CHANNELS)
        var lastSeq: Int? = null

        while (running.get()) {
            val packet = try {
                transport.receive() ?: continue
            } catch (e: IOException) {
                if (running.get()) {
                    Log.w(TAG, "Audio receive ended: ${e.message}")
                }
                break
            }

            val header = packet.header
            val converged = synchronized(kalman) { kalman.isConverged }
            if (!converged) {
                lastSeq = header.seq
                continue
            }

            val isSilence = (header.flags.toInt() and WireProtocol.FLAG_SILENCE.toInt()) != 0
            val payload = packet.payload
            val prevSeq = lastSeq
            lastSeq = header.seq

            if (!usingOpus) {
                if (loggedOpusUnavailable.compareAndSet(false, true)) {
                    Log.w(TAG, "Skipping audio decode: libopus unavailable")
                }
                continue
            }

            if (prevSeq != null) {
                val gap = header.seq - prevSeq - 1
                if (gap > 0) {
                    val plcCount = gap.coerceAtMost(MAX_PLC_FRAMES)
                    repeat(plcCount) {
                        val plcSamples = NativeAudioBridge.nativeDecodePlc(
                            pcmBuffer,
                            WireProtocol.FRAME_SAMPLES
                        )
                        if (plcSamples > 0) {
                            val totalFloats = (plcSamples * WireProtocol.CHANNELS)
                                .coerceAtMost(pcmBuffer.size)
                            NativeAudioBridge.nativeEnqueuePcm(pcmBuffer, totalFloats)
                        }
                    }
                }
            }

            if (isSilence || payload.isEmpty()) {
                continue
            }

            val frameSize = header.frameDurationSamples
                .takeIf { it in 1..WireProtocol.FRAME_SAMPLES }
                ?: WireProtocol.FRAME_SAMPLES

            val decodedSamples = NativeAudioBridge.nativeDecode(
                data = payload,
                length = payload.size,
                outPcm = pcmBuffer,
                frameSize = frameSize,
                decodeFec = false
            )
            if (decodedSamples <= 0) {
                continue
            }

            val targetLocalUs = synchronized(kalman) {
                kalman.hostToLocalUs(header.targetPlayTimeUs, earbudOffsetMs)
            }
            val driftRatio = computeDriftRatio(targetLocalUs, System.nanoTime() / 1_000L)
            NativeAudioBridge.nativeSetDriftRatio(driftRatio)

            val totalFloats = (decodedSamples * WireProtocol.CHANNELS)
                .coerceAtMost(pcmBuffer.size)
            NativeAudioBridge.nativeEnqueuePcm(pcmBuffer, totalFloats)
        }
    }

    private fun computeDriftRatio(targetLocalUs: Long, nowLocalUs: Long): Double {
        val driftFeedforward = synchronized(kalman) { -kalman.driftUsPerSec / 1_000_000.0 }
        val targetLeadUs = targetPlayDelayMs * 1_000L
        val timingErrorUs = (targetLocalUs - nowLocalUs) - targetLeadUs
        // Positive timingErrorUs means frame is early (slow down slightly); negative means late (speed up).
        val proportional = -timingErrorUs * DRIFT_PROPORTIONAL_GAIN
        return (1.0 + driftFeedforward + proportional).coerceIn(MIN_DRIFT_RATIO, MAX_DRIFT_RATIO)
    }

    private fun sendEarbudOffsetUpdate(offsetMs: Int) {
        val client = controlClient ?: return
        if (!client.isConnected) return
        Thread({
            runCatching {
                val msg = ControlMessage.SetClientDelay(
                    clientId = clientId,
                    earbudOffsetMs = offsetMs
                )
                client.writeFrame(msg.encodeJson())
            }
        }, "Synco-ListenerDelay").start()
    }

    private fun buildRoomMembers(
        roomId: String,
        hostName: String,
        hostAvatarId: Int,
        clients: List<ControlMessage.ClientInfo>,
    ): List<RoomMember> {
        val members = ArrayList<RoomMember>(clients.size + 1)
        if (hostName.isNotBlank()) {
            members.add(
                RoomMember(
                    id = if (roomId.isNotBlank()) "host-$roomId" else "host",
                    name = hostName,
                    avatarId = hostAvatarId,
                    isHost = true,
                )
            )
        }
        for (client in clients) {
            members.add(
                RoomMember(
                    id = client.clientId,
                    name = client.deviceName,
                    avatarId = client.avatarId,
                    isHost = false,
                    earbudOffsetMs = client.earbudOffsetMs,
                )
            )
        }
        return members
    }

    private fun deviceName(): String =
        listOfNotNull(Build.MANUFACTURER, Build.MODEL)
            .joinToString(" ")
            .ifBlank { "Android Listener" }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Synco:ListenerWake").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "Synco:ListenerWifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock = null
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, SyncoApp.CHANNEL_AUDIO_SYNC)
            .setContentTitle("Synco Listener")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

    companion object {
        const val ACTION_START = "com.synco.action.LISTENER_START"
        const val ACTION_STOP = "com.synco.action.LISTENER_STOP"
        const val ACTION_SET_EARBUD_OFFSET = "com.synco.action.SET_EARBUD_OFFSET"
        const val EXTRA_HOST_IP = "com.synco.extra.HOST_IP"
        const val EXTRA_OFFSET_MS = "com.synco.extra.OFFSET_MS"
        const val EXTRA_HOTSPOT_SSID = "com.synco.extra.HOTSPOT_SSID"
        const val EXTRA_HOTSPOT_PASSPHRASE = "com.synco.extra.HOTSPOT_PASSPHRASE"
        const val EXTRA_HOTSPOT_SECURITY = "com.synco.extra.HOTSPOT_SECURITY"
        const val EXTRA_CLIENT_NAME = "com.synco.extra.CLIENT_NAME"
        const val EXTRA_CLIENT_AVATAR_ID = "com.synco.extra.CLIENT_AVATAR_ID"

        private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
        val state: StateFlow<SessionState> = _state.asStateFlow()

        private val _roomMembers = MutableStateFlow<List<RoomMember>>(emptyList())
        val roomMembers: StateFlow<List<RoomMember>> = _roomMembers.asStateFlow()

        private val _latencyTelemetry = MutableStateFlow(LatencyTelemetry())
        val latencyTelemetry: StateFlow<LatencyTelemetry> = _latencyTelemetry.asStateFlow()

        private const val TAG = "ListenerAudioService"
        private const val NOTIFICATION_ID = 1002
        private const val SYNC_RETRY_MS = 250L
        private const val SYNC_INTERVAL_MS = 10_000L
        private const val MAX_LATENCY_SAMPLES = 30
        private const val RECONNECT_INITIAL_MS = 500L
        private const val RECONNECT_MAX_MS = 8_000L
        private const val THREAD_JOIN_TIMEOUT_MS = 500L
        private const val MAX_PLC_FRAMES = 4
        private const val MIN_DRIFT_RATIO = 0.995
        private const val MAX_DRIFT_RATIO = 1.005
        private const val DRIFT_PROPORTIONAL_GAIN = 1e-7
    }
}
