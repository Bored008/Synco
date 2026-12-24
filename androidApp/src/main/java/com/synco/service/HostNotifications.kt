package com.synco.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.synco.MainActivity
import com.synco.SyncoApp

internal fun buildHostNotification(context: Context, text: String): Notification {
    val openIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val openPending = PendingIntent.getActivity(
        context,
        0,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val stopIntent = Intent(context, HostAudioService::class.java).apply {
        action = HostAudioService.ACTION_STOP
    }
    val stopPending = PendingIntent.getService(
        context,
        1,
        stopIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return NotificationCompat.Builder(context, SyncoApp.CHANNEL_AUDIO_SYNC)
        .setContentTitle("Synco Host")
        .setContentText(text)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentIntent(openPending)
        .setOngoing(true)
        .addAction(android.R.drawable.ic_menu_close_clear_cancel, "End Room", stopPending)
        .build()
}
