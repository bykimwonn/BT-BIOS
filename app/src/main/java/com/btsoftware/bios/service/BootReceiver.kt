package com.btsoftware.bios.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        app.container.scope.launch {
            try {
                app.container.execution.onRecovery()
            } finally {
                pending.finish()
            }
        }
    }
}
