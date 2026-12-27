package com.btsoftware.bios.core.btlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.btsoftware.bios.BtBiosApplication
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object BtLinkContract {
    const val ACTION_EVENT = "com.btsoftware.bios.action.BT_EVENT"
    const val PERMISSION = "com.btsoftware.bios.permission.BT_LINK"
}

/** Signature-permission-only structured event ingress; no intent execution. */
class BtBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BtLinkContract.ACTION_EVENT) return
        val eventId = intent.getStringExtra("event_id")
        if (eventId.isNullOrBlank() || eventId.length > 512) return
        val pending = goAsync()
        val app = context.applicationContext as BtBiosApplication
        val event = RawSensorEvent(
            idempotencyKey = "bt:$eventId",
            sourceType = SourceType.BT_BROADCAST,
            sourcePackage = intent.getStringExtra("source_package"),
            senderKey = intent.getStringExtra("sender_key"),
            senderDisplay = intent.getStringExtra("sender_display"),
            title = intent.getStringExtra("title")?.take(500),
            body = intent.getStringExtra("body")?.take(4_096),
            eventTimeUtcMillis = intent.getLongExtra("event_time_utc_millis", System.currentTimeMillis()),
        )
        app.container.scope.launch {
            try {
                app.container.withExecution { submitAndWait(event) }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(TAG, "BT event could not be ingested", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { const val TAG = "BtBiosBroadcast" }
}
