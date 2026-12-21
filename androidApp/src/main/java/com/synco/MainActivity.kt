package com.synco

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.synco.audio.NativeAudioBridge
import com.synco.protocol.ControlMessage
import com.synco.service.HostAudioService
import com.synco.service.ListenerAudioService
import com.synco.ui.SyncoScreen

class MainActivity : ComponentActivity() {
    private enum class PendingAction {
        NONE,
        HOST,
        LISTENER,
    }

    private var pendingAction = PendingAction.NONE
    private var listenerActive = false
    private var currentEarbudOffsetMs = 0
    private var hostIpText by mutableStateOf("")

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
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = hostIpText,
                            onValueChange = { hostIpText = it },
                            label = { Text("Host IP Address (for Join Room)") },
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
                        )
                    }
                }
            }
        }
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

    private fun onJoinTapped() {
        val trimmedIp = hostIpText.trim()
        if (trimmedIp.isEmpty()) {
            Toast.makeText(this, "Enter the host IP address first", Toast.LENGTH_SHORT).show()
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

    private fun launchMediaProjectionConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun startListenerService() {
        val trimmedIp = hostIpText.trim()
        if (trimmedIp.isEmpty()) {
            Toast.makeText(this, "Enter the host IP address first", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_START
            putExtra(ListenerAudioService.EXTRA_HOST_IP, trimmedIp)
            putExtra(ListenerAudioService.EXTRA_OFFSET_MS, currentEarbudOffsetMs)
        }
        startForegroundService(intent)
        listenerActive = true
    }

    private fun onEarbudOffsetChanged(offsetMs: Int) {
        val clamped = ControlMessage.clampEarbudOffsetMs(offsetMs)
        currentEarbudOffsetMs = clamped
        if (!listenerActive) return
        val intent = Intent(this, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_SET_EARBUD_OFFSET
            putExtra(ListenerAudioService.EXTRA_OFFSET_MS, clamped)
        }
        runCatching { startService(intent) }
    }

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
}
