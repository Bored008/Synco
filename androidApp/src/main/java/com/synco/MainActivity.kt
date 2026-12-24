package com.synco

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    private companion object {
        const val PREFS_NAME = "synco_prefs"
        const val KEY_LAST_HOST = "last_room_host"
        const val KEY_LAST_NAME = "last_room_name"
        const val KEY_LAST_SSID = "last_room_ssid"
        const val KEY_LAST_PASSPHRASE = "last_room_passphrase"
        const val KEY_LAST_SECURITY = "last_room_security"
        const val KEY_PROFILE_NAME = "profile_name"
        const val KEY_PROFILE_AVATAR_ID = "profile_avatar_id"
        const val KEY_EXCLUSIVE_AUDIO = "exclusive_audio"
        const val KEY_PAUSE_ON_DISCONNECT = "pause_on_disconnect"
    }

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
    private var availableUpdate by mutableStateOf<AppUpdater.UpdateInfo?>(null)
    private var updateDownloading by mutableStateOf(false)
    private var updateProgress by mutableIntStateOf(0)
    private var updateError by mutableStateOf<String?>(null)

    private lateinit var nsdDiscovery: NsdDiscovery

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
        lastRoom = loadLastRoom()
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
                        val dialogContainer = Color(0xFFFCFBF7)
                        val dialogInk = Color(0xFF1B1F27)
                        val dialogAccent = Color(0xFF2D55D6)
                        val versionLabel = update.version.ifBlank { update.shortSha }

                        AlertDialog(
                            onDismissRequest = {
                                if (!updateDownloading) {
                                    availableUpdate = null
                                    updateError = null
                                }
                            },
                            containerColor = dialogContainer,
                            titleContentColor = dialogInk,
                            textContentColor = dialogInk,
                            shape = RoundedCornerShape(20.dp),
                            title = {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Update available · $versionLabel",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dialogInk,
                                    )
                                    Surface(
                                        color = dialogInk.copy(alpha = 0.08f),
                                        shape = RoundedCornerShape(6.dp),
                                    ) {
                                        Text(
                                            text = update.formattedSizeMb,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = dialogInk.copy(alpha = 0.78f),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            },
                            text = {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 360.dp)
                                            .verticalScroll(rememberScrollState()),
                                    ) {
                                        Text(
                                            text = "What's new",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = dialogAccent,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = update.releaseNotes.ifBlank {
                                                "Bug fixes and performance improvements."
                                            },
                                            fontSize = 13.sp,
                                            lineHeight = 19.sp,
                                            color = dialogInk,
                                        )
                                        if (update.previousReleases.isNotEmpty()) {
                                            Spacer(modifier = Modifier.height(14.dp))
                                            HorizontalDivider(
                                                thickness = 1.dp,
                                                color = dialogInk.copy(alpha = 0.14f),
                                            )
                                            Spacer(modifier = Modifier.height(10.dp))
                                            Text(
                                                text = "Previous versions",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = dialogInk.copy(alpha = 0.6f),
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            update.previousReleases.forEachIndexed { index, entry ->
                                                if (index > 0) {
                                                    HorizontalDivider(
                                                        thickness = 1.dp,
                                                        color = dialogInk.copy(alpha = 0.12f),
                                                        modifier = Modifier.padding(vertical = 8.dp),
                                                    )
                                                }
                                                Text(
                                                    text = entry.version,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = dialogInk,
                                                )
                                                if (entry.notes.isNotBlank()) {
                                                    Text(
                                                        text = entry.notes,
                                                        fontSize = 12.sp,
                                                        lineHeight = 17.sp,
                                                        color = dialogInk.copy(alpha = 0.78f),
                                                        modifier = Modifier.padding(top = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (updateDownloading) {
                                        LinearProgressIndicator(
                                            progress = { updateProgress / 100f },
                                            color = dialogAccent,
                                            trackColor = dialogInk.copy(alpha = 0.12f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 12.dp),
                                        )
                                        Text(
                                            text = "Downloading... $updateProgress%",
                                            fontSize = 12.sp,
                                            color = dialogInk.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(top = 6.dp),
                                        )
                                    }
                                    updateError?.let { message ->
                                        Text(
                                            text = message,
                                            color = MaterialTheme.colorScheme.error,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(top = 8.dp),
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    enabled = !updateDownloading,
                                    onClick = { startAppUpdate(update) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = dialogAccent,
                                        contentColor = Color.White,
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(if (updateDownloading) "Downloading..." else "Update")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    enabled = !updateDownloading,
                                    onClick = {
                                        availableUpdate = null
                                        updateError = null
                                    },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = dialogInk.copy(alpha = 0.75f),
                                    ),
                                ) {
                                    Text("Later")
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        nsdDiscovery.startDiscovery(
            onRoomFound = { room ->
                runOnUiThread {
                    discoveredRoomsMap = discoveredRoomsMap + (room.serviceName to room)
                }
            },
            onRoomLost = { serviceName ->
                runOnUiThread {
                    discoveredRoomsMap = discoveredRoomsMap - serviceName
                }
            },
        )
    }

    override fun onStop() {
        nsdDiscovery.stopDiscovery()
        super.onStop()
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
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_HOST, room.host)
            .putString(KEY_LAST_NAME, room.name)
            .putString(KEY_LAST_SSID, room.ssid)
            .putString(KEY_LAST_PASSPHRASE, room.passphrase)
            .putString(KEY_LAST_SECURITY, room.security)
            .apply()
    }

    private fun loadLastRoom(): RoomLink? {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() } ?: return null
        return RoomLink(
            host = host,
            port = WireProtocol.CONTROL_PORT,
            name = prefs.getString(KEY_LAST_NAME, "").orEmpty(),
            ssid = prefs.getString(KEY_LAST_SSID, "").orEmpty(),
            passphrase = prefs.getString(KEY_LAST_PASSPHRASE, "").orEmpty(),
            security = prefs.getString(KEY_LAST_SECURITY, "").orEmpty(),
        )
    }

    private fun loadProfile() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        profileName = prefs.getString(KEY_PROFILE_NAME, "Synco User")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Synco User"
        profileAvatarId = prefs.getInt(KEY_PROFILE_AVATAR_ID, 0)
    }

    private fun saveProfile(name: String, avatarId: Int) {
        val cleaned = name.trim().ifBlank { "Synco User" }
        profileName = cleaned
        profileAvatarId = avatarId
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILE_NAME, cleaned)
            .putInt(KEY_PROFILE_AVATAR_ID, avatarId)
            .apply()
        if (sessionState.isHosting) {
            roomLink = buildRoomLink(currentRoomName(), ephemeralHotspotState)
        }
    }

    private fun loadAudioSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        exclusiveAudio = prefs.getBoolean(KEY_EXCLUSIVE_AUDIO, true)
        pauseOnDisconnect = prefs.getBoolean(KEY_PAUSE_ON_DISCONNECT, true)
    }

    private fun saveAudioSettings() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_EXCLUSIVE_AUDIO, exclusiveAudio)
            .putBoolean(KEY_PAUSE_ON_DISCONNECT, pauseOnDisconnect)
            .apply()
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
}
