package com.btsoftware.bios.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.launch

/** User-visible specialUse FGS; it is never used to bypass background limits. */
class BiosForegroundService : Service() {
    override fun onCreate() {
        super.onCreate()
        val helper = (application as BtBiosApplication).container.notifications
        helper.ensureChannels()
        val notification = androidx.core.app.NotificationCompat.Builder(this, NotificationHelper.CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle("BT BIOS intelligence service")
            .setContentText("Local event processing and reminders are active")
            .setOngoing(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.STATUS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NotificationHelper.STATUS_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        (application as BtBiosApplication).container.scope.launch {
            runCatching { (application as BtBiosApplication).container.db.healthHeartbeatDao().latest() }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
