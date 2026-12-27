package dev.wboat.betterinputbox.notify

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.core.app.RemoteInput
import dev.wboat.betterinputbox.AppBridge
import dev.wboat.betterinputbox.Rules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

// Both receivers are non-exported. Alarm intents carry no task data or writes.
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            ACTION_REMIND, ACTION_BACKUP, ACTION_ROLLOVER -> runAsync { AppBridge.refresh(app) }
            ACTION_COMPLETE, ACTION_CAPTURE -> runAsync {
                // Authentication is also requested on the action itself on Android 12+.
                if (app.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) {
                    app.feedback("请解锁后重试")
                    AppBridge.refresh(app)
                    return@runAsync
                }
                if (intent.action == ACTION_COMPLETE) {
                    val data = intent.data ?: return@runAsync
                    if (data.scheme != "betterinputbox" || data.host != "complete") return@runAsync
                    val id = data.lastPathSegment?.toLongOrNull() ?: return@runAsync
                    AppBridge.complete(app, id)
                } else {
                    if (!app.alertPreferences().options().ongoing) return@runAsync
                    val result = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(INPUT_TEXT)
                    val text = captureText(result)
                    if (text != null && AppBridge.capture(app, text)) {
                        app.feedback("已保存")
                    } else {
                        val message = when {
                            result != null && result.length > 4096 -> "速记最多 4096 个字符，请在应用中输入"
                            text == null -> "速记不能为空"
                            Rules.sensitive(text) -> "疑似凭证未保存，请在应用内确认"
                            else -> "未能保存，请在应用中重试"
                        }
                        app.feedback(message)
                        // Re-post the notification to clear the system's pending reply indicator.
                        AppBridge.refresh(app)
                    }
                }
            }
        }
    }
}

class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED,
            NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED -> {
                val app = context.applicationContext
                runAsync { AppBridge.refresh(app) }
            }
        }
    }
}

private suspend fun Context.feedback(message: String) = withContext(Dispatchers.Main) {
    Toast.makeText(this@feedback, message, Toast.LENGTH_SHORT).show()
}

private fun BroadcastReceiver.runAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try {
            withTimeout(8_000L) { block() }
        } catch (error: Exception) {
            Log.w("Alerts", "Broadcast could not be processed: ${error.javaClass.simpleName}")
        } finally {
            pending.finish()
        }
    }
}
