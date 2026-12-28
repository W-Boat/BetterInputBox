package dev.wboat.betterinputbox.notify

import android.app.Activity
import dev.wboat.betterinputbox.AppBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class AlertBridge(activity: Activity) {
    private val app = activity.applicationContext
    private val updates = Mutex()

    suspend fun run(method: String, p: JSONObject): Any? {
        require(method == "alerts.status" || method == "alerts.set" || method == "alerts.refresh") {
            "不支持的通知操作"
        }
        if (method == "alerts.set") validateSetting(p)
        return withContext(Dispatchers.IO) {
            try {
                updates.withLock {
                    val prefs = app.alertPreferences()
                    if (method == "alerts.set") prefs.save(prefs.options().changed(p))
                    // Status is also used by the task editor and must be side-effect free.
                    if (method != "alerts.status") AppBridge.refresh(app)
                    prefs.options().status(app.alertAccess())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw IllegalArgumentException("无法同步通知设置，请稍后重试")
            }
        }
    }
}

// Only one preference may change per event. In particular, an old view of the other
// switches must never make lock-screen content public when the user enabled reminders.
internal fun validateSetting(p: JSONObject) {
    require(p.length() == 1 && (p.opt("ongoing") is Boolean || p.opt("reminders") is Boolean ||
        p.opt("onLockScreen") is Boolean)) { "通知设置无效" }
}

internal fun AlertOptions.changed(p: JSONObject) = copy(
    ongoing = p.opt("ongoing") as? Boolean ?: ongoing,
    reminders = p.opt("reminders") as? Boolean ?: reminders,
    onLockScreen = p.opt("onLockScreen") as? Boolean ?: onLockScreen,
)

internal fun AlertOptions.status(access: AlertAccess): JSONObject = JSONObject()
    .put("ongoing", ongoing)
    .put("reminders", reminders)
    .put("onLockScreen", onLockScreen)
    .put("permission", access.permission)
    .put("enabled", access.enabled)
    .put("todayBlocked", access.todayBlocked)
    .put("dueBlocked", access.dueBlocked)
    .put("exact", access.exact)
