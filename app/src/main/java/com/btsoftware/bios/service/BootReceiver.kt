package com.btsoftware.bios.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        app.container.scope.launch {
            try {
                app.container.withExecution { onRecovery() }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "Boot recovery could not run", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { const val TAG = "BtBiosBoot" }
}
