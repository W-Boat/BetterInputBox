package dev.wboat.betterinputbox.notify

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.wboat.betterinputbox.AppBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun NotificationSettings(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val prefs = remember(app) { app.alertPreferences() }
    var options by remember(prefs) { mutableStateOf(prefs.options()) }
    var access by remember(app) { mutableStateOf(app.alertAccess()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                AppBridge.refresh(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(app, "通知刷新失败，请重新打开应用", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        access = app.alertAccess()
        refresh()
    }
    fun canRequest() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !access.permission && !denied
    fun save(value: AlertOptions) {
        val turningOn = (value.ongoing && !options.ongoing) || (value.reminders && !options.reminders)
        prefs.save(value)
        options = value
        refresh()
        if (turningOn && canRequest()) request.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LifecycleResumeEffect(app) {
        val current = app.alertAccess()
        if (current != access) {
            access = current
            refresh()
        }
        onPauseOrDispose { }
    }
    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize()) {
        SmallTopAppBar(
            title = "通知与提醒",
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(MiuixIcons.Regular.Back, "返回")
                }
            },
            defaultWindowInsetsPadding = false,
        )
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!access.enabled) {
                Text(
                    text = "系统通知已关闭，待办和提醒暂时无法送达。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                TextButton(
                    text = if (canRequest()) "允许通知" else "打开系统通知设置",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (canRequest()) request.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else context.notificationSettings()
                    },
                )
            }
            Card {
                BasicComponent(
                    title = "通知栏显示今日待办",
                    summary = "可直接速记或完成首项",
                    onClick = { save(options.copy(ongoing = !options.ongoing)) },
                    endActions = { Switch(options.ongoing, { save(options.copy(ongoing = it)) }) },
                )
                BasicComponent(
                    title = "到时提醒",
                    summary = if (options.reminders && !access.exact) "系统可能延后提醒，尤其在省电模式下" else null,
                    onClick = { save(options.copy(reminders = !options.reminders)) },
                    endActions = { Switch(options.reminders, { save(options.copy(reminders = it)) }) },
                )
                BasicComponent(
                    title = "在锁屏上显示事项内容",
                    summary = "快捷操作仍需解锁",
                    onClick = { save(options.copy(onLockScreen = !options.onLockScreen)) },
                    endActions = { Switch(options.onLockScreen, { save(options.copy(onLockScreen = it)) }) },
                )
            }
            if (access.enabled) {
                Card {
                    if (options.ongoing && access.todayBlocked) {
                        BasicComponent(
                            title = "在系统中开启今日待办通知",
                            onClick = { context.notificationSettings(TODAY_CHANNEL) },
                            endActions = { Icon(MiuixIcons.Basic.ArrowRight, null) },
                        )
                    }
                    if (options.reminders && access.dueBlocked) {
                        BasicComponent(
                            title = "在系统中开启到时提醒通知",
                            onClick = { context.notificationSettings(DUE_CHANNEL) },
                            endActions = { Icon(MiuixIcons.Basic.ArrowRight, null) },
                        )
                    } else if (options.reminders && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !access.exact) {
                        BasicComponent(
                            title = "允许精确提醒",
                            onClick = { context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageUri())) },
                            endActions = { Icon(MiuixIcons.Basic.ArrowRight, null) },
                        )
                    }
                    BasicComponent(
                        title = "系统通知设置",
                        onClick = { context.notificationSettings() },
                        endActions = { Icon(MiuixIcons.Basic.ArrowRight, null) },
                    )
                }
            }
        }
    }
}

private fun Context.packageUri() = Uri.fromParts("package", packageName, null)

private fun Context.notificationSettings(channel: String? = null) {
    val action = if (channel == null) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
    val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    if (channel != null) intent.putExtra(Settings.EXTRA_CHANNEL_ID, channel)
    openSettings(intent)
}

private fun Context.openSettings(intent: Intent) {
    runCatching { startActivity(intent) }.recoverCatching {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    }.onFailure { Toast.makeText(this, "请在系统设置中找到本应用", Toast.LENGTH_SHORT).show() }
}
