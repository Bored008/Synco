package com.synco

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.synco.audio.NativeAudioBridge
import com.synco.service.HostAudioService
import com.synco.service.ListenerAudioService
import com.synco.ui.SyncoScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface {
                    SyncoScreen(
                        platformLabel = "Android",
                        engineStatus = if (NativeAudioBridge.isAvailable()) "Oboe loaded" else "awaiting NDK build",
                        onStartHost = {
                            startForegroundService(Intent(this, HostAudioService::class.java))
                        },
                        onStartListener = {
                            startForegroundService(Intent(this, ListenerAudioService::class.java))
                        }
                    )
                }
            }
        }
    }
}
