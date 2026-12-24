package com.synco.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import com.synco.MainActivity
import com.synco.SyncoApp
import com.synco.audio.ExclusiveAudioFocusController
import com.synco.audio.FocusGainState
import com.synco.audio.NativeAudioBridge
import com.synco.capture.AudioCaptureSource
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
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ListenerAudioService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var becomingNoisyRegistered = false

    private val running = AtomicBoolean(false)
    private val mutedByNoisy = AtomicBoolean(false)
    private val mutedByDjSharing = AtomicBoolean(false)
    private val loggedOpusUnavailable = AtomicBoolean(false)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusController by lazy {
        ExclusiveAudioFocusController(
            context = this,
            isActive = { running.get() },
            isEnabled = { exclusiveAudio },
            onStateChanged = { _, shouldClearBuffer ->
                if (shouldClearBuffer && NativeAudioBridge.isAvailable()) {
                    NativeAudioBridge.nativeClearBuffer()
                }
                applyEffectiveGain()
            },
        )
    }

    private val kalman = KalmanClockSync()
    private val latencySamples = ArrayDeque<Float>(MAX_LATENCY_SAMPLES)
    private val clientId: String = UUID.randomUUID().toString()

    @Volatile
    private var exclusiveAudio: Boolean = true
    @Volatile
    private var pauseOnDisconnect: Boolean = true
    @Volatile
    private var currentGlobalGain: Float = 1.0f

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
    @Volatile
    private var currentHostIp: String = ""
    @Volatile
    private var currentActiveSourceId: String = ""
    @Volatile
    private var kickedByHost: Boolean = false
    private val callbackLock = Any()

    private val djLock = Any()
    private val djAudioSeq = AtomicInteger(0)
    private val djEncodeBuffer = ByteArray(WireProtocol.MAX_UDP_PAYLOAD_BYTES - WireProtocol.AUDIO_HEADER_BYTES)
    private val djEmptyPayload = ByteArray(0)
    @Volatile
    private var djMediaProjection: MediaProjection? = null
    @Volatile
    private var djCaptureSource: AudioCaptureSource? = null
    @Volatile
    private var djTransport: UdpAudioTransport? = null
    @Volatile
    private var djEncoderInitialized: Boolean = false
    private val djProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "DJ MediaProjection stopped by system")
            stopDjCapture()
        }
    }

    private var controlThread: Thread? = null
    private var syncThread: Thread? = null
    private var audioThread: Thread? = null

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && pauseOnDisconnect) {
                mutedByNoisy.set(true)
                applyEffectiveGain()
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
            ACTION_UPDATE_AUDIO_SETTINGS -> {
                val prevExclusive = exclusiveAudio
                if (intent.hasExtra(EXTRA_EXCLUSIVE_AUDIO)) {
                    exclusiveAudio = intent.getBooleanExtra(EXTRA_EXCLUSIVE_AUDIO, exclusiveAudio)
                }
                if (intent.hasExtra(EXTRA_PAUSE_ON_DISCONNECT)) {
                    pauseOnDisconnect = intent.getBooleanExtra(EXTRA_PAUSE_ON_DISCONNECT, pauseOnDisconnect)
                }
                if (!pauseOnDisconnect && mutedByNoisy.get()) {
                    mutedByNoisy.set(false)
                }
                if (exclusiveAudio) {
                    if (running.get()) {
                        focusController.registerPlaybackCallbackIfNeeded()
                        if (!prevExclusive || focusController.state == FocusGainState.MUTED) {
                            focusController.requestFocus()
                        }
                    }
                } else {
                    focusController.clearMuteAndAbandon()
                }
                applyEffectiveGain()
                return START_NOT_STICKY
            }
            ACTION_RESUME_AUDIO -> {
                focusController.cancelPendingResume()
                mutedByNoisy.set(false)
                if (exclusiveAudio && running.get()) {
                    focusController.requestFocus()
                } else {
                    focusController.clearMuteAndAbandon()
                }
                applyEffectiveGain()
                return START_NOT_STICKY
            }
            ACTION_START_DJ_CAPTURE -> {
                val resultCode = intent.getIntExtra(
                    EXTRA_MEDIA_PROJECTION_RESULT_CODE,
                    Activity.RESULT_CANCELED,
                )
                val projectionData = intent.extractDjProjectionData()
                startDjCapture(resultCode, projectionData)
                return START_NOT_STICKY
            }
            ACTION_STOP_DJ_CAPTURE -> {
                cancelDjInviteNotification()
                stopDjCapture()
                return START_NOT_STICKY
            }
            ACTION_DECLINE_DJ_INVITE -> {
                declineDjInvite()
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
                if (intent.hasExtra(EXTRA_EXCLUSIVE_AUDIO)) {
                    exclusiveAudio = intent.getBooleanExtra(EXTRA_EXCLUSIVE_AUDIO, true)
                }
                if (intent.hasExtra(EXTRA_PAUSE_ON_DISCONNECT)) {
                    pauseOnDisconnect = intent.getBooleanExtra(EXTRA_PAUSE_ON_DISCONNECT, true)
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
            focusController.release()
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

    private fun applyEffectiveGain() {
        val noisy = mutedByNoisy.get()
        val djSharing = mutedByDjSharing.get()
        val gain = focusController.effectiveGain(
            baseGain = currentGlobalGain,
            mutedByNoisy = noisy,
            mutedByDjSharing = djSharing,
        )
        if (NativeAudioBridge.isAvailable()) {
            NativeAudioBridge.nativeSetGain(gain)
        }
        _pauseReason.value = when {
            djSharing -> null
            noisy -> PAUSE_REASON_DISCONNECTED
            focusController.state == FocusGainState.MUTED -> PAUSE_REASON_OTHER_APP
            else -> null
        }
    }

    private fun startSession(
        hostIp: String,
        network: Network? = null,
        keepHotspotCallback: Boolean = false,
    ) {
        stopSession(keepHotspotCallback = keepHotspotCallback)

        kickedByHost = false
        currentHostIp = hostIp
        currentActiveSourceId = ""
        _localClientId.value = clientId
        _djInvited.value = false
        _isDjSharing.value = false
        mutedByDjSharing.set(false)
        mutedByNoisy.set(false)
        currentGlobalGain = 1.0f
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
        if (exclusiveAudio) {
            focusController.registerPlaybackCallbackIfNeeded()
            focusController.requestFocus()
        }
        applyEffectiveGain()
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
        stopDjCapture()
        cancelDjInviteNotification()
        focusController.release()
        mutedByNoisy.set(false)
        mutedByDjSharing.set(false)
        _pauseReason.value = null
        _djInvited.value = false
        _isDjSharing.value = false
        currentHostIp = ""
        currentActiveSourceId = ""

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
        val shouldPreserveError = (preserveError || kickedByHost) && _state.value is SessionState.Error
        if (!shouldPreserveError) {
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
                                activeSourceId = currentActiveSourceId,
                            )
                            _state.value = if (synchronized(kalman) { kalman.isConverged }) {
                                SessionState.Listening(msg.hostName)
                            } else {
                                SessionState.Syncing(msg.hostName)
                            }
                        }
                        is ControlMessage.RoomState -> {
                            currentGlobalGain = msg.globalGain.toFloat().coerceAtLeast(0.0f)
                            applyEffectiveGain()
                            currentActiveSourceId = msg.activeSourceId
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
                                activeSourceId = msg.activeSourceId,
                            )
                            if (msg.activeSourceId == clientId) {
                                if (!_isDjSharing.value) {
                                    val wasInvited = _djInvited.value
                                    _djInvited.value = true
                                    if (!wasInvited) {
                                        showDjInviteNotification(effectiveHostName)
                                    }
                                }
                            } else {
                                _djInvited.value = false
                                cancelDjInviteNotification()
                                if (_isDjSharing.value || djCaptureSource != null) {
                                    stopDjCapture()
                                }
                            }
                        }
                        is ControlMessage.Kick -> {
                            if (msg.clientId.isBlank() || msg.clientId == clientId) {
                                kickedByHost = true
                                _djInvited.value = false
                                cancelDjInviteNotification()
                                _state.value = SessionState.Error(
                                    msg.reason.ifBlank { "Removed by host" }
                                )
                                running.set(false)
                                stopDjCapture()
                                mainHandler.post {
                                    stopSession(preserveError = true)
                                    stopSelf()
                                }
                                break
                            }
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
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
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

    private fun startDjCapture(resultCode: Int, data: Intent?) {
        if (!running.get()) {
            Log.w(TAG, "Ignoring ACTION_START_DJ_CAPTURE while listener session is not running")
            return
        }
        val hostIp = currentHostIp.takeIf { it.isNotBlank() } ?: run {
            Log.w(TAG, "Ignoring ACTION_START_DJ_CAPTURE: missing host IP")
            return
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            Log.w(TAG, "DJ MediaProjection denied or missing data")
            _djInvited.value = false
            return
        }

        stopDjCapture()
        startForegroundForDjCapture()

        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (e: SecurityException) {
            Log.e(TAG, "Unable to obtain MediaProjection for DJ capture", e)
            restoreListenerNotificationIfRunning()
            return
        } ?: run {
            restoreListenerNotificationIfRunning()
            return
        }

        val transport = try {
            UdpAudioTransport(0, network = boundNetwork)
        } catch (e: IOException) {
            Log.e(TAG, "Failed to bind UDP transport for DJ uplink", e)
            runCatching { projection.stop() }
            restoreListenerNotificationIfRunning()
            return
        }

        // OpusCodec keeps separate encoder_ and decoder_ guarded by gOpusMutex,
        // so initializing the encoder here does not affect active listener decoding.
        val opusReady = NativeAudioBridge.isAvailable() &&
            NativeAudioBridge.nativeIsUsingOpus() &&
            NativeAudioBridge.nativeInitEncoder(
                sampleRate = WireProtocol.SAMPLE_RATE,
                channels = WireProtocol.CHANNELS,
                bitrate = ControlMessage.DEFAULT_OPUS_BITRATE,
            )
        if (!opusReady) {
            Log.w(TAG, "Opus encoder unavailable for DJ capture; sending silence headers")
        }

        val hostTarget = InetSocketAddress(hostIp, WireProtocol.AUDIO_PORT)
        projection.registerCallback(djProjectionCallback, mainHandler)

        val source = AudioCaptureSource(projection) { pcm, isSilent ->
            onDjCapturedFrame(pcm, isSilent, hostTarget)
        }

        synchronized(djLock) {
            djMediaProjection = projection
            djTransport = transport
            djEncoderInitialized = opusReady
            djCaptureSource = source
        }

        mutedByDjSharing.set(true)
        _djInvited.value = false
        _isDjSharing.value = true
        applyEffectiveGain()

        if (!source.start()) {
            Log.e(TAG, "Failed to start AudioCaptureSource for DJ uplink")
            stopDjCapture()
        }
    }

    private fun onDjCapturedFrame(
        pcm: FloatArray,
        isSilent: Boolean,
        target: InetSocketAddress,
    ) {
        val transport = djTransport ?: return
        val seq = djAudioSeq.getAndIncrement()
        val timestampUs = System.nanoTime() / 1_000L
        val usingOpus = djEncoderInitialized &&
            NativeAudioBridge.isAvailable() &&
            NativeAudioBridge.nativeIsUsingOpus()

        if (!usingOpus || isSilent) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = timestampUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            runCatching { transport.send(header, djEmptyPayload, target, 0) }
            return
        }

        val encodedLen = NativeAudioBridge.nativeEncode(pcm, WireProtocol.FRAME_SAMPLES, djEncodeBuffer)
        if (encodedLen <= 0 || encodedLen > djEncodeBuffer.size) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = timestampUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            runCatching { transport.send(header, djEmptyPayload, target, 0) }
            return
        }

        val header = WireProtocol.AudioHeader(
            flags = 0,
            seq = seq,
            targetPlayTimeUs = timestampUs,
            payloadLen = encodedLen,
            frameDurationSamples = WireProtocol.FRAME_SAMPLES,
        )
        runCatching { transport.send(header, djEncodeBuffer, target, encodedLen) }
    }

    private fun stopDjCapture() {
        val source: AudioCaptureSource?
        val projection: MediaProjection?
        val transport: UdpAudioTransport?
        synchronized(djLock) {
            source = djCaptureSource
            djCaptureSource = null
            projection = djMediaProjection
            djMediaProjection = null
            transport = djTransport
            djTransport = null
            djEncoderInitialized = false
        }

        source?.stop()
        if (projection != null) {
            runCatching { projection.unregisterCallback(djProjectionCallback) }
            runCatching { projection.stop() }
        }
        runCatching { transport?.close() }

        val wasMutedForDj = mutedByDjSharing.getAndSet(false)
        val wasSharing = _isDjSharing.value || wasMutedForDj
        _isDjSharing.value = false
        if (wasSharing) {
            if (NativeAudioBridge.isAvailable()) {
                NativeAudioBridge.nativeClearBuffer()
            }
            if (running.get() && exclusiveAudio) {
                focusController.registerPlaybackCallbackIfNeeded()
                focusController.requestFocus()
            }
            applyEffectiveGain()
            restoreListenerNotificationIfRunning()
        }
    }

    private fun sendDjDeclineToHost() {
        val client = controlClient ?: return
        if (!client.isConnected) return
        Thread({
            runCatching {
                val msg = ControlMessage.SetAudioSource(targetClientId = "")
                client.writeFrame(msg.encodeJson())
            }
        }, "Synco-ListenerDeclineDj").start()
    }

    private fun declineDjInvite() {
        _djInvited.value = false
        cancelDjInviteNotification()
        if (_isDjSharing.value || djCaptureSource != null) {
            stopDjCapture()
        }
        sendDjDeclineToHost()
    }

    private fun showDjInviteNotification(hostName: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val acceptIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_ACCEPT_DJ_INVITE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val acceptPending = PendingIntent.getActivity(
            this,
            20,
            acceptIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val rejectIntent = Intent(this, ListenerAudioService::class.java).apply {
            action = ACTION_DECLINE_DJ_INVITE
        }
        val rejectPending = PendingIntent.getService(
            this,
            21,
            rejectIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val caller = hostName.ifBlank { "Host" }
        val notification = NotificationCompat.Builder(this, SyncoApp.CHANNEL_DJ_INVITE)
            .setContentTitle("$caller made you the DJ")
            .setContentText("Share your phone's audio with the room?")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(acceptPending)
            .addAction(android.R.drawable.ic_media_play, "Share Audio", acceptPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Reject", rejectPending)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID_DJ_INVITE, notification) }
    }

    private fun cancelDjInviteNotification() {
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID_DJ_INVITE)
        }
    }

    private fun startForegroundForDjCapture() {
        cancelDjInviteNotification()
        val notification = buildNotification("Sharing your audio as DJ", sharingDj = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            }.onFailure {
                Log.w(TAG, "Failed to elevate foreground service type for DJ capture", it)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun restoreListenerNotificationIfRunning() {
        if (!running.get()) return
        val label = lastHostName.ifBlank { currentHostIp }.ifBlank { "room" }
        runCatching { startForegroundWithNotification("Listening to $label") }
    }

    private fun Intent.extractDjProjectionData(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA)
        }
    }

    private fun buildRoomMembers(
        roomId: String,
        hostName: String,
        hostAvatarId: Int,
        clients: List<ControlMessage.ClientInfo>,
        activeSourceId: String,
    ): List<RoomMember> {
        val members = ArrayList<RoomMember>(clients.size + 1)
        val hostIsDj = activeSourceId.isBlank() ||
            activeSourceId == "host" ||
            activeSourceId.startsWith("host-")
        if (hostName.isNotBlank()) {
            members.add(
                RoomMember(
                    id = if (roomId.isNotBlank()) "host-$roomId" else "host",
                    name = hostName,
                    avatarId = hostAvatarId,
                    isHost = true,
                    isDj = hostIsDj,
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
                    isDj = client.clientId == activeSourceId,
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

    private fun buildNotification(text: String, sharingDj: Boolean = _isDjSharing.value): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val leaveIntent = Intent(this, ListenerAudioService::class.java).apply {
            action = ACTION_STOP
        }
        val leavePending = PendingIntent.getService(
            this,
            11,
            leaveIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, SyncoApp.CHANNEL_AUDIO_SYNC)
            .setContentTitle("Synco Listener")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Leave Room", leavePending)
        if (sharingDj) {
            val stopShareIntent = Intent(this, ListenerAudioService::class.java).apply {
                action = ACTION_STOP_DJ_CAPTURE
            }
            val stopSharePending = PendingIntent.getService(
                this,
                12,
                stopShareIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Stop Sharing", stopSharePending)
        }
        return builder.build()
    }

    companion object {
        const val ACTION_START = "com.synco.action.LISTENER_START"
        const val ACTION_STOP = "com.synco.action.LISTENER_STOP"
        const val ACTION_SET_EARBUD_OFFSET = "com.synco.action.SET_EARBUD_OFFSET"
        const val ACTION_UPDATE_AUDIO_SETTINGS = "com.synco.action.UPDATE_AUDIO_SETTINGS"
        const val ACTION_RESUME_AUDIO = "com.synco.action.RESUME_AUDIO"
        const val ACTION_START_DJ_CAPTURE = "com.synco.action.START_DJ_CAPTURE"
        const val ACTION_STOP_DJ_CAPTURE = "com.synco.action.STOP_DJ_CAPTURE"
        const val ACTION_ACCEPT_DJ_INVITE = "com.synco.action.ACCEPT_DJ_INVITE"
        const val ACTION_DECLINE_DJ_INVITE = "com.synco.action.DECLINE_DJ_INVITE"
        const val EXTRA_MEDIA_PROJECTION_RESULT_CODE = "com.synco.extra.LISTENER_MP_RESULT_CODE"
        const val EXTRA_MEDIA_PROJECTION_DATA = "com.synco.extra.LISTENER_MP_DATA"
        const val EXTRA_HOST_IP = "com.synco.extra.HOST_IP"
        const val EXTRA_OFFSET_MS = "com.synco.extra.OFFSET_MS"
        const val EXTRA_EXCLUSIVE_AUDIO = "com.synco.extra.EXCLUSIVE_AUDIO"
        const val EXTRA_PAUSE_ON_DISCONNECT = "com.synco.extra.PAUSE_ON_DISCONNECT"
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

        private val _pauseReason = MutableStateFlow<String?>(null)
        val pauseReason: StateFlow<String?> = _pauseReason.asStateFlow()

        private val _djInvited = MutableStateFlow(false)
        val djInvited: StateFlow<Boolean> = _djInvited.asStateFlow()

        private val _isDjSharing = MutableStateFlow(false)
        val isDjSharing: StateFlow<Boolean> = _isDjSharing.asStateFlow()

        private val _localClientId = MutableStateFlow("")
        val localClientId: StateFlow<String> = _localClientId.asStateFlow()

        private const val TAG = "ListenerAudioService"
        private const val NOTIFICATION_ID = 1002
        private const val NOTIFICATION_ID_DJ_INVITE = 1003
        private const val PAUSE_REASON_OTHER_APP = "Paused for another app"
        private const val PAUSE_REASON_DISCONNECTED = "Muted: headset disconnected"
        private const val SYNC_RETRY_MS = 250L
        private const val SYNC_INTERVAL_MS = 10_000L
        private const val MAX_LATENCY_SAMPLES = 30
        private const val RECONNECT_INITIAL_MS = 500L
        private const val RECONNECT_MAX_MS = 8_000L
        private const val THREAD_JOIN_TIMEOUT_MS = 500L
        private const val MAX_PLC_FRAMES = 1
        private const val MIN_DRIFT_RATIO = 0.995
        private const val MAX_DRIFT_RATIO = 1.005
        private const val DRIFT_PROPORTIONAL_GAIN = 1e-7
    }
}
