package com.btsoftware.bios.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.btsoftware.bios.core.commitment.CommitmentManager

/** One alarm for the earliest unscheduled commitment, never one per item. */
class ExecutionScheduler(
    private val context: Context,
    private val commitments: CommitmentManager,
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    suspend fun scheduleNext(now: Long = System.currentTimeMillis()) {
        val next = commitments.nextUnscheduledConfirmed()
        val pending = pendingIntent()
        alarmManager.cancel(pending)
        if (next == null) {
            context.getSharedPreferences("btbios_schedule", Context.MODE_PRIVATE)
                .edit().putString("last_error", null).apply()
            return
        }
        val triggerAt = maxOf(next.dueAtUtcMillis, now + 1_000L)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (exact) alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            else alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_schedule", triggerAt.toString())
                .putString("last_mode", if (exact) "EXACT" else "INEXACT")
                .putString("last_error", null).apply()
        } catch (e: Exception) {
            // The database record is retained; the next watchdog/boot retries.
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_error", e.message ?: "Alarm scheduling failed").apply()
        }
    }

    fun cancel() {
        alarmManager.cancel(pendingIntent())
    }

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )


    companion object {
        const val ACTION_ALARM = "com.btsoftware.bios.action.SCHEDULE"
        const val PREFS = "btbios_schedule"
    }
}
