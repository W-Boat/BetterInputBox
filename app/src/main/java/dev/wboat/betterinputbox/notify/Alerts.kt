package dev.wboat.betterinputbox.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.wboat.betterinputbox.MainActivity
import dev.wboat.betterinputbox.R
import java.time.ZoneId
import java.time.ZonedDateTime

internal const val TODAY_CHANNEL = "today"
internal const val DUE_CHANNEL = "due"
private const val TODAY_ID = 8101
private const val DUE_ID = 8102
private const val HANDLED = "handled"
private const val DISPLAYED = "displayed"
private const val ENABLED_SINCE = "enabled_since"

internal data class AlertOptions(val ongoing: Boolean, val reminders: Boolean, val onLockScreen: Boolean)

internal fun Context.alertPreferences(): SharedPreferences =
    getSharedPreferences("notifications", Context.MODE_PRIVATE)

internal fun SharedPreferences.options() = AlertOptions(
    ongoing = getBoolean("ongoing", false),
    reminders = getBoolean("reminders", true),
    onLockScreen = getBoolean("on_lock_screen", false),
)

internal fun SharedPreferences.save(options: AlertOptions) {
    val editor = edit()
    if (options.reminders && !getBoolean("reminders", true)) {
        // Don't replay deadlines that passed while the user had reminders turned off.
        editor.putLong(ENABLED_SINCE, System.currentTimeMillis())
    }
    editor.putBoolean("ongoing", options.ongoing)
        .putBoolean("reminders", options.reminders)
        .putBoolean("on_lock_screen", options.onLockScreen)
        .apply()
}

internal data class AlertAccess(
    val permission: Boolean,
    val enabled: Boolean,
    val todayBlocked: Boolean,
    val dueBlocked: Boolean,
    val exact: Boolean,
)

internal fun Context.alertAccess(): AlertAccess {
    val manager = requireNotNull(getSystemService(NotificationManager::class.java))
    val permission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    return AlertAccess(
        permission = permission,
        enabled = permission && manager.areNotificationsEnabled(),
        todayBlocked = manager.getNotificationChannel(TODAY_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE,
        dueBlocked = manager.getNotificationChannel(DUE_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE,
        exact = getSystemService(AlarmManager::class.java)?.exactAvailable() == true,
    )
}

private fun NotificationManager.ensureChannels() {
    if (getNotificationChannel(TODAY_CHANNEL) == null) {
        createNotificationChannel(NotificationChannel(TODAY_CHANNEL, "今日待办", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            setSound(null, null)
        })
    }
    if (getNotificationChannel(DUE_CHANNEL) == null) {
        createNotificationChannel(NotificationChannel(DUE_CHANNEL, "到时提醒", NotificationManager.IMPORTANCE_HIGH))
    }
}

object Alerts {
    private data class DuePreview(val rows: List<AlertItem>, val count: Int, val onLockScreen: Boolean)
    private var lastDue: DuePreview? = null

    fun sync(context: Context, items: List<AlertItem>) {
        val zone = ZoneId.systemDefault()
        val nextDay = ZonedDateTime.now(zone).toLocalDate().plusDays(1).atStartOfDay(zone)
        sync(context, items, nextDay.toInstant().toEpochMilli())
    }

    /** Called on IO after a database commit, from the foreground, or by AppBridge.refresh.
     * Serialize alarm deliveries, foreground refreshes and the inexact fallback. */
    @Synchronized
    fun sync(context: Context, items: List<AlertItem>, nextDay: Long) {
        val app = context.applicationContext
        try {
            syncSnapshot(app, items, nextDay)
        } catch (error: RuntimeException) {
            // A system-service failure must not turn a committed task edit into an apparent failure.
            Log.w("Alerts", "Notification update failed: ${error.javaClass.simpleName}")
        }
    }

    private fun syncSnapshot(context: Context, items: List<AlertItem>, nextDay: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val prefs = context.alertPreferences()
        val options = prefs.options()
        manager.ensureChannels()
        val access = context.alertAccess()
        val ongoing = options.ongoing && access.enabled && !access.todayBlocked
        val reminders = options.reminders && access.enabled && !access.dueBlocked
        val now = System.currentTimeMillis()
        val handled = prefs.getStringSet(HANDLED, emptySet()).orEmpty()
        val displayed = prefs.getStringSet(DISPLAYED, emptySet()).orEmpty()
        val active = reminders && displayed.isNotEmpty() && try {
            manager.activeNotifications.any { it.id == DUE_ID }
        } catch (_: RuntimeException) {
            // Reading the app's own active list is optional. Never let a vendor service error
            // prevent the next alarm being registered or re-post a dismissed notification.
            false
        }
        val plan = planReminders(
            items, now, reminders, handled, if (active) displayed else emptySet(),
            prefs.getLong(ENABLED_SINCE, Long.MIN_VALUE),
        )
        val rollover = if (ongoing) nextDay.coerceAtLeast(now + 1_000L) else null
        try {
            updateAlarms(context, plan.next, rollover)
        } catch (error: RuntimeException) {
            // Some devices restrict background alarms. Still deliver any current notification.
            Log.w("Alerts", "Alarm update failed: ${error.javaClass.simpleName}")
        }

        // Keep only (id, due) receipts for unfinished items. Titles and quick notes stay in the DB.
        val showing = plan.visible.mapTo(mutableSetOf()) { it.reminderKey }
        if (plan.visible.isNotEmpty()) {
            // Reposting a silent update immediately after delivery can interrupt a heads-up alert.
            val preview = DuePreview(plan.visible.take(5), plan.visible.size, options.onLockScreen)
            if (plan.ring || lastDue != preview) {
                post(context, manager, options, plan.visible, ongoing = false, ring = plan.ring)
                lastDue = preview
            }
        } else {
            lastDue = null
            if (!reminders || displayed.isNotEmpty()) manager.cancel(DUE_ID)
        }
        if (handled != plan.handled || displayed != showing || prefs.contains(ENABLED_SINCE)) {
            prefs.edit().putStringSet(HANDLED, plan.handled).putStringSet(DISPLAYED, showing)
                .remove(ENABLED_SINCE).commit()
        }

        if (ongoing) {
            post(context, manager, options, items.filter { it.today }, ongoing = true, ring = false)
        } else {
            manager.cancel(TODAY_ID)
        }
    }

    private fun post(
        context: Context,
        manager: NotificationManager,
        options: AlertOptions,
        rows: List<AlertItem>,
        ongoing: Boolean,
        ring: Boolean,
    ) {
        val channel = if (ongoing) TODAY_CHANNEL else DUE_CHANNEL
        val title = if (ongoing) "今日待办" else "到时提醒"
        val heading = if (rows.size > 1) "$title · ${rows.size} 项" else title
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(if (options.onLockScreen) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_SECRET)
            .setLocalOnly(true)
            .setAllowSystemGeneratedContextualActions(false)
            .setCategory(if (ongoing) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_REMINDER)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setShowWhen(!ongoing)
            .setOnlyAlertOnce(!ring)
            .setSilent(!ring)
            .setContentTitle(heading)
            .setContentText(rows.firstOrNull()?.notificationTitle() ?: "今天没有待办")
        if (!ongoing) rows.firstOrNull()?.due?.let { notification.setWhen(it) }
        if (rows.size > 1) {
            val style = NotificationCompat.InboxStyle().setBigContentTitle(heading)
            rows.take(5).forEach { style.addLine(it.notificationTitle()) }
            if (rows.size > 5) style.setSummaryText("另有 ${rows.size - 5} 项")
            notification.setStyle(style)
        }
        rows.firstOrNull()?.let { first ->
            // Put the ID in the immutable identity so a refresh cannot retarget an older action.
            val intent = alertIntent(context, ACTION_COMPLETE)
                .setData(Uri.parse("betterinputbox://complete/${first.id}"))
            val complete = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            val label = if (rows.size == 1) "标记完成" else "完成首项"
            notification.addAction(NotificationCompat.Action.Builder(0, label, complete)
                .setAuthenticationRequired(true).setShowsUserInterface(false).build())
        }
        if (ongoing) {
            // Only RemoteInput needs a mutable PendingIntent. The component, package and action are fixed.
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val capture = PendingIntent.getBroadcast(context, 0, alertIntent(context, ACTION_CAPTURE), flags)
            val input = RemoteInput.Builder(INPUT_TEXT).setLabel("速记").build()
            notification.addAction(NotificationCompat.Action.Builder(0, "速记", capture)
                .addRemoteInput(input).setAllowGeneratedReplies(false)
                .setAuthenticationRequired(true).setShowsUserInterface(false).build())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        manager.notify(if (ongoing) TODAY_ID else DUE_ID, notification.build())
    }
}
