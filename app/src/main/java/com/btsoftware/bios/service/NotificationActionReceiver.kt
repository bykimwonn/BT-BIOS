package com.btsoftware.bios.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explicit, non-exported commitment actions from a notification. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_COMMITMENT_ID) ?: return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        app.container.scope.launch {
            try {
                val changed = app.container.withExecution {
                    when (intent.action) {
                        ACTION_DONE -> completeCommitment(id)
                        ACTION_SKIP -> skipCommitment(id)
                        ACTION_SNOOZE -> snoozeCommitment(
                            id,
                            System.currentTimeMillis() + 30 * 60_000L,
                        )
                        else -> return@withExecution false
                    }
                }
                if (changed) app.container.notifications.cancelReminder(id)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "Notification action could not run", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_DONE = "com.btsoftware.bios.action.DONE"
        const val ACTION_SKIP = "com.btsoftware.bios.action.SKIP"
        const val ACTION_SNOOZE = "com.btsoftware.bios.action.SNOOZE"
        const val EXTRA_COMMITMENT_ID = "commitment_id"
        private const val TAG = "BtBiosNotificationAction"
    }
}
