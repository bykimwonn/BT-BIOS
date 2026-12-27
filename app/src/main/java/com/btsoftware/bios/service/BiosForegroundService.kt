package com.btsoftware.bios.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.btsoftware.bios.BtBiosApplication
import com.btsoftware.bios.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** User-visible specialUse FGS; it is never used to bypass background limits. */
class BiosForegroundService : Service() {
    override fun onCreate() {
        super.onCreate()
        val container = (application as BtBiosApplication).container
        runCatching { container.notifications.ensureChannels() }
            .onFailure { Log.w(TAG, "Could not create notification channels", it) }
        val notification = androidx.core.app.NotificationCompat.Builder(this, NotificationHelper.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("BT BIOS intelligence service")
            .setContentText("Local event processing and reminders are active")
            .setOngoing(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.STATUS_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                // The specialUse type did not exist before Android 14.
                startForeground(NotificationHelper.STATUS_ID, notification)
            }
        } catch (error: Throwable) {
            // A denied notification permission or an Android/OEM start restriction
            // must not become an uncaught service-creation crash.
            Log.w(TAG, "Foreground service could not start", error)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        val container = (application as BtBiosApplication).container
        container.scope.launch {
            try {
                container.withDatabase { it.healthHeartbeatDao().latest() }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "Could not write service health", error)
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object { const val TAG = "BtBiosForeground" }
}
