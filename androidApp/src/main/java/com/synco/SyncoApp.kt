package com.synco

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class SyncoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_AUDIO_SYNC,
                "Audio Sync Session",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    companion object {
        const val CHANNEL_AUDIO_SYNC = "synco_audio_sync"
    }
}
