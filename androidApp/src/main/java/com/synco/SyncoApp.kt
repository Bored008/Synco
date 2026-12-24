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
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DJ_INVITE,
                "DJ Invites",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when the host invites you to share audio as DJ"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATES,
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    companion object {
        const val CHANNEL_AUDIO_SYNC = "synco_audio_sync"
        const val CHANNEL_DJ_INVITE = "synco_dj_invite"
        const val CHANNEL_UPDATES = "synco_updates"
    }
}
