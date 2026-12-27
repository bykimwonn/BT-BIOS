package com.btsoftware.bios.core.sensors

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.os.Build
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import java.util.UUID

/** Fixed-allowlist notification normalisation; no intent/remote-view export. */
object SensorEventFactory {
    private val allowedExtras = setOf(
        Notification.EXTRA_TITLE,
        Notification.EXTRA_TITLE_BIG,
        Notification.EXTRA_TEXT,
        Notification.EXTRA_BIG_TEXT,
        Notification.EXTRA_SUB_TEXT,
        Notification.EXTRA_INFO_TEXT,
        Notification.EXTRA_SUMMARY_TEXT,
        Notification.EXTRA_PEOPLE,
    )

    fun fromNotification(sbn: StatusBarNotification): RawSensorEvent? {
        return try {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: return null
        val values = allowedExtras.mapNotNull { key ->
            val value = when (key) {
                Notification.EXTRA_PEOPLE -> extras.getStringArray(key)?.firstOrNull()
                else -> extras.get(key)?.toString()
            } ?: return@mapNotNull null
            key to value.take(2_048)
        }.toMap()
        val title = (values[Notification.EXTRA_TITLE] ?: values[Notification.EXTRA_TITLE_BIG])?.take(500)
        val body = (values[Notification.EXTRA_BIG_TEXT] ?: values[Notification.EXTRA_TEXT]
            ?: values[Notification.EXTRA_SUMMARY_TEXT])?.take(4_096)
        if (title == null && body == null) return null
        val packageName = sbn.packageName
        val sender = values[Notification.EXTRA_PEOPLE]?.take(512)
        val notificationKey = if (Build.VERSION.SDK_INT >= 29) sbn.key else sbn.postTime.toString()
        val idempotency = "notif:$packageName:$notificationKey:${sbn.id}"
        return RawSensorEvent(
            eventId = UUID.randomUUID().toString(),
            idempotencyKey = idempotency,
            sourceType = SourceType.NOTIFICATION,
            sourcePackage = packageName,
            senderKey = sender,
            senderDisplay = sender,
            title = title,
            body = body,
            eventTimeUtcMillis = sbn.postTime,
            rawExtras = values,
        )
        } catch (_: Exception) {
            // Some OEM notifications contain unexpected Bundle value types.
            // Ignore that notification rather than crashing the listener.
            null
        }
    }

    fun manual(
        sourcePackage: String?,
        sender: String?,
        title: String?,
        body: String?,
        sourceType: SourceType = SourceType.MANUAL,
    ): RawSensorEvent = RawSensorEvent(
        idempotencyKey = "manual:${UUID.randomUUID()}",
        sourceType = sourceType,
        sourcePackage = sourcePackage,
        senderKey = sender,
        senderDisplay = sender,
        title = title,
        body = body,
    )
}
