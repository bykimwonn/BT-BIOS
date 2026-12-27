package com.btsoftware.bios.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ExecutionScheduler.ACTION_ALARM) return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        app.container.scope.launch {
            try {
                app.container.execution.handleAlarm()
            } finally {
                pending.finish()
            }
        }
    }
}
