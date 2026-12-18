package com.captionstudio.speech.api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

internal object SpeechNotifications {
    const val CHANNEL_LIVE = "live_caption_session"
    const val CHANNEL_VIDEO = "video_caption_processing"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val live = NotificationChannel(
            CHANNEL_LIVE,
            "Live captions",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows while live captions are listening"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        val video = NotificationChannel(
            CHANNEL_VIDEO,
            "Video caption progress",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows while captions are being made for a video"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(live)
        manager.createNotificationChannel(video)
    }

    fun liveNotification(context: Context, status: String): Notification {
        ensureChannels(context)
        val stopIntent = Intent(context, LiveCaptionService::class.java)
            .setAction(LiveCaptionService.ACTION_STOP)
        val stopPending = PendingIntent.getService(
            context,
            REQUEST_STOP_LIVE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Live captions")
            .setContentText(status)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop", stopPending)
            .applyLaunchIntent(context)
            .build()
    }

    fun videoNotification(
        context: Context,
        title: String,
        status: String,
        progressPercent: Int?,
    ): Notification {
        ensureChannels(context)
        val cancelIntent = Intent(context, VideoCaptionService::class.java)
            .setAction(VideoCaptionService.ACTION_CANCEL)
        val cancelPending = PendingIntent.getService(
            context,
            REQUEST_CANCEL_VIDEO,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_VIDEO)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(status)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "Cancel", cancelPending)
            .applyLaunchIntent(context)
        if (progressPercent != null) {
            builder.setProgress(100, progressPercent.coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun NotificationCompat.Builder.applyLaunchIntent(context: Context): NotificationCompat.Builder {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launchIntent != null) {
            setContentIntent(
                PendingIntent.getActivity(
                    context,
                    REQUEST_OPEN_APP,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        return this
    }

    private const val REQUEST_OPEN_APP = 9100
    private const val REQUEST_STOP_LIVE = 9101
    private const val REQUEST_CANCEL_VIDEO = 9102
}
