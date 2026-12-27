package com.btsoftware.bios.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ExecutionScheduler.ACTION_ALARM) return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        app.container.scope.launch {
            try {
                app.container.withExecution { handleAlarm() }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "Scheduled reminder could not run", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { const val TAG = "BtBiosAlarm" }
}
