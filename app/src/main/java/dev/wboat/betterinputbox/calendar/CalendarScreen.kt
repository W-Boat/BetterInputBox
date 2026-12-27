package dev.wboat.betterinputbox.calendar

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val dayFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 E", Locale.CHINA)
private val hourFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val crossDayFormat = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

@Composable
fun CalendarScreen(initialDate: LocalDate, draftTitle: String?, draftStart: Long?, onBack: () -> Unit) {
    val model: CalendarModel = viewModel()
    val session = rememberSaveable(initialDate, draftTitle, draftStart) { UUID.randomUUID().toString() }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.refresh()
        if (!model.canWrite) model.notice = "未取得日历读写权限，可在应用设置中更改。"
    }
    val systemEditor = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val current = model.form
        // Some calendar apps always report cancellation. Do not discard a new draft on that signal.
        if (current?.original != null) model.showDay(model.date)
        else if (current != null && result.resultCode == Activity.RESULT_OK) {
            model.showDay(current.times.displayDate(model.zone))
        }
    }
    LifecycleResumeEffect(session) {
        model.resume(session, initialDate, draftTitle, draftStart)
        onPauseOrDispose { }
    }
    BackHandler { model.back(onBack) }
    if (model.session != session) return
    LaunchedEffect(model.notice) {
        model.notice?.let { snackbar.showSnackbar(it) }
        model.notice = null
    }
    val form = model.form
    val editable = form?.original == null || model.canChange
    fun launch(intent: Intent) {
        if (!context.tryLaunch(intent)) model.notice = "未找到能执行此操作的应用。"
    }
    val access: @Composable () -> Unit = {
        if (!model.loading) {
            CalendarAccess(
                model,
                request = {
                    permission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                },
                settings = {
                    launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                },
            )
        }
    }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            SmallTopAppBar(
                defaultWindowInsetsPadding = false,
                navigationIcon = {
                    IconButton(onClick = { model.back(onBack) }, enabled = !model.busy) {
                        Icon(MiuixIcons.Back, "返回")
                    }
                },
                title = when {
                    form == null -> "日历"
                    form.original == null -> "新建日程"
                    editable -> "编辑日程"
                    else -> "日程详情"
                },
                actions = {
                    val margins = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    if (form == null && model.date != LocalDate.now(model.zone)) {
                        TextButton(
                            text = "今天",
                            onClick = { model.showDay(LocalDate.now(model.zone)) },
                            enabled = !model.busy,
                            colors = ButtonDefaults.textButtonColors(color = Color.Transparent),
                            insideMargin = margins,
                        )
                    }
                    if (form == null || model.canChange) {
                        TextButton(
                            text = if (form == null) "新建" else "保存",
                            onClick = { if (form == null) model.create() else model.save() },
                            enabled = !model.busy && (form == null || (!model.loading && form.title.isNotBlank() && form.times.valid)),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            insideMargin = margins,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (model.loading || model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (form == null) {
                Agenda(
                    model = model,
                    access = access,
                    openCalendar = {
                        val instant = model.date.atStartOfDay(model.zone).toInstant().toEpochMilli()
                        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath("$instant").build()
                        launch(Intent(Intent.ACTION_VIEW, uri))
                    },
                )
            } else {
                EventEditor(
                    form = form,
                    zone = model.zone,
                    calendars = model.calendars,
                    canWrite = model.canWrite,
                    canChange = model.canChange,
                    offerSystemEditor = model.offerSystemEditor,
                    busy = model.busy || model.loading,
                    access = access,
                    change = { model.form = it },
                    delete = model::delete,
                    openSystem = {
                        try {
                            systemEditor.launch(form.systemIntent())
                        } catch (_: RuntimeException) {
                            model.notice = "未找到可用的系统日历应用。"
                        }
                    },
                    invalidTime = { model.notice = "此时区不存在这个时刻，请重新选择。" },
                )
            }
        }
    }
}

@Composable
private fun Agenda(model: CalendarModel, access: @Composable () -> Unit, openCalendar: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        PickDate(model.date, dismiss = { picking = false }, picked = model::showDay)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { model.showDay(model.date.minusDays(1)) }, enabled = !model.busy) {
            Icon(MiuixIcons.ChevronBackward, "前一天")
        }
        TextButton(
            text = dayFormat.format(model.date),
            onClick = { picking = true },
            enabled = !model.busy,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.textButtonColors(color = Color.Transparent, textColor = MiuixTheme.colorScheme.primary),
        )
        IconButton(onClick = { model.showDay(model.date.plusDays(1)) }, enabled = !model.busy) {
            Icon(MiuixIcons.ChevronForward, "后一天")
        }
    }
    val names = remember(model.calendars) { model.calendars.associate { it.id to it.name } }
    val list = model.items
    LazyColumn(Modifier.fillMaxSize()) {
        item { Box(Modifier.padding(horizontal = 16.dp)) { access() } }
        if (!model.loading && model.canRead && model.error == null && list.isEmpty() && names.isNotEmpty()) {
            item { Text("当天没有日程", Modifier.padding(20.dp), color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
        }
        if (!model.loading && (!model.canRead || model.error != null || names.isEmpty())) {
            item { TextButton("打开系统日历", openCalendar, Modifier.padding(horizontal = 16.dp)) }
        }
        items(list) { item ->
            BasicComponent(
                title = item.title.ifBlank { "无标题" },
                summary = "${item.interval(model.date, model.zone)} · ${names[item.calendarId].orEmpty()}",
                enabled = !model.busy,
                onClick = { model.open(item) },
            )
        }
    }
}

@Composable
private fun CalendarAccess(model: CalendarModel, request: () -> Unit, settings: () -> Unit) {
    val message = when {
        !model.canRead -> "允许访问日历后才能查看日程。"
        model.error != null -> model.error.orEmpty()
        !model.canWrite -> "当前只能读取日历。"
        model.calendars.isEmpty() -> "没有可见日历，请先在系统日历中启用账户。"
        model.calendars.none { it.writable } -> "没有可写日历，可在系统日历中添加账户。"
        else -> return
    }
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(message, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (model.error != null) {
            TextButton("重试", model::refresh)
        } else if (!model.canWrite) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton("授权访问", request, colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton("应用设置", settings)
            }
        }
    }
}

private fun Occurrence.interval(date: LocalDate, zone: ZoneId): String {
    if (allDay) return "全天"
    fun format(millis: Long): String {
        val local = Instant.ofEpochMilli(millis).atZone(zone)
        return (if (local.toLocalDate() == date) hourFormat else crossDayFormat).format(local)
    }
    return "${format(begin)} – ${format(end)}"
}

private fun EventForm.systemIntent(): Intent {
    if (original != null) {
        val item = original.occurrence
        val action = if (original.readOnlyReason == null) Intent.ACTION_EDIT else Intent.ACTION_VIEW
        return Intent(action, ContentUris.withAppendedId(Events.CONTENT_URI, item.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, item.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, item.end)
    }
    return Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
        .putExtra(Events.TITLE, title)
        .putExtra(Events.EVENT_LOCATION, location)
        .putExtra(Events.DESCRIPTION, description)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, times.beginMillis)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, times.endMillis)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, times.allDay)
}

private fun Context.tryLaunch(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: RuntimeException) {
    false
}
