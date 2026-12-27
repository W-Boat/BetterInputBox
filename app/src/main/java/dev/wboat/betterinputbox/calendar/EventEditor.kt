package dev.wboat.betterinputbox.calendar

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.provider.CalendarContract.Events
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.window.WindowListPopup
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)

@Composable
internal fun EventEditor(
    form: EventForm,
    zone: ZoneId,
    calendars: List<CalendarChoice>,
    canWrite: Boolean,
    canChange: Boolean,
    offerSystemEditor: Boolean,
    busy: Boolean,
    access: @Composable () -> Unit,
    change: (EventForm) -> Unit,
    delete: () -> Unit,
    openSystem: () -> Unit,
    invalidTime: () -> Unit,
) {
    val existing = form.original
    val editable = !busy && (existing == null || canChange)
    val calendar = calendars.firstOrNull { it.id == form.calendarId }
    val writable = calendars.filter { it.writable }
    var confirming by remember { mutableStateOf(false) }
    if (existing != null && canChange) {
        val originalTitle = existing.snapshot[Events.TITLE].orEmpty().ifBlank { "无标题" }
        WindowDialog(
            show = confirming,
            onDismissRequest = { confirming = false },
            title = "删除日程？",
            summary = "将从“${calendar?.name.orEmpty()}”中删除“${originalTitle.take(48)}”，同步设备上的日程也可能被删除。",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton("取消", { confirming = false }, Modifier.weight(1f))
                TextButton(
                    text = "删除",
                    onClick = {
                        confirming = false
                        delete()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(
                        color = MiuixTheme.colorScheme.error,
                        textColor = MiuixTheme.colorScheme.onError,
                    ),
                    enabled = !busy,
                )
            }
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        access()
        if (existing != null) {
            if (calendar != null) Text(calendar.label, style = MiuixTheme.textStyles.headline1)
            else if (!busy && calendars.isNotEmpty()) Text("原日历已不可用。")
            existing.readOnlyReason?.let { Text(it, color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
        } else if (canWrite && writable.isNotEmpty()) {
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = calendar?.takeIf { it.writable }?.label ?: "选择日历",
                    endActions = { DropdownArrowEndAction(MiuixTheme.colorScheme.onSurfaceVariantActions) },
                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                    enabled = !busy,
                    onClick = { expanded = true },
                    holdDownState = expanded,
                )
                WindowListPopup(show = expanded, onDismissRequest = { expanded = false }) {
                    ListPopupColumn {
                        writable.forEachIndexed { index, choice ->
                            DropdownImpl(
                                text = choice.label,
                                optionSize = writable.size,
                                isSelected = form.calendarId == choice.id,
                                index = index,
                                onSelectedIndexChange = {
                                    expanded = false
                                    change(form.copy(calendarId = choice.id))
                                },
                            )
                        }
                    }
                }
            }
        }
        TextField(
            value = form.title,
            onValueChange = { change(form.copy(title = it)) },
            label = "标题",
            modifier = Modifier.fillMaxWidth(),
            maxLines = 4,
            readOnly = !editable,
        )
        val times = form.times
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("全天", Modifier.weight(1f))
            Switch(
                checked = times.allDay,
                onCheckedChange = { change(form.copy(times = times.asAllDay(it, zone))) },
                enabled = editable,
            )
        }
        for (start in listOf(true, false)) {
            TimeRow(times, start, editable) { adjusted ->
                if (adjusted == null) invalidTime() else change(form.copy(times = adjusted))
            }
        }
        if (editable && !times.valid) Text("结束时间须晚于开始时间。", color = MiuixTheme.colorScheme.error)
        if (!times.allDay) {
            val text = if (times.start.zone == times.end.zone) {
                "时区  ${times.start.zone.id}"
            } else {
                "开始时区  ${times.start.zone.id}\n结束时区  ${times.end.zone.id}"
            }
            Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        if (existing == null || canChange || form.location.isNotEmpty()) {
            TextField(
                value = form.location,
                onValueChange = { change(form.copy(location = it)) },
                label = "地点",
                modifier = Modifier.fillMaxWidth(),
                readOnly = !editable,
            )
        }
        if (existing == null || canChange || form.description.isNotEmpty()) {
            TextField(
                value = form.description,
                onValueChange = { change(form.copy(description = it)) },
                label = "备注",
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                readOnly = !editable,
            )
        }
        if (existing != null && canChange) {
            TextButton(
                text = "删除日程",
                onClick = { confirming = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
            )
        }
        if (!canChange || offerSystemEditor) {
            if (existing != null) {
                TextButton(
                    text = if (existing.readOnlyReason == null) "在系统日历中编辑" else "在系统日历中查看",
                    onClick = openSystem,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                TextButton(
                    text = "在系统日历中新建",
                    onClick = openSystem,
                    enabled = !busy && times.valid,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
private fun TimeRow(times: EventTimes, start: Boolean, editable: Boolean, change: (EventTimes?) -> Unit) {
    val value = if (start) times.start else times.end
    val date = if (start) value.toLocalDate() else times.endDate
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    if (pickingDate) {
        PickDate(date, { pickingDate = false }) { change(times.change(start, date = it)) }
    }
    if (pickingTime) {
        PickTime(value.toLocalTime(), { pickingTime = false }) { change(times.change(start, time = it)) }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (start) "开始" else "结束", modifier = Modifier.weight(1f))
        if (editable) {
            val margins = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            TextButton(date.toString(), { pickingDate = true }, insideMargin = margins)
            if (!times.allDay) {
                TextButton(clockFormat.format(value), { pickingTime = true }, insideMargin = margins)
            }
        } else {
            Text(if (times.allDay) date.toString() else "$date  ${clockFormat.format(value)}")
        }
    }
}

@Composable
internal fun PickDate(date: LocalDate, dismiss: () -> Unit, picked: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(picked)
    DisposableEffect(context) {
        val dialog = DatePickerDialog(context, { _, year, month, day ->
            latest(LocalDate.of(year, month + 1, day))
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        dialog.setOnDismissListener { dismiss() }
        dialog.show()
        onDispose { dialog.dismiss() }
    }
}

@Composable
private fun PickTime(time: LocalTime, dismiss: () -> Unit, picked: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(picked)
    DisposableEffect(context) {
        val dialog = TimePickerDialog(context, { _, hour, minute ->
            latest(LocalTime.of(hour, minute))
        }, time.hour, time.minute, true)
        dialog.setOnDismissListener { dismiss() }
        dialog.show()
        onDispose { dialog.dismiss() }
    }
}
