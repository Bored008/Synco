package com.synco.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.synco.MainActivity
import com.synco.SyncoApp

internal const val LISTENER_NOTIFICATION_ID = 1002
internal const val DJ_INVITE_NOTIFICATION_ID = 1003

internal fun buildListenerNotification(
    context: Context,
    text: String,
    sharingDj: Boolean,
): Notification {
    val openIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val openPending = PendingIntent.getActivity(
        context,
        10,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val leaveIntent = Intent(context, ListenerAudioService::class.java).apply {
        action = ListenerAudioService.ACTION_STOP
    }
    val leavePending = PendingIntent.getService(
        context,
        11,
        leaveIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val builder = NotificationCompat.Builder(context, SyncoApp.CHANNEL_AUDIO_SYNC)
        .setContentTitle("Synco Listener")
        .setContentText(text)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentIntent(openPending)
        .setOngoing(true)
        .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Leave Room", leavePending)
    if (sharingDj) {
        val stopShareIntent = Intent(context, ListenerAudioService::class.java).apply {
            action = ListenerAudioService.ACTION_STOP_DJ_CAPTURE
        }
        val stopSharePending = PendingIntent.getService(
            context,
            12,
            stopShareIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        builder.addAction(android.R.drawable.ic_media_pause, "Stop Sharing", stopSharePending)
    }
    return builder.build()
}

internal fun showDjInviteNotification(context: Context, hostName: String) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val acceptIntent = Intent(context, MainActivity::class.java).apply {
        action = ListenerAudioService.ACTION_ACCEPT_DJ_INVITE
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
    }
    val acceptPending = PendingIntent.getActivity(
        context,
        20,
        acceptIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val rejectIntent = Intent(context, ListenerAudioService::class.java).apply {
        action = ListenerAudioService.ACTION_DECLINE_DJ_INVITE
    }
    val rejectPending = PendingIntent.getService(
        context,
        21,
        rejectIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val caller = hostName.ifBlank { "Host" }
    val notification = NotificationCompat.Builder(context, SyncoApp.CHANNEL_DJ_INVITE)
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
    runCatching { manager.notify(DJ_INVITE_NOTIFICATION_ID, notification) }
}

internal fun cancelDjInviteNotification(context: Context) {
    runCatching {
        context.getSystemService(NotificationManager::class.java)?.cancel(DJ_INVITE_NOTIFICATION_ID)
    }
}
