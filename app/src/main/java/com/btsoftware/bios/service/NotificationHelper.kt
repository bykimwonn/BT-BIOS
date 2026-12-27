package com.btsoftware.bios.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.btsoftware.bios.MainActivity
import com.btsoftware.bios.R
import com.btsoftware.bios.core.data.CommitmentEntity
import java.util.concurrent.atomic.AtomicInteger

class NotificationHelper(private val context: Context) {
    companion object {
        const val CHANNEL_STATUS = "btbios_status"
        const val CHANNEL_REMINDERS = "btbios_reminders"
        const val CHANNEL_HUD = "btbios_hud"
        const val STATUS_ID = 7001
        private val HUD_ID = AtomicInteger(7100)
    }

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "BT BIOS status", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, "Commitment reminders", NotificationManager.IMPORTANCE_HIGH)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_HUD, "BT BIOS nudges", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun showStatus(message: String) {
        val notification = baseBuilder(CHANNEL_STATUS, "BT BIOS is running", message)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        notify(STATUS_ID, notification)
    }

    fun showReminder(item: CommitmentEntity): Boolean {
        val builder = baseBuilder(CHANNEL_REMINDERS, "BT BIOS reminder", item.what.take(500))
            .setContentText((item.who + " · due " + item.dueAtUtcMillis).take(200))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
        listOf(
            Triple(NotificationActionReceiver.ACTION_DONE, "Done", android.R.drawable.ic_menu_send),
            Triple(NotificationActionReceiver.ACTION_SNOOZE, "Snooze 30m", android.R.drawable.ic_menu_revert),
            Triple(NotificationActionReceiver.ACTION_SKIP, "Skip", android.R.drawable.ic_menu_close_clear_cancel),
        ).forEachIndexed { index, (action, label, icon) ->
            val intent = android.content.Intent(context, NotificationActionReceiver::class.java)
                .setAction(action)
                .putExtra(NotificationActionReceiver.EXTRA_COMMITMENT_ID, item.commitmentId)
            val pending = PendingIntent.getBroadcast(
                context,
                item.commitmentId.hashCode() * 4 + index,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(icon, label, pending)
        }
        return notify(item.commitmentId.hashCode(), builder.build())
    }

    fun showHud(title: String, message: String): Boolean {
        val notification = baseBuilder(CHANNEL_HUD, title.take(100), message.take(500))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        return notify(HUD_ID.getAndIncrement(), notification)
    }

    private fun baseBuilder(channel: String, title: String, text: String): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            context,
            0,
            android.content.Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setWhen(System.currentTimeMillis())
    }

    private fun notify(id: Int, notification: android.app.Notification): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return@runCatching false
            val channel = notification.channelId
            if (channel != null) {
                val channelInfo = context.getSystemService(NotificationManager::class.java)
                    .getNotificationChannel(channel)
                if (channelInfo?.importance == NotificationManager.IMPORTANCE_NONE) return@runCatching false
            }
            manager.notify(id, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelReminder(commitmentId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(commitmentId.hashCode()) }
    }
}
