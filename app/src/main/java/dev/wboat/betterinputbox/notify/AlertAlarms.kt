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

internal fun AlarmManager.exactAvailable(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExactAlarms()

internal fun updateAlarms(context: Context, reminder: Long?, rollover: Long?) {
    val alarms = context.getSystemService(AlarmManager::class.java) ?: return
    fun operation(action: String) = PendingIntent.getBroadcast(
        context, 0, alertIntent(context, action), PendingIntent.FLAG_IMMUTABLE,
    )

    val day = operation(ACTION_ROLLOVER)
    if (rollover == null) {
        alarms.cancel(day)
    } else {
        // Updating the status notification should not wake the device or use exact-alarm access.
        alarms.set(AlarmManager.RTC, rollover, day)
    }

    val alarm = operation(ACTION_REMIND)
    val backup = operation(ACTION_BACKUP)
    if (reminder == null) {
        alarms.cancel(alarm)
        alarms.cancel(backup)
        return
    }

    if (alarms.exactAvailable()) {
        try {
            // Revoking exact access kills the process and removes its exact alarms without
            // a revocation broadcast. Keep an inexact fallback until the next sync.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val later = reminder.coerceAtMost(Long.MAX_VALUE - 60_000L) + 60_000L
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, later, backup)
            }
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder, alarm)
            return
        } catch (_: SecurityException) {
            // Access can change between canScheduleExactAlarms() and the binder call.
        }
    }
    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder, alarm)
    alarms.cancel(backup)
}
