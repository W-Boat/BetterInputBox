package dev.wboat.betterinputbox.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

internal const val ACTION_REMIND = "dev.wboat.betterinputbox.notify.REMIND"
internal const val ACTION_BACKUP = "dev.wboat.betterinputbox.notify.BACKUP"
internal const val ACTION_ROLLOVER = "dev.wboat.betterinputbox.notify.ROLLOVER"
internal const val ACTION_CAPTURE = "dev.wboat.betterinputbox.notify.CAPTURE"
internal const val ACTION_COMPLETE = "dev.wboat.betterinputbox.notify.COMPLETE"
internal const val INPUT_TEXT = "capture_text"

internal fun alertIntent(context: Context, action: String): Intent =
    Intent(context, AlertReceiver::class.java).setPackage(context.packageName).setAction(action)

internal fun AlarmManager.exactAvailable(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return try {
        canScheduleExactAlarms()
    } catch (_: RuntimeException) {
        // A failed special-access query must not prevent ordinary notifications or fallback alarms.
        false
    }
}

internal fun updateAlarms(context: Context, reminder: Long?, rollover: Long?) {
    val alarms = context.getSystemService(AlarmManager::class.java) ?: return
    fun operation(action: String) = PendingIntent.getBroadcast(
        context, 0, alertIntent(context, action), PendingIntent.FLAG_IMMUTABLE,
    )

    val alarm = operation(ACTION_REMIND)
    val backup = operation(ACTION_BACKUP)
    // Keep the user-requested reminder independent of the best-effort day-boundary refresh.
    try {
        alarms.updateReminder(reminder, alarm, backup)
    } finally {
        val day = operation(ACTION_ROLLOVER)
        if (rollover == null) {
            alarms.cancel(day)
        } else {
            alarms.set(AlarmManager.RTC, rollover, day)
        }
    }
}

private fun AlarmManager.updateReminder(reminder: Long?, alarm: PendingIntent, backup: PendingIntent) {
    if (reminder == null) {
        cancel(alarm)
        cancel(backup)
        return
    }

    if (exactAvailable()) {
        try {
            setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder, alarm)
        } catch (_: SecurityException) {
            // Access can change between canScheduleExactAlarms() and the binder call.
            setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder, alarm)
            cancel(backup)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Revoking exact access kills the process and removes its exact alarms without
            // a revocation broadcast. Keep an inexact fallback until the next sync.
            val later = reminder.coerceAtMost(Long.MAX_VALUE - 60_000L) + 60_000L
            setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, later, backup)
        }
    } else {
        setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder, alarm)
        cancel(backup)
    }
}
