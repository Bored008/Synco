package com.synco

import android.Manifest
import android.app.Activity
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.synco.audio.NativeAudioBridge
import com.synco.network.NsdDiscovery
import com.synco.protocol.ControlMessage
import com.synco.protocol.RoomLink
import com.synco.protocol.SessionState
import com.synco.protocol.WireProtocol
import com.synco.service.HostAudioService
import com.synco.service.ListenerAudioService
import com.synco.ui.SyncoScreen
import com.synco.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    private enum class PendingAction {
        NONE,
        HOST,
        LISTENER,
    }

    private var pendingAction = PendingAction.NONE
    private var currentEarbudOffsetMs = 0
    private var hostIpText by mutableStateOf("")
    private var sessionState by mutableStateOf<SessionState>(SessionState.Idle)
    private var roomLink by mutableStateOf<String?>(null)
    private var discoveredRoomsMap by mutableStateOf<Map<String, NsdDiscovery.DiscoveredRoom>>(emptyMap())
    private var availableUpdate by mutableStateOf<AppUpdater.UpdateInfo?>(null)
    private var updateDownloading by mutableStateOf(false)
    private var updateProgress by mutableIntStateOf(0)
    private var updateError by mutableStateOf<String?>(null)

    private lateinit var nsdDiscovery: NsdDiscovery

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
            PendingAction.LISTENER -> startListenerService()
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
            }
            startForegroundService(intent)

            val roomName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Synco Room"
            nsdDiscovery.registerHost(
                roomName = roomName,
                port = WireProtocol.CONTROL_PORT,
                onRegistered = { _ -> },
                onError = { _ -> },
            )
            roomLink = buildRoomLink(roomName)
        } else {
            Toast.makeText(
                this,
                "Audio capture permission cancelled",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nsdDiscovery = NsdDiscovery(applicationContext)
        checkForAppUpdate()
        lifecycleScope.launch {
            combine(HostAudioService.state, ListenerAudioService.state) { host, listener ->
                when {
                    host !is SessionState.Idle -> host
                    listener !is SessionState.Idle -> listener
                    else -> SessionState.Idle
                }
            }.collect { combined ->
                sessionState = combined
                if (combined.isHosting && roomLink == null) {
                    val roomName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Synco Room"
                    roomLink = buildRoomLink(roomName)
                } else if (!combined.isHosting && roomLink != null) {
                    roomLink = null
                }
            }
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        OutlinedTextField(
                            value = hostIpText,
                            onValueChange = { hostIpText = it },
                            label = { Text("Host IP or synco:// link") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                        SyncoScreen(
                            platformLabel = "Android",
                            engineStatus = buildEngineStatus(),
                            onStartHost = { onHostTapped() },
                            onStartListener = { onJoinTapped() },
                            onEarbudOffsetChange = { offsetMs -> onEarbudOffsetChanged(offsetMs) },
                            sessionState = sessionState,
                            roomLink = roomLink,
                            discoveredRooms = discoveredRoomsMap.keys.sorted(),
                            onSelectRoom = { roomName -> onRoomSelected(roomName) },
                            onStopHost = { onStopHostTapped() },
                            onStopListener = { onStopListenerTapped() },
                        )
                    }

                    availableUpdate?.let { update ->
                        AlertDialog(
                            onDismissRequest = {
                                if (!updateDownloading) {
                                    availableUpdate = null
                                    updateError = null
                                }
                            },
                            title = { Text("Update available") },
                            text = {
                                Column {
                                    Text("New Synco build ${update.shortSha} (${update.formattedSizeMb}) is ready.")
                                    if (updateDownloading) {
                                        LinearProgressIndicator(
                                            progress = { updateProgress / 100f },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 12.dp),
                                        )
                                        Text(
                                            text = "Downloading... $updateProgress%",
                                            modifier = Modifier.padding(top = 6.dp),
                                        )
                                    }
                                    updateError?.let { message ->
                                        Text(
                                            text = message,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(top = 8.dp),
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    enabled = !updateDownloading,
                                    onClick = { startAppUpdate(update) },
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
        hostIpText = room.hostIp
    }

    private fun onHostTapped() {
        val missing = missingPermissions(includeRecordAudio = true)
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
    }

    private fun onJoinTapped() {
        if (resolveTargetHost() == null) {
            Toast.makeText(this, "Enter a host IP or valid synco:// link", Toast.LENGTH_SHORT).show()
            return
        }
        val missing = missingPermissions(includeRecordAudio = false)
        if (missing.isEmpty()) {
            startListenerService()
        } else {
            pendingAction = PendingAction.LISTENER
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun resolveTargetHost(): String? {
        val trimmed = hostIpText.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith(RoomLink.SCHEME, ignoreCase = true)) {
            RoomLink.parse(trimmed)?.host
        } else {
            trimmed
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

    private fun startListenerService() {
        val targetHost = resolveTargetHost()
        if (targetHost == null) {
            Toast.makeText(this, "Enter a host IP or valid synco:// link", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_START
            putExtra(ListenerAudioService.EXTRA_HOST_IP, targetHost)
            putExtra(ListenerAudioService.EXTRA_OFFSET_MS, currentEarbudOffsetMs)
        }
        startForegroundService(intent)
    }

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

    private fun buildRoomLink(roomName: String): String? =
        findLocalIpv4Address()?.let {
            runCatching {
                RoomLink(host = it, port = WireProtocol.CONTROL_PORT, name = roomName).encode()
            }.getOrNull()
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

    private fun missingPermissions(includeRecordAudio: Boolean): List<String> {
        val missing = mutableListOf<String>()
        if (includeRecordAudio && !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            missing.add(Manifest.permission.RECORD_AUDIO)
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
