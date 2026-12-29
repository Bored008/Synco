package com.synco

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.synco.audio.NativeAudioBridge
import com.synco.network.EphemeralHotspotState
import com.synco.network.NsdDiscovery
import com.synco.network.QrCodeGenerator
import com.synco.protocol.ControlMessage
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.RoomLink
import com.synco.protocol.RoomMember
import com.synco.protocol.SessionState
import com.synco.protocol.WireProtocol
import com.synco.service.HostAudioService
import com.synco.service.ListenerAudioService
import com.synco.ui.SyncoScreen
import com.synco.ui.SyncoTheme
import com.synco.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    private enum class PendingAction {
        NONE,
        HOST,
        LISTENER,
        SCAN_QR,
        DJ_CAPTURE,
    }

    private var pendingAction = PendingAction.NONE
    private var pendingListenerTarget: RoomLink? = null
    private var currentEarbudOffsetMs = 0
    private var hostIpText by mutableStateOf("")
    private var sessionState by mutableStateOf<SessionState>(SessionState.Idle)
    private var roomLink by mutableStateOf<String?>(null)
    private var joinedRoomLink by mutableStateOf<String?>(null)
    private var wasListenerActive = false
    private var latencyTelemetry by mutableStateOf(LatencyTelemetry())
    private var exclusiveAudio by mutableStateOf(true)
    private var pauseOnDisconnect by mutableStateOf(true)
    private var pauseReason by mutableStateOf<String?>(null)
    private var useEphemeralHotspot by mutableStateOf(false)
    private var ephemeralHotspotState by mutableStateOf<EphemeralHotspotState>(EphemeralHotspotState.Inactive)
    private var lastRoom by mutableStateOf<RoomLink?>(null)
    private var profileName by mutableStateOf("Synco User")
    private var profileAvatarId by mutableIntStateOf(0)
    private var roomMembers by mutableStateOf<List<RoomMember>>(emptyList())
    private var djInvited by mutableStateOf(false)
    private var djInviteDismissed by mutableStateOf(false)
    private var isDjSharing by mutableStateOf(false)
    private var discoveredRoomsMap by mutableStateOf<Map<String, NsdDiscovery.DiscoveredRoom>>(emptyMap())
    private var discoveredRoomLastSeenMs = mutableMapOf<String, Long>()
    private var refreshLoopJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastDiscoveryRestartMs = 0L
    private var availableUpdate by mutableStateOf<AppUpdater.UpdateInfo?>(null)
    private var updateDownloading by mutableStateOf(false)
    private var updateProgress by mutableIntStateOf(0)
    private var updateError by mutableStateOf<String?>(null)

    private lateinit var nsdDiscovery: NsdDiscovery
    private lateinit var prefs: SyncoPrefs

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents?.trim().orEmpty()
        if (contents.isEmpty()) return@registerForActivityResult
        val parsed = RoomLink.parse(contents)
        if (parsed == null || parsed.host.isBlank()) {
            Toast.makeText(this, "Invalid Synco QR code", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        hostIpText = parsed.host
        joinedRoomLink = parsed.encode()
        saveLastRoom(parsed)
        launchListenerWithPermissions(parsed)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingAction
        pendingAction = PendingAction.NONE
        when (action) {
            PendingAction.HOST -> {
                val recordAudioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                    hasPermission(Manifest.permission.RECORD_AUDIO)
                if (recordAudioGranted) {
                    launchMediaProjectionConsent()
                } else {
                    Toast.makeText(
                        this,
                        "Microphone permission is required to host audio",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            PendingAction.LISTENER -> {
                val target = pendingListenerTarget
                pendingListenerTarget = null
                startListenerService(target)
            }
            PendingAction.SCAN_QR -> {
                val cameraGranted = results[Manifest.permission.CAMERA] == true ||
                    hasPermission(Manifest.permission.CAMERA)
                if (cameraGranted) {
                    launchQrScanner()
                } else {
                    Toast.makeText(
                        this,
                        "Camera permission is required to scan QR codes",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            PendingAction.DJ_CAPTURE -> {
                val recordAudioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                    hasPermission(Manifest.permission.RECORD_AUDIO)
                if (recordAudioGranted) {
                    launchDjMediaProjectionConsent()
                } else {
                    Toast.makeText(
                        this,
                        "Microphone permission is required to share audio as DJ",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            PendingAction.NONE -> Unit
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, HostAudioService::class.java).apply {
                action = HostAudioService.ACTION_START
                putExtra(HostAudioService.EXTRA_MEDIA_PROJECTION_RESULT_CODE, result.resultCode)
                putExtra(HostAudioService.EXTRA_MEDIA_PROJECTION_DATA, data)
                putExtra(HostAudioService.EXTRA_ENABLE_EPHEMERAL_HOTSPOT, useEphemeralHotspot)
                putExtra(HostAudioService.EXTRA_HOST_NAME, profileName)
                putExtra(HostAudioService.EXTRA_HOST_AVATAR_ID, profileAvatarId)
            }
            startForegroundService(intent)

            val roomName = currentRoomName()
            nsdDiscovery.registerHost(
                roomName = roomName,
                port = WireProtocol.CONTROL_PORT,
                onRegistered = { _ -> },
                onError = { _ -> },
            )
            roomLink = buildRoomLink(roomName, ephemeralHotspotState)
        } else {
            Toast.makeText(
                this,
                "Audio capture permission cancelled",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private val djMediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, ListenerAudioService::class.java).apply {
                action = ListenerAudioService.ACTION_START_DJ_CAPTURE
                putExtra(ListenerAudioService.EXTRA_MEDIA_PROJECTION_RESULT_CODE, result.resultCode)
                putExtra(ListenerAudioService.EXTRA_MEDIA_PROJECTION_DATA, data)
            }
            runCatching { startService(intent) }
        } else {
            Toast.makeText(
                this,
                "DJ audio capture permission cancelled",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nsdDiscovery = NsdDiscovery(applicationContext)
        prefs = SyncoPrefs(this)
        lastRoom = prefs.loadLastRoom()
        loadProfile()
        loadAudioSettings()
        checkForAppUpdate()
        handleIncomingIntent(intent)
        lifecycleScope.launch {
            combine(
                HostAudioService.state,
                ListenerAudioService.state,
                HostAudioService.ephemeralHotspotState,
                HostAudioService.roomMembers,
                ListenerAudioService.roomMembers,
            ) { host, listener, hotspot, hostMembers, listenerMembers ->
                val combined = when {
                    host !is SessionState.Idle -> host
                    listener !is SessionState.Idle -> listener
                    else -> SessionState.Idle
                }
                val activeMembers = when {
                    host.isHosting -> hostMembers
                    listener.isListenerActive -> listenerMembers
                    else -> emptyList()
                }
                Triple(combined, hotspot, activeMembers)
            }.collect { (combined, hotspot, activeMembers) ->
                sessionState = combined
                ephemeralHotspotState = hotspot
                roomMembers = activeMembers
                if (combined.isHosting) {
                    roomLink = buildRoomLink(currentRoomName(), hotspot)
                } else if (roomLink != null) {
                    roomLink = null
                }
                if (wasListenerActive && !combined.isListenerActive) {
                    joinedRoomLink = null
                }
                wasListenerActive = combined.isListenerActive
            }
        }
        lifecycleScope.launch {
            combine(
                HostAudioService.state,
                HostAudioService.latencyTelemetry,
                ListenerAudioService.latencyTelemetry,
            ) { hostState, hostTelemetry, listenerTelemetry ->
                if (hostState is SessionState.Hosting) hostTelemetry else listenerTelemetry
            }.collect { telemetry ->
                latencyTelemetry = telemetry
            }
        }
        lifecycleScope.launch {
            combine(
                HostAudioService.state,
                HostAudioService.pauseReason,
                ListenerAudioService.pauseReason,
            ) { hostState, hostReason, listenerReason ->
                if (hostState is SessionState.Hosting) hostReason else listenerReason
            }.collect { reason ->
                pauseReason = reason
            }
        }
        lifecycleScope.launch {
            ListenerAudioService.djInvited.collect { invited ->
                djInvited = invited
                if (!invited) {
                    djInviteDismissed = false
                }
            }
        }
        lifecycleScope.launch {
            ListenerAudioService.isDjSharing.collect { sharing ->
                isDjSharing = sharing
            }
        }

        setContent {
            SyncoTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val currentLink = roomLink
                    val qrBitmap = remember(currentLink) {
                        currentLink?.let { QrCodeGenerator.encode(it)?.asImageBitmap() }
                    }
                    val hotspotStatusLabel = when (val state = ephemeralHotspotState) {
                        EphemeralHotspotState.Inactive -> null
                        EphemeralHotspotState.Starting -> "Starting private temporary hotspot..."
                        is EphemeralHotspotState.Active -> "Temp hotspot active: ${state.ssid}"
                        is EphemeralHotspotState.Error -> "Temp hotspot unavailable: ${state.message}"
                    }
                    val savedRoomLabel = lastRoom?.let { room ->
                        room.name.ifBlank { room.host }
                    }
                    val activeJoinedRoomName = if (sessionState.isListenerActive) {
                        val parsedLink = joinedRoomLink?.let { RoomLink.parse(it) }
                        val matchByIp = parsedLink?.host?.takeIf { it.isNotBlank() }?.let { hostIp ->
                            discoveredRoomsMap.values.firstOrNull { it.hostIp == hostIp }?.serviceName
                        }
                        matchByIp
                            ?: (sessionState as? SessionState.Listening)?.hostName
                            ?: (sessionState as? SessionState.Syncing)?.hostName
                            ?: parsedLink?.name
                    } else {
                        null
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        SyncoScreen(
                            platformLabel = "Android",
                            engineStatus = buildEngineStatus(),
                            onStartHost = { onHostTapped() },
                            onStartListener = { onJoinTapped() },
                            onEarbudOffsetChange = { offsetMs -> onEarbudOffsetChanged(offsetMs) },
                            sessionState = sessionState,
                            roomLink = currentLink,
                            discoveredRooms = discoveredRoomsMap.keys.sorted(),
                            onSelectRoom = { roomName -> onRoomSelected(roomName) },
                            onStopHost = { onStopHostTapped() },
                            onStopListener = { onStopListenerTapped() },
                            hostIpText = hostIpText,
                            onHostIpChange = { hostIpText = it },
                            useEphemeralHotspot = useEphemeralHotspot,
                            onUseEphemeralHotspotChange = { useEphemeralHotspot = it },
                            ephemeralHotspotStatus = hotspotStatusLabel,
                            hostQrContent = qrBitmap?.let { bitmap ->
                                {
                                    Image(
                                        bitmap = bitmap,
                                        contentDescription = "Synco room QR code",
                                        modifier = Modifier.size(196.dp),
                                    )
                                }
                            },
                            lastRoomLabel = savedRoomLabel,
                            onRejoinLastRoom = { onRejoinLastRoomTapped() },
                            onScanQr = { onScanQrTapped() },
                            profileName = profileName,
                            profileAvatarId = profileAvatarId,
                            onSaveProfile = { name, avatarId -> saveProfile(name, avatarId) },
                            roomMembers = roomMembers,
                            latencyTelemetry = latencyTelemetry,
                            joinedRoomLink = joinedRoomLink,
                            joinedRoomName = activeJoinedRoomName,
                            exclusiveAudio = exclusiveAudio,
                            onExclusiveAudioChange = { onExclusiveAudioChanged(it) },
                            pauseOnDisconnect = pauseOnDisconnect,
                            onPauseOnDisconnectChange = { onPauseOnDisconnectChanged(it) },
                            pauseReason = pauseReason,
                            onResumeAudio = { onResumeAudioTapped() },
                            isHostAdmin = sessionState.isHosting,
                            onSetDj = { memberId -> onSetDjTapped(memberId) },
                            onKickMember = { memberId -> onKickMemberTapped(memberId) },
                            djInvited = djInvited && !djInviteDismissed,
                            isDjSharing = isDjSharing,
                            onAcceptDj = { onAcceptDjTapped() },
                            onDeclineDj = { onDeclineDjTapped() },
                            onStopDjSharing = { onStopDjSharingTapped() },
                        )
                    }

                    availableUpdate?.let { update ->
                        UpdateDialog(
                            update = update,
                            downloading = updateDownloading,
                            progress = updateProgress,
                            error = updateError,
                            onDismiss = {
                                availableUpdate = null
                                updateError = null
                            },
                            onConfirmUpdate = { startAppUpdate(update) },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        startDiscoverySession()
        registerConnectivityCallback()
        startPeriodicRefresh()
    }

    override fun onStop() {
        stopPeriodicRefresh()
        unregisterConnectivityCallback()
        nsdDiscovery.stopDiscovery()
        super.onStop()
    }

    private fun startDiscoverySession() {
        lastDiscoveryRestartMs = SystemClock.elapsedRealtime()
        nsdDiscovery.startDiscovery(
            onRoomFound = { room ->
                val now = SystemClock.elapsedRealtime()
                runOnUiThread {
                    discoveredRoomLastSeenMs[room.serviceName] = now
                    discoveredRoomsMap = discoveredRoomsMap + (room.serviceName to room)
                }
            },
            onRoomLost = { serviceName ->
                runOnUiThread {
                    discoveredRoomLastSeenMs.remove(serviceName)
                    discoveredRoomsMap = discoveredRoomsMap - serviceName
                }
            },
        )
    }

    private fun refreshConnectivityAndRooms(forceDiscoveryRestart: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (sessionState.isHosting) {
            roomLink = buildRoomLink(currentRoomName(), ephemeralHotspotState)
        }
        val activeJoinedHost = if (sessionState.isListenerActive) {
            joinedRoomLink?.let { RoomLink.parse(it)?.host }
        } else {
            null
        }
        val staleKeys = discoveredRoomLastSeenMs.entries
            .filter { (name, lastSeen) ->
                val roomHost = discoveredRoomsMap[name]?.hostIp
                now - lastSeen > STALE_ROOM_TTL_MS && roomHost != activeJoinedHost
            }
            .map { it.key }
        if (staleKeys.isNotEmpty()) {
            staleKeys.forEach { discoveredRoomLastSeenMs.remove(it) }
            discoveredRoomsMap = discoveredRoomsMap - staleKeys.toSet()
        }
        if (forceDiscoveryRestart || now - lastDiscoveryRestartMs >= DISCOVERY_REFRESH_MS) {
            if (now - lastDiscoveryRestartMs >= MIN_DISCOVERY_RESTART_GAP_MS) {
                startDiscoverySession()
            }
        }
    }

    private fun startPeriodicRefresh() {
        refreshLoopJob?.cancel()
        refreshLoopJob = lifecycleScope.launch {
            while (isActive) {
                delay(DISCOVERY_REFRESH_MS)
                refreshConnectivityAndRooms(forceDiscoveryRestart = true)
            }
        }
    }

    private fun stopPeriodicRefresh() {
        refreshLoopJob?.cancel()
        refreshLoopJob = null
    }

    private fun registerConnectivityCallback() {
        unregisterConnectivityCallback()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread { refreshConnectivityAndRooms(forceDiscoveryRestart = true) }
            }

            override fun onLost(network: Network) {
                runOnUiThread {
                    discoveredRoomLastSeenMs.clear()
                    discoveredRoomsMap = emptyMap()
                    refreshConnectivityAndRooms(forceDiscoveryRestart = true)
                }
            }
        }
        networkCallback = callback
        runCatching {
            cm.registerNetworkCallback(request, callback)
        }.onFailure {
            networkCallback = null
        }
    }

    private fun unregisterConnectivityCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        }
    }

    override fun onDestroy() {
        nsdDiscovery.stopDiscovery()
        nsdDiscovery.unregisterHost()
        super.onDestroy()
    }

    private fun onRoomSelected(serviceName: String) {
        val room = discoveredRoomsMap[serviceName] ?: return
        val target = RoomLink(
            host = room.hostIp,
            port = room.port,
            name = room.serviceName,
        )
        hostIpText = room.hostIp
        joinedRoomLink = target.encode()
        saveLastRoom(target)
        launchListenerWithPermissions(target)
    }

    private fun onRejoinLastRoomTapped() {
        val saved = lastRoom ?: return
        hostIpText = saved.host
        joinedRoomLink = saved.encode()
        launchListenerWithPermissions(saved)
    }

    private fun onScanQrTapped() {
        if (hasPermission(Manifest.permission.CAMERA)) {
            launchQrScanner()
        } else {
            pendingAction = PendingAction.SCAN_QR
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    private fun launchQrScanner() {
        val options = ScanOptions().apply {
            setPrompt("Scan Synco host QR code")
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        qrScanLauncher.launch(options)
    }

    private fun onHostTapped() {
        val missing = missingPermissions(
            includeRecordAudio = true,
            includeHotspot = useEphemeralHotspot,
        )
        if (missing.isEmpty()) {
            launchMediaProjectionConsent()
        } else {
            pendingAction = PendingAction.HOST
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun onStopHostTapped() {
        val intent = Intent(this, HostAudioService::class.java).apply {
            action = HostAudioService.ACTION_STOP
        }
        runCatching { startService(intent) }
        nsdDiscovery.unregisterHost()
        roomLink = null
    }

    private fun onStopListenerTapped() {
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_STOP
        }
        runCatching { startService(intent) }
        joinedRoomLink = null
    }

    private fun onJoinTapped() {
        val target = resolveTargetRoomLink()
        if (target == null) {
            Toast.makeText(this, "Enter a host IP or valid synco:// link", Toast.LENGTH_SHORT).show()
            return
        }
        joinedRoomLink = target.encode()
        saveLastRoom(target)
        launchListenerWithPermissions(target)
    }

    private fun launchListenerWithPermissions(target: RoomLink) {
        val missing = missingPermissions(includeRecordAudio = false, includeHotspot = false)
        if (missing.isEmpty()) {
            startListenerService(target)
        } else {
            pendingListenerTarget = target
            pendingAction = PendingAction.LISTENER
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun resolveTargetRoomLink(): RoomLink? {
        val trimmed = hostIpText.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith(RoomLink.SCHEME, ignoreCase = true)) {
            RoomLink.parse(trimmed)?.takeIf { it.host.isNotBlank() }
        } else {
            RoomLink(host = trimmed, port = WireProtocol.CONTROL_PORT)
        }
    }

    private fun launchMediaProjectionConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        mediaProjectionLauncher.launch(captureIntent)
    }

    private fun startListenerService(explicitTarget: RoomLink? = null) {
        val target = explicitTarget ?: resolveTargetRoomLink()
        if (target == null || target.host.isBlank()) {
            Toast.makeText(this, "Enter a host IP or valid synco:// link", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_START
            putExtra(ListenerAudioService.EXTRA_HOST_IP, target.host)
            putExtra(ListenerAudioService.EXTRA_OFFSET_MS, currentEarbudOffsetMs)
            putExtra(ListenerAudioService.EXTRA_CLIENT_NAME, profileName)
            putExtra(ListenerAudioService.EXTRA_CLIENT_AVATAR_ID, profileAvatarId)
            putExtra(ListenerAudioService.EXTRA_EXCLUSIVE_AUDIO, exclusiveAudio)
            putExtra(ListenerAudioService.EXTRA_PAUSE_ON_DISCONNECT, pauseOnDisconnect)
            if (target.hasEphemeralHotspot) {
                putExtra(ListenerAudioService.EXTRA_HOTSPOT_SSID, target.ssid)
                putExtra(ListenerAudioService.EXTRA_HOTSPOT_PASSPHRASE, target.passphrase)
                putExtra(ListenerAudioService.EXTRA_HOTSPOT_SECURITY, target.security)
            }
        }
        startForegroundService(intent)
    }

    private fun saveLastRoom(room: RoomLink) {
        lastRoom = room
        prefs.saveLastRoom(room)
    }

    private fun loadProfile() {
        val profile = prefs.loadProfile()
        profileName = profile.name
        profileAvatarId = profile.avatarId
    }

    private fun saveProfile(name: String, avatarId: Int) {
        val saved = prefs.saveProfile(name, avatarId)
        profileName = saved.name
        profileAvatarId = saved.avatarId
        if (sessionState.isHosting) {
            roomLink = buildRoomLink(currentRoomName(), ephemeralHotspotState)
        }
    }

    private fun loadAudioSettings() {
        val settings = prefs.loadAudioSettings()
        exclusiveAudio = settings.exclusiveAudio
        pauseOnDisconnect = settings.pauseOnDisconnect
    }

    private fun saveAudioSettings() {
        prefs.saveAudioSettings(exclusiveAudio, pauseOnDisconnect)
    }

    private fun onExclusiveAudioChanged(enabled: Boolean) {
        exclusiveAudio = enabled
        saveAudioSettings()
        pushAudioSettingsToService()
    }

    private fun onPauseOnDisconnectChanged(enabled: Boolean) {
        pauseOnDisconnect = enabled
        saveAudioSettings()
        pushAudioSettingsToService()
    }

    private fun pushAudioSettingsToService() {
        if (!sessionState.isListenerActive) return
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_UPDATE_AUDIO_SETTINGS
            putExtra(ListenerAudioService.EXTRA_EXCLUSIVE_AUDIO, exclusiveAudio)
            putExtra(ListenerAudioService.EXTRA_PAUSE_ON_DISCONNECT, pauseOnDisconnect)
        }
        runCatching { startService(intent) }
    }

    private fun onResumeAudioTapped() {
        if (!sessionState.isListenerActive) return
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_RESUME_AUDIO
        }
        runCatching { startService(intent) }
    }

    private fun onSetDjTapped(targetClientId: String) {
        if (!sessionState.isHosting) return
        val intent = Intent(this, HostAudioService::class.java).apply {
            action = HostAudioService.ACTION_SET_DJ
            putExtra(HostAudioService.EXTRA_TARGET_CLIENT_ID, targetClientId)
        }
        runCatching { startService(intent) }
    }

    private fun onKickMemberTapped(targetClientId: String) {
        if (!sessionState.isHosting) return
        val intent = Intent(this, HostAudioService::class.java).apply {
            action = HostAudioService.ACTION_KICK_CLIENT
            putExtra(HostAudioService.EXTRA_TARGET_CLIENT_ID, targetClientId)
        }
        runCatching { startService(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == ListenerAudioService.ACTION_ACCEPT_DJ_INVITE) {
            intent.action = null
            if (sessionState.isListenerActive || ListenerAudioService.state.value.isListenerActive) {
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    launchDjMediaProjectionConsent()
                } else {
                    pendingAction = PendingAction.DJ_CAPTURE
                    permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                }
            }
        }
    }

    private fun onAcceptDjTapped() {
        if (!sessionState.isListenerActive) return
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            launchDjMediaProjectionConsent()
        } else {
            pendingAction = PendingAction.DJ_CAPTURE
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun onDeclineDjTapped() {
        djInviteDismissed = true
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_DECLINE_DJ_INVITE
        }
        runCatching { startService(intent) }
    }

    private fun onStopDjSharingTapped() {
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_STOP_DJ_CAPTURE
        }
        runCatching { startService(intent) }
    }

    private fun launchDjMediaProjectionConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        djMediaProjectionLauncher.launch(captureIntent)
    }

    private fun currentRoomName(): String =
        profileName.trim().ifBlank { "Synco Room" }

    private fun onEarbudOffsetChanged(offsetMs: Int) {
        val clamped = ControlMessage.clampEarbudOffsetMs(offsetMs)
        currentEarbudOffsetMs = clamped
        if (!sessionState.isListenerActive) return
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_SET_EARBUD_OFFSET
            putExtra(ListenerAudioService.EXTRA_OFFSET_MS, clamped)
        }
        runCatching { startService(intent) }
    }

    private fun buildRoomLink(roomName: String, hotspotState: EphemeralHotspotState): String? =
        if (useEphemeralHotspot && hotspotState is EphemeralHotspotState.Active) {
            runCatching {
                RoomLink(
                    host = hotspotState.hostIp,
                    port = WireProtocol.CONTROL_PORT,
                    name = roomName,
                    ssid = hotspotState.ssid,
                    passphrase = hotspotState.passphrase,
                    security = hotspotState.security,
                ).encode()
            }.getOrNull()
        } else {
            findLocalIpv4Address()?.let {
                runCatching {
                    RoomLink(host = it, port = WireProtocol.CONTROL_PORT, name = roomName).encode()
                }.getOrNull()
            }
        }

    private fun findLocalIpv4Address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()
            ?.toList()
            ?.asSequence()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.toList().asSequence() }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun missingPermissions(
        includeRecordAudio: Boolean,
        includeHotspot: Boolean,
    ): List<String> {
        val missing = mutableListOf<String>()
        if (includeRecordAudio && !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (includeHotspot) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (!hasPermission(Manifest.permission.NEARBY_WIFI_DEVICES)) {
                    missing.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                }
            } else if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return missing
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun buildEngineStatus(): String = when {
        !NativeAudioBridge.isAvailable() -> "awaiting NDK build"
        NativeAudioBridge.nativeIsUsingOpus() -> "Oboe + Opus"
        else -> "Oboe loaded (Opus unavailable)"
    }

    private fun checkForAppUpdate() {
        lifecycleScope.launch {
            val update = withContext(Dispatchers.IO) {
                AppUpdater.checkForUpdate()
            } ?: return@launch
            availableUpdate = update
            updateError = null
            AppUpdater.postUpdateNotification(applicationContext, update)
        }
    }

    private fun startAppUpdate(update: AppUpdater.UpdateInfo) {
        if (!AppUpdater.canRequestPackageInstalls(this)) {
            updateError = "Allow 'Install unknown apps' for Synco, then tap Update again."
            AppUpdater.openInstallUnknownAppsSettings(this)
            return
        }

        updateDownloading = true
        updateProgress = 0
        updateError = null

        lifecycleScope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    AppUpdater.downloadApk(applicationContext, update) { percent ->
                        runOnUiThread { updateProgress = percent }
                    }
                }
                updateDownloading = false
                AppUpdater.launchInstaller(applicationContext, apkFile)
            } catch (e: Exception) {
                updateDownloading = false
                updateError = e.message ?: "Failed to download update."
            }
        }
    }

    companion object {
        private const val DISCOVERY_REFRESH_MS = 15_000L
        private const val STALE_ROOM_TTL_MS = 35_000L
        private const val MIN_DISCOVERY_RESTART_GAP_MS = 2_000L
    }
}
