package com.btsoftware.bios.core.sensors

import android.content.ComponentName
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.btsoftware.bios.BtBiosApplication

/** Notification sensor with explicit bound-state tracking and bounded recovery. */
class NotificationMonitorService : NotificationListenerService() {
    companion object {
        private const val MAX_RECOVERY_ATTEMPTS = 3

        @Volatile private var active: NotificationMonitorService? = null
        fun recoverActive() {
            active?.recoverBinding()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recoveryAttempts = 0
    private val rebind = Runnable {
        if (!bound) {
            val component = ComponentName(this, NotificationMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= 24) runCatching { requestRebind(component) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        active = this
    }

    override fun onDestroy() {
        handler.removeCallbacks(rebind)
        if (active === this) active = null
        super.onDestroy()
    }

    @Volatile
    var bound: Boolean = false
        private set

    private val app: BtBiosApplication get() = application as BtBiosApplication

    override fun onListenerConnected() {
        super.onListenerConnected()
        recoveryAttempts = 0
        handler.removeCallbacks(rebind)
        bound = true
        app.container.executeWhenReady { onListenerBound() }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        bound = false
        app.container.executeWhenReady { onListenerDisconnected() }
        // Android permits requestRebind(), not another unbind, after disconnect.
        scheduleRecovery()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        val event = SensorEventFactory.fromNotification(sbn) ?: return
        if (!app.container.sources.isEnabled(app.container.sources.load(), sbn.packageName)) return
        // The callback may arrive before Application database initialization has
        // finished. Queue the wait in the container rather than touching Room here.
        app.container.submitEvent(event)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        // Removals are not financial evidence and are intentionally not ingested.
    }

    private fun scheduleRecovery() {
        if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            app.container.executeWhenReady { onListenerRecoveryRequested() }
            return
        }
        recoveryAttempts++
        handler.removeCallbacks(rebind)
        // Exponential backoff with a cap; never a tight unbind/rebind loop.
        handler.postDelayed(rebind, (1_000L shl (recoveryAttempts - 1)).coerceAtMost(8_000L))
    }

    /** User-requested recovery resets the bounded backoff budget. */
    fun recoverBinding() {
        recoveryAttempts = 0
        handler.removeCallbacks(rebind)
        val component = ComponentName(this, NotificationMonitorService::class.java)
        if (bound && Build.VERSION.SDK_INT >= 24) {
            val unbindRequested = runCatching { requestUnbind(component) }
            if (unbindRequested.isSuccess) bound = false
        }
        scheduleRecovery()
    }
}
