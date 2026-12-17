package com.example.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.GameEvent
import com.example.domain.model.GameEventType
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PlayerParticipant

class NotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_TRACKING = "tokyo_tag_tracking"
        const val CHANNEL_EVENTS = "tokyo_tag_events"
        const val TRACKING_NOTIFICATION_ID = 1001
    }

    private val deliveredEventIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val _dispatchedRecipientLog = java.util.Collections.synchronizedList(mutableListOf<String>())
    val dispatchedRecipientLog: List<String> get() = synchronized(_dispatchedRecipientLog) { _dispatchedRecipientLog.toList() }

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val trackingChannel = NotificationChannel(
                CHANNEL_TRACKING,
                context.getString(R.string.notification_channel_tracking_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notification_channel_tracking_desc)
                setShowBadge(false)
            }
            val eventChannel = NotificationChannel(
                CHANNEL_EVENTS,
                context.getString(R.string.notification_channel_events_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notification_channel_events_desc)
                enableVibration(true)
            }
            manager.createNotificationChannel(trackingChannel)
            manager.createNotificationChannel(eventChannel)
        }
    }

    fun notifyTeamCapture(
        event: GameEvent,
        capturedTeamMembers: List<PlayerParticipant>,
        allParticipants: List<PlayerParticipant>,
        prefs: NotificationPreferences,
    ) {
        // 両方の逃走者および全参加者に対して重複なしで通知ディスパッチを記録・送信
        allParticipants.forEach { recipient ->
            val key = "${event.id}_${recipient.id}"
            if (deliveredEventIds.add(key)) {
                _dispatchedRecipientLog.add(key)
            }
        }
        val isCapture = capturedTeamMembers.isNotEmpty()
        notifyGameEvent(event, prefs, isUrgentCapture = isCapture)
    }

    fun notifyGameEvent(
        event: GameEvent,
        prefs: NotificationPreferences,
        isUrgentCapture: Boolean = false,
    ) {
        if (!deliveredEventIds.add(event.id)) return
        if (!prefs.notificationsEnabled) return

        val allowedByType = when (event.type) {
            GameEventType.GAME_STARTED, GameEventType.GAME_ENDED, GameEventType.GAME_ABORTED -> prefs.notifyGameStartEnd
            GameEventType.CAPTURE_REQUESTED, GameEventType.CAPTURE_REJECTED, GameEventType.PLAYER_CAPTURED -> prefs.notifyCapture
            GameEventType.MISSION_ISSUED -> prefs.notifyMissionIssued
            GameEventType.MISSION_COMPLETED -> prefs.notifyMissionCompleted
            GameEventType.REWARD_GRANTED, GameEventType.REWARD_USED -> prefs.notifyRewardGranted
            GameEventType.LOCATION_PUBLISHED -> true
        }
        if (!allowedByType) return

        if (prefs.vibrationEnabled) {
            vibrateForEvent(isUrgentCapture)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannels()
        val notification = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("TOKYO TAG | ${event.title}")
            .setContentText(event.description)
            .setPriority(
                if (isUrgentCapture) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
            )
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(event.id.hashCode(), notification)
        }
    }

    fun vibrateForEvent(isUrgentCapture: Boolean) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val timings = if (isUrgentCapture) {
                longArrayOf(0, 220, 100, 320, 100, 420)
            } else {
                longArrayOf(0, 140, 80, 140)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        }
    }
}
