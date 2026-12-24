package com.synco.service

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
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
import com.synco.network.EphemeralHotspotManager
import com.synco.network.EphemeralHotspotState
import com.synco.network.TcpControlServer
import com.synco.network.UdpAudioTransport
import com.synco.network.UdpSyncResponder
import com.synco.protocol.ControlMessage
import com.synco.protocol.HostLatencyTracker
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.RoomMember
import com.synco.protocol.SessionState
import com.synco.protocol.WireProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class HostAudioService : Service() {
    private data class ConnectedClient(
        val info: ControlMessage.ClientInfo,
        val audioTarget: InetSocketAddress,
        val connection: TcpControlServer.ClientConnection,
    )

    private val stateLock = Any()
    private val remoteDjLock = Any()
    private val remoteDjLatencyTracker = HostLatencyTracker()
    private val serversStarted = AtomicBoolean(false)
    private val opusUnavailableLogged = AtomicBoolean(false)
    private val audioSeq = AtomicInteger(0)
    private val clients = ConcurrentHashMap<String, ConnectedClient>()
    private val encodeBuffer = ByteArray(WireProtocol.MAX_UDP_PAYLOAD_BYTES - WireProtocol.AUDIO_HEADER_BYTES)
    private val remoteDjPcmBuffer = FloatArray(WireProtocol.FRAME_SAMPLES * WireProtocol.CHANNELS)
    private val emptyPayload = ByteArray(0)
    private val roomId = UUID.randomUUID().toString().take(8)
    private val remoteDjFocusController by lazy {
        ExclusiveAudioFocusController(
            context = this,
            isActive = { serversStarted.get() && activeSourceId.isNotBlank() && remoteDjPlaybackActive },
            isEnabled = { true },
            onStateChanged = { focusState, shouldClearBuffer ->
                applyRemoteDjFocusGain(focusState, shouldClearBuffer)
            },
        )
    }
    @Volatile
    private var hostDisplayName: String = "Synco Host"
    @Volatile
    private var hostAvatarId: Int = 0

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var serviceScope: CoroutineScope? = null
    private var hotspotObserverJob: Job? = null
    private var hotspotManager: EphemeralHotspotManager? = null

    @Volatile
    private var tcpServer: TcpControlServer? = null
    @Volatile
    private var udpSyncResponder: UdpSyncResponder? = null
    @Volatile
    private var udpAudioTransport: UdpAudioTransport? = null
    @Volatile
    private var mediaProjection: MediaProjection? = null
    @Volatile
    private var captureSource: AudioCaptureSource? = null
    @Volatile
    private var encoderInitialized = false
    @Volatile
    private var remoteDjPlaybackActive = false
    @Volatile
    private var remoteDjDecoderInitialized = false
    private var lastRemoteDjSeq: Int? = null
    @Volatile
    private var activeSourceId: String = ""
    @Volatile
    private var lastRemoteDjPacketMs: Long = 0L

    private var tcpThread: Thread? = null
    private var syncThread: Thread? = null
    private var relayThread: Thread? = null
    private var clientExecutor: ExecutorService? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            stopCapture()
            broadcastRoomState()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stop()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_SET_DJ -> {
                if (serversStarted.get()) {
                    handleSetDj(intent.getStringExtra(EXTRA_TARGET_CLIENT_ID))
                }
                return START_NOT_STICKY
            }
            ACTION_KICK_CLIENT -> {
                if (serversStarted.get()) {
                    handleKickClient(intent.getStringExtra(EXTRA_TARGET_CLIENT_ID))
                }
                return START_NOT_STICKY
            }
        }

        val projectionResultCode = intent?.getIntExtra(
            EXTRA_MEDIA_PROJECTION_RESULT_CODE,
            Activity.RESULT_CANCELED,
        ) ?: Activity.RESULT_CANCELED
        val projectionData = intent?.extractProjectionData()
        val hasProjection = projectionResultCode == Activity.RESULT_OK && projectionData != null
        val enableHotspot = intent?.getBooleanExtra(EXTRA_ENABLE_EPHEMERAL_HOTSPOT, false) == true
        intent?.getStringExtra(EXTRA_HOST_NAME)?.trim()?.takeIf { it.isNotBlank() }?.let {
            hostDisplayName = it
        }
        if (intent?.hasExtra(EXTRA_HOST_AVATAR_ID) == true) {
            hostAvatarId = intent.getIntExtra(EXTRA_HOST_AVATAR_ID, 0)
        }

        if (!startForegroundNotification(hasProjection)) {
            stop()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireLocks()
        startServersIfNeeded()

        if (serversStarted.get() && enableHotspot) {
            startEphemeralHotspotIfNeeded()
        }

        if (serversStarted.get() && hasProjection && captureSource == null) {
            startCapture(projectionResultCode, projectionData!!)
        }
        publishHostingState()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stop()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNotification(hasProjection: Boolean): Boolean {
        val text = if (hasProjection) "Hosting Synco room (capturing audio)" else "Hosting Synco room"
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = if (hasProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            return try {
                startForeground(NOTIFICATION_ID, notification, fgsType)
                true
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to start foreground service with mediaProjection type", e)
                _state.value = SessionState.Error("Screen capture denied by system")
                if (hasProjection) {
                    // Satisfy startForegroundService() contract before stopSelf() to avoid
                    // ForegroundServiceDidNotStartInTimeException.
                    runCatching {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification("Screen capture permission denied by system"),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                        )
                    }
                }
                false
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
            return true
        }
    }

    private fun startServersIfNeeded() {
        if (!serversStarted.compareAndSet(false, true)) return

        synchronized(stateLock) {
            val audioTransport = try {
                UdpAudioTransport(WireProtocol.AUDIO_PORT)
            } catch (e: IOException) {
                Log.e(TAG, "Failed to bind UDP audio transport on ${WireProtocol.AUDIO_PORT}", e)
                serversStarted.set(false)
                return
            }
            val server = TcpControlServer(WireProtocol.CONTROL_PORT)
            val responder = UdpSyncResponder(WireProtocol.SYNC_PORT)
            val executor = Executors.newCachedThreadPool { r ->
                Thread(r, "synco-tcp-client").apply { isDaemon = true }
            }

            udpAudioTransport = audioTransport
            tcpServer = server
            udpSyncResponder = responder
            clientExecutor = executor

            tcpThread = Thread({
                try {
                    server.start { conn ->
                        try {
                            executor.execute { handleClientConnection(conn) }
                        } catch (_: Throwable) {
                            conn.close()
                        }
                    }
                } catch (e: IOException) {
                    Log.e(TAG, "TcpControlServer stopped with error", e)
                }
            }, "synco-tcp-control").apply {
                isDaemon = true
                start()
            }

            syncThread = Thread({
                try {
                    responder.start()
                } catch (e: IOException) {
                    Log.e(TAG, "UdpSyncResponder stopped with error", e)
                }
            }, "synco-udp-sync").apply {
                isDaemon = true
                start()
            }

            relayThread = Thread({
                runRemoteDjRelayLoop(audioTransport)
            }, "synco-udp-relay").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleClientConnection(conn: TcpControlServer.ClientConnection) {
        var registeredClientId: String? = null
        try {
            while (serversStarted.get()) {
                val json = conn.readFrame() ?: break
                when (val msg = ControlMessage.decodeJson(json)) {
                    is ControlMessage.Join -> {
                        val remoteIp = conn.remoteAddress?.address
                        if (remoteIp == null || msg.udpAudioPort !in 1..65535) {
                            Log.w(TAG, "Ignoring JOIN with invalid remote/port: ${msg.clientId}:${msg.udpAudioPort}")
                            continue
                        }
                        val clampedOffset = ControlMessage.clampEarbudOffsetMs(msg.earbudOffsetMs)
                        val info = ControlMessage.ClientInfo(
                            clientId = msg.clientId,
                            deviceName = msg.deviceName,
                            udpAudioPort = msg.udpAudioPort,
                            earbudOffsetMs = clampedOffset,
                            avatarId = msg.avatarId,
                        )
                        val connected = ConnectedClient(
                            info = info,
                            audioTarget = InetSocketAddress(remoteIp, msg.udpAudioPort),
                            connection = conn,
                        )
                        clients[msg.clientId] = connected
                        registeredClientId = msg.clientId

                        val welcome = ControlMessage.Welcome(
                            roomId = roomId,
                            hostName = hostDisplayName,
                            hostAvatarId = hostAvatarId,
                            sampleRate = WireProtocol.SAMPLE_RATE,
                            channels = WireProtocol.CHANNELS,
                            frameMs = WireProtocol.FRAME_MS,
                            opusBitrate = ControlMessage.DEFAULT_OPUS_BITRATE,
                            targetPlayDelayMs = ControlMessage.DEFAULT_TARGET_PLAY_DELAY_MS,
                        )
                        conn.writeFrame(welcome.encodeJson())
                        broadcastRoomState()
                    }
                    is ControlMessage.Leave -> {
                        clients.remove(msg.clientId)
                        if (activeSourceId == msg.clientId) {
                            activeSourceId = ""
                            lastRemoteDjPacketMs = 0L
                            stopHostRemoteDjPlayback()
                        }
                        if (registeredClientId == msg.clientId) {
                            registeredClientId = null
                        }
                        broadcastRoomState()
                    }
                    is ControlMessage.SetClientDelay -> {
                        val clampedOffset = ControlMessage.clampEarbudOffsetMs(msg.earbudOffsetMs)
                        val updated = clients.computeIfPresent(msg.clientId) { _, existing ->
                            existing.copy(info = existing.info.copy(earbudOffsetMs = clampedOffset))
                        }
                        if (updated != null) {
                            broadcastRoomState()
                        }
                    }
                    is ControlMessage.SetAudioSource -> {
                        val senderId = registeredClientId
                        if (senderId != null && senderId == activeSourceId && msg.targetClientId.isBlank()) {
                            Log.i(TAG, "Active DJ $senderId declined/released DJ role; reverting to host")
                            activeSourceId = ""
                            lastRemoteDjPacketMs = 0L
                            stopHostRemoteDjPlayback()
                            broadcastRoomState()
                        }
                    }
                    else -> {
                        // Ignore unexpected/malformed frames on host control socket.
                    }
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "Client control connection closed: ${e.message}")
        } finally {
            registeredClientId?.let { id ->
                val removed = clients.computeIfPresent(id) { _, existing ->
                    if (existing.connection === conn) null else existing
                }
                if (removed == null) {
                    if (activeSourceId == id) {
                        activeSourceId = ""
                        lastRemoteDjPacketMs = 0L
                        stopHostRemoteDjPlayback()
                    }
                    broadcastRoomState()
                }
            }
            conn.close()
        }
    }

    private fun handleSetDj(rawTargetClientId: String?) {
        val targetId = rawTargetClientId?.trim().orEmpty()
        if (targetId.isEmpty() || targetId == "host" || targetId == "host-$roomId") {
            activeSourceId = ""
            lastRemoteDjPacketMs = 0L
            stopHostRemoteDjPlayback()
            broadcastRoomState()
            return
        }
        if (!clients.containsKey(targetId)) {
            Log.w(TAG, "Ignoring ACTION_SET_DJ for disconnected client: $targetId")
            return
        }
        activeSourceId = targetId
        lastRemoteDjPacketMs = 0L
        startHostRemoteDjPlayback()
        broadcastRoomState()
    }

    private fun handleKickClient(rawTargetClientId: String?) {
        val targetId = rawTargetClientId?.trim().orEmpty()
        if (targetId.isEmpty()) return
        val removed = clients.remove(targetId)
        if (activeSourceId == targetId) {
            activeSourceId = ""
            lastRemoteDjPacketMs = 0L
            stopHostRemoteDjPlayback()
        }
        if (removed != null) {
            val kickJson = ControlMessage.Kick(
                clientId = targetId,
                reason = "Removed by host",
            ).encodeJson()
            val executor = clientExecutor
            if (executor != null && !executor.isShutdown) {
                try {
                    executor.execute {
                        try {
                            removed.connection.writeFrame(kickJson)
                        } catch (_: IOException) {
                            // Best-effort delivery before closing socket.
                        } finally {
                            removed.connection.close()
                        }
                    }
                } catch (_: Throwable) {
                    removed.connection.close()
                }
            } else {
                removed.connection.close()
            }
        }
        broadcastRoomState()
    }

    private fun isRemoteDjStreaming(): Boolean {
        val lastMs = lastRemoteDjPacketMs
        return lastMs > 0L && (System.currentTimeMillis() - lastMs) <= REMOTE_DJ_ACTIVE_WINDOW_MS
    }

    private fun applyRemoteDjFocusGain(focusState: FocusGainState, shouldClearBuffer: Boolean) {
        if (!remoteDjPlaybackActive) return
        if (NativeAudioBridge.isAvailable()) {
            if (shouldClearBuffer) {
                NativeAudioBridge.nativeClearBuffer()
            }
            NativeAudioBridge.nativeSetGain(remoteDjFocusController.effectiveGain(1.0f))
        }
        _pauseReason.value = when (focusState) {
            FocusGainState.MUTED -> PAUSE_REASON_OTHER_APP
            FocusGainState.DUCKED, FocusGainState.FULL -> null
        }
    }

    private fun startHostRemoteDjPlayback() {
        synchronized(remoteDjLock) {
            lastRemoteDjSeq = null
            remoteDjLatencyTracker.reset()
            _latencyTelemetry.value = LatencyTelemetry()
            if (!NativeAudioBridge.isAvailable()) return
            if (!remoteDjPlaybackActive) {
                NativeAudioBridge.nativeStart()
                remoteDjPlaybackActive = true
            }
            if (!remoteDjDecoderInitialized && NativeAudioBridge.nativeIsUsingOpus()) {
                remoteDjDecoderInitialized = NativeAudioBridge.nativeInitDecoder(
                    sampleRate = WireProtocol.SAMPLE_RATE,
                    channels = WireProtocol.CHANNELS,
                )
            }
        }
        remoteDjFocusController.registerPlaybackCallbackIfNeeded()
        remoteDjFocusController.requestFocus()
    }

    private fun stopHostRemoteDjPlayback() {
        synchronized(remoteDjLock) {
            lastRemoteDjSeq = null
            remoteDjLatencyTracker.reset()
            if (remoteDjPlaybackActive) {
                remoteDjPlaybackActive = false
                if (NativeAudioBridge.isAvailable()) {
                    NativeAudioBridge.nativeStop()
                }
            }
        }
        remoteDjFocusController.release()
        _pauseReason.value = null
        _latencyTelemetry.value = LatencyTelemetry()
    }

    private fun enqueueRemoteDjPcm(totalFloats: Int) {
        val buffered = NativeAudioBridge.nativeGetBufferedSamples()
        if (buffered > MAX_REMOTE_DJ_BUFFERED_SAMPLES) {
            NativeAudioBridge.nativeClearBuffer()
            NativeAudioBridge.nativeSetDriftRatio(1.0)
        } else {
            val errorSamples = buffered - TARGET_REMOTE_DJ_BUFFERED_SAMPLES
            val ratio = (1.0 + errorSamples * REMOTE_DJ_DRIFT_GAIN)
                .coerceIn(REMOTE_DJ_MIN_DRIFT_RATIO, REMOTE_DJ_MAX_DRIFT_RATIO)
            NativeAudioBridge.nativeSetDriftRatio(ratio)
        }
        NativeAudioBridge.nativeEnqueuePcm(remoteDjPcmBuffer, totalFloats)
    }

    private fun playRemoteDjPacketLocally(packet: UdpAudioTransport.AudioPacket) {
        var needsFocusSetup = false
        synchronized(remoteDjLock) {
            if (activeSourceId.isBlank() || !NativeAudioBridge.isAvailable()) return
            if (!remoteDjPlaybackActive) {
                NativeAudioBridge.nativeStart()
                remoteDjPlaybackActive = true
                needsFocusSetup = true
            }
            if (!remoteDjDecoderInitialized && NativeAudioBridge.nativeIsUsingOpus()) {
                remoteDjDecoderInitialized = NativeAudioBridge.nativeInitDecoder(
                    sampleRate = WireProtocol.SAMPLE_RATE,
                    channels = WireProtocol.CHANNELS,
                )
            }
            if (!remoteDjDecoderInitialized) return

            val header = packet.header
            val prevSeq = lastRemoteDjSeq
            lastRemoteDjSeq = header.seq

            if (prevSeq != null) {
                val gap = header.seq - prevSeq - 1
                if (gap > 0 && NativeAudioBridge.nativeGetBufferedSamples() < PLC_SKIP_THRESHOLD_SAMPLES) {
                    val plcCount = gap.coerceAtMost(MAX_PLC_FRAMES)
                    repeat(plcCount) {
                        val plcSamples = NativeAudioBridge.nativeDecodePlc(
                            remoteDjPcmBuffer,
                            WireProtocol.FRAME_SAMPLES,
                        )
                        if (plcSamples > 0) {
                            val totalFloats = (plcSamples * WireProtocol.CHANNELS)
                                .coerceAtMost(remoteDjPcmBuffer.size)
                            enqueueRemoteDjPcm(totalFloats)
                        }
                    }
                }
            }

            val isSilence = (header.flags.toInt() and WireProtocol.FLAG_SILENCE.toInt()) != 0
            if (isSilence || packet.payload.isEmpty()) return

            val frameSize = header.frameDurationSamples
                .takeIf { it in 1..WireProtocol.FRAME_SAMPLES }
                ?: WireProtocol.FRAME_SAMPLES

            val decodedSamples = NativeAudioBridge.nativeDecode(
                data = packet.payload,
                length = packet.payload.size,
                outPcm = remoteDjPcmBuffer,
                frameSize = frameSize,
                decodeFec = false,
            )
            if (decodedSamples <= 0) return

            val totalFloats = (decodedSamples * WireProtocol.CHANNELS)
                .coerceAtMost(remoteDjPcmBuffer.size)
            enqueueRemoteDjPcm(totalFloats)
        }
        if (needsFocusSetup) {
            remoteDjFocusController.registerPlaybackCallbackIfNeeded()
            remoteDjFocusController.requestFocus()
        }
    }

    private fun runRemoteDjRelayLoop(transport: UdpAudioTransport) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        while (serversStarted.get()) {
            val packet = try {
                transport.receive()
            } catch (_: IOException) {
                if (!serversStarted.get()) break
                continue
            } ?: continue

            val djId = activeSourceId
            if (djId.isBlank()) continue
            val djClient = clients[djId] ?: continue
            val senderIp = packet.sender?.address ?: continue
            if (senderIp != djClient.audioTarget.address) continue

            lastRemoteDjPacketMs = System.currentTimeMillis()
            val isSilence = (packet.header.flags.toInt() and WireProtocol.FLAG_SILENCE.toInt()) != 0 ||
                packet.payload.isEmpty()
            val telemetryUpdate = synchronized(remoteDjLock) {
                remoteDjLatencyTracker.recordPacket(System.nanoTime() / 1_000L, isSilence)
            }
            if (telemetryUpdate != null) {
                _latencyTelemetry.value = telemetryUpdate
            }
            playRemoteDjPacketLocally(packet)

            val targets = clients.values
                .filter { it.info.clientId != djId }
                .map { it.audioTarget }
            if (targets.isEmpty()) continue

            val relayHeader = packet.header.copy(
                seq = audioSeq.getAndIncrement(),
                targetPlayTimeUs = (System.nanoTime() / 1_000L) + TARGET_PLAY_DELAY_US,
            )
            sendSafely(transport, relayHeader, packet.payload, targets, packet.payload.size)
        }
    }

    private fun broadcastRoomState() {
        publishHostingState()
        val snapshot = clients.values.toList()
        if (snapshot.isEmpty()) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val executor = clientExecutor ?: return
            try {
                executor.execute { broadcastRoomState() }
            } catch (_: Throwable) {
                // Executor shutting down.
            }
            return
        }
        val currentSourceId = activeSourceId
        val isPlaying = if (currentSourceId.isNotBlank()) {
            isRemoteDjStreaming()
        } else {
            captureSource?.isRunning == true
        }
        val state = ControlMessage.RoomState(
            playing = isPlaying,
            globalGain = 1.0,
            clients = snapshot.map { it.info },
            hostName = hostDisplayName,
            hostAvatarId = hostAvatarId,
            activeSourceId = currentSourceId,
        )
        val json = state.encodeJson()
        for (client in snapshot) {
            try {
                client.connection.writeFrame(json)
            } catch (_: IOException) {
                // Socket read loop will clean up disconnected client.
            }
        }
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (e: SecurityException) {
            Log.e(TAG, "Unable to obtain MediaProjection", e)
            return
        } ?: return

        projection.registerCallback(projectionCallback, null)

        val opusReady = NativeAudioBridge.isAvailable() &&
            NativeAudioBridge.nativeIsUsingOpus() &&
            NativeAudioBridge.nativeInitEncoder(
                sampleRate = WireProtocol.SAMPLE_RATE,
                channels = WireProtocol.CHANNELS,
                bitrate = ControlMessage.DEFAULT_OPUS_BITRATE,
            )
        encoderInitialized = opusReady
        if (!opusReady) {
            logOpusUnavailableOnce()
        }

        val source = AudioCaptureSource(projection) { pcm, isSilent ->
            onCapturedFrame(pcm, isSilent)
        }

        synchronized(stateLock) {
            mediaProjection = projection
            captureSource = source
        }

        if (!source.start()) {
            Log.e(TAG, "Failed to start AudioCaptureSource")
            stopCapture()
            return
        }
        broadcastRoomState()
    }

    private fun onCapturedFrame(pcm: FloatArray, isSilent: Boolean) {
        if (activeSourceId.isNotBlank()) return
        val transport = udpAudioTransport ?: return
        val targets = clients.values.map { it.audioTarget }
        if (targets.isEmpty()) return

        val seq = audioSeq.getAndIncrement()
        val targetPlayTimeUs = (System.nanoTime() / 1_000L) + TARGET_PLAY_DELAY_US
        val usingOpus = encoderInitialized && NativeAudioBridge.isAvailable() && NativeAudioBridge.nativeIsUsingOpus()

        if (!usingOpus) {
            logOpusUnavailableOnce()
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = targetPlayTimeUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            sendSafely(transport, header, emptyPayload, targets, 0)
            return
        }

        if (isSilent) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = targetPlayTimeUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            sendSafely(transport, header, emptyPayload, targets, 0)
            return
        }

        val encodedLen = NativeAudioBridge.nativeEncode(pcm, WireProtocol.FRAME_SAMPLES, encodeBuffer)
        if (encodedLen <= 0 || encodedLen > encodeBuffer.size) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = targetPlayTimeUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            sendSafely(transport, header, emptyPayload, targets, 0)
            return
        }

        val header = WireProtocol.AudioHeader(
            flags = 0,
            seq = seq,
            targetPlayTimeUs = targetPlayTimeUs,
            payloadLen = encodedLen,
            frameDurationSamples = WireProtocol.FRAME_SAMPLES,
        )
        sendSafely(transport, header, encodeBuffer, targets, encodedLen)
    }

    private fun sendSafely(
        transport: UdpAudioTransport,
        header: WireProtocol.AudioHeader,
        payload: ByteArray,
        targets: List<InetSocketAddress>,
        payloadLength: Int,
    ) {
        try {
            transport.send(header, payload, targets, payloadLength)
        } catch (_: IOException) {
            // Transport closing or transient network error.
        }
    }

    private fun logOpusUnavailableOnce() {
        if (opusUnavailableLogged.compareAndSet(false, true)) {
            Log.w(TAG, "Opus encoder unavailable; sending FLAG_SILENCE headers with empty payload")
        }
    }

    private fun stopCapture() {
        val source: AudioCaptureSource?
        val projection: MediaProjection?
        val releaseEncoder: Boolean
        synchronized(stateLock) {
            source = captureSource
            captureSource = null
            projection = mediaProjection
            mediaProjection = null
            releaseEncoder = encoderInitialized
            encoderInitialized = false
        }

        source?.stop()
        if (projection != null) {
            runCatching { projection.unregisterCallback(projectionCallback) }
            runCatching { projection.stop() }
        }
        if (releaseEncoder && NativeAudioBridge.isAvailable() && !remoteDjDecoderInitialized) {
            NativeAudioBridge.nativeRelease()
        }
    }

    private fun startEphemeralHotspotIfNeeded() {
        val manager = synchronized(stateLock) {
            hotspotManager ?: EphemeralHotspotManager(applicationContext).also { created ->
                hotspotManager = created
                val scope = serviceScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Default).also {
                    serviceScope = it
                }
                hotspotObserverJob?.cancel()
                hotspotObserverJob = scope.launch {
                    created.state.collect { state ->
                        _ephemeralHotspotState.value = state
                    }
                }
            }
        }
        manager.start()
    }

    private fun stopEphemeralHotspot() {
        val manager: EphemeralHotspotManager?
        val job: Job?
        val scope: CoroutineScope?
        synchronized(stateLock) {
            manager = hotspotManager
            hotspotManager = null
            job = hotspotObserverJob
            hotspotObserverJob = null
            scope = serviceScope
            serviceScope = null
        }
        job?.cancel()
        manager?.stop()
        scope?.cancel()
        _ephemeralHotspotState.value = EphemeralHotspotState.Inactive
    }

    private fun stop() {
        serversStarted.set(false)
        activeSourceId = ""
        lastRemoteDjPacketMs = 0L
        stopEphemeralHotspot()
        stopHostRemoteDjPlayback()
        stopCapture()

        val server: TcpControlServer?
        val responder: UdpSyncResponder?
        val transport: UdpAudioTransport?
        val executor: ExecutorService?
        val tThread: Thread?
        val sThread: Thread?
        val rThread: Thread?
        synchronized(stateLock) {
            server = tcpServer
            tcpServer = null
            responder = udpSyncResponder
            udpSyncResponder = null
            transport = udpAudioTransport
            udpAudioTransport = null
            executor = clientExecutor
            clientExecutor = null
            tThread = tcpThread
            tcpThread = null
            sThread = syncThread
            syncThread = null
            rThread = relayThread
            relayThread = null
        }

        server?.stop()
        responder?.stop()
        transport?.close()

        val existingClients = clients.values.toList()
        clients.clear()
        for (client in existingClients) {
            client.connection.close()
        }

        executor?.shutdownNow()
        joinQuietly(tThread)
        joinQuietly(sThread)
        joinQuietly(rThread)
        val releaseDecoder = synchronized(remoteDjLock) {
            val hadDecoder = remoteDjDecoderInitialized
            remoteDjDecoderInitialized = false
            hadDecoder
        }
        if (releaseDecoder && NativeAudioBridge.isAvailable()) {
            NativeAudioBridge.nativeRelease()
        }
        releaseLocks()
        _roomMembers.value = emptyList()
        if (_state.value !is SessionState.Error) {
            _state.value = SessionState.Idle
        }
    }

    private fun publishHostingState() {
        if (!serversStarted.get()) return
        val clientSnapshot = clients.values.toList()
        _state.value = SessionState.Hosting(
            roomName = hostDisplayName,
            clientCount = clientSnapshot.size,
            capturing = captureSource?.isRunning == true,
        )
        val currentSourceId = activeSourceId
        val hostIsDj = currentSourceId.isBlank() || currentSourceId == "host" || currentSourceId == "host-$roomId"
        val members = ArrayList<RoomMember>(clientSnapshot.size + 1)
        members.add(
            RoomMember(
                id = "host-$roomId",
                name = hostDisplayName,
                avatarId = hostAvatarId,
                isHost = true,
                isDj = hostIsDj,
            )
        )
        for (client in clientSnapshot) {
            members.add(
                RoomMember(
                    id = client.info.clientId,
                    name = client.info.deviceName,
                    avatarId = client.info.avatarId,
                    isHost = false,
                    earbudOffsetMs = client.info.earbudOffsetMs,
                    isDj = client.info.clientId == currentSourceId,
                )
            )
        }
        _roomMembers.value = members
    }

    private fun joinQuietly(thread: Thread?) {
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(300)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Synco:HostWake").apply {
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
            wifiLock = wm.createWifiLock(mode, "Synco:HostWifi").apply {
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

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = Intent(this, HostAudioService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, SyncoApp.CHANNEL_AUDIO_SYNC)
            .setContentTitle("Synco Host")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "End Room", stopPending)
            .build()
    }

    private fun Intent.extractProjectionData(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA)
        }
    }

    companion object {
        private const val TAG = "HostAudioService"
        private const val NOTIFICATION_ID = 1001
        private const val TARGET_PLAY_DELAY_US = 80_000L
        private const val REMOTE_DJ_ACTIVE_WINDOW_MS = 1_500L
        private const val MAX_PLC_FRAMES = 1
        private const val TARGET_REMOTE_DJ_BUFFERED_MS = 25
        private const val TARGET_REMOTE_DJ_BUFFERED_SAMPLES =
            (WireProtocol.SAMPLE_RATE * TARGET_REMOTE_DJ_BUFFERED_MS / 1000) * WireProtocol.CHANNELS
        private const val PLC_SKIP_THRESHOLD_SAMPLES =
            WireProtocol.FRAME_SAMPLES * WireProtocol.CHANNELS * 2
        private const val REMOTE_DJ_DRIFT_GAIN = 2e-6
        private const val REMOTE_DJ_MIN_DRIFT_RATIO = 0.995
        private const val REMOTE_DJ_MAX_DRIFT_RATIO = 1.005
        private const val MAX_REMOTE_DJ_BUFFERED_MS = 100
        private const val MAX_REMOTE_DJ_BUFFERED_SAMPLES =
            (WireProtocol.SAMPLE_RATE * WireProtocol.CHANNELS * MAX_REMOTE_DJ_BUFFERED_MS) / 1000
        private const val PAUSE_REASON_OTHER_APP = "Paused for another app"

        const val ACTION_START = "com.synco.service.host.ACTION_START"
        const val ACTION_STOP = "com.synco.service.host.ACTION_STOP"
        const val ACTION_SET_DJ = "com.synco.service.host.ACTION_SET_DJ"
        const val ACTION_KICK_CLIENT = "com.synco.service.host.ACTION_KICK_CLIENT"
        const val EXTRA_TARGET_CLIENT_ID = "com.synco.extra.TARGET_CLIENT_ID"
        const val EXTRA_MEDIA_PROJECTION_RESULT_CODE = "com.synco.extra.MEDIA_PROJECTION_RESULT_CODE"
        const val EXTRA_MEDIA_PROJECTION_DATA = "com.synco.extra.MEDIA_PROJECTION_DATA"
        const val EXTRA_ENABLE_EPHEMERAL_HOTSPOT = "com.synco.extra.ENABLE_EPHEMERAL_HOTSPOT"
        const val EXTRA_HOST_NAME = "com.synco.extra.HOST_NAME"
        const val EXTRA_HOST_AVATAR_ID = "com.synco.extra.HOST_AVATAR_ID"

        private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
        val state: StateFlow<SessionState> = _state.asStateFlow()

        private val _roomMembers = MutableStateFlow<List<RoomMember>>(emptyList())
        val roomMembers: StateFlow<List<RoomMember>> = _roomMembers.asStateFlow()

        private val _ephemeralHotspotState = MutableStateFlow<EphemeralHotspotState>(EphemeralHotspotState.Inactive)
        val ephemeralHotspotState: StateFlow<EphemeralHotspotState> = _ephemeralHotspotState.asStateFlow()

        private val _latencyTelemetry = MutableStateFlow(LatencyTelemetry())
        val latencyTelemetry: StateFlow<LatencyTelemetry> = _latencyTelemetry.asStateFlow()

        private val _pauseReason = MutableStateFlow<String?>(null)
        val pauseReason: StateFlow<String?> = _pauseReason.asStateFlow()
    }
}
