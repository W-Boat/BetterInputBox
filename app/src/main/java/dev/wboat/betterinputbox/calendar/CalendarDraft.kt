package dev.wboat.betterinputbox.calendar

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal class CalendarProblem(message: String) : IllegalArgumentException(message)

private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)

internal fun calendarDate(value: String): LocalDate = LocalDate.parse(value).also {
    if (it.year !in 1..9999) throw CalendarProblem("请选择有效日期。")
}

// The provider row and its identity never make a round trip through JavaScript. Keep the
// exact instants (including sub-minute precision and overlap offsets) until explicitly edited.
internal class CalendarDraft(val initial: EventForm, private val localZone: ZoneId) {
    private var times = initial.times
    private var timedBackup: EventTimes? = null
    private var revision = 0

    fun describeTimes(): JSONObject = JSONObject()
        .put("revision", revision)
        .put("allDay", times.allDay)
        .put("startDay", times.start.toLocalDate().toString())
        .put("endDay", times.endDate.toString())
        .put("startTime", clock.format(times.start))
        .put("endTime", clock.format(times.end))
        .put("startZone", times.start.zone.id)
        .put("endZone", times.end.zone.id)
        .put("valid", times.valid)

    fun change(p: JSONObject): JSONObject {
        checkRevision(p)
        val key = p.getString("field")
        val next = when (key) {
            "allDay" -> {
                val enabled = p.getBoolean("value")
                val backup = timedBackup
                if (enabled && !times.allDay) timedBackup = times
                if (!enabled && backup != null && backup.asAllDay(true, localZone) == times) backup
                else times.asAllDay(enabled, localZone)
            }
            "startDay", "endDay" -> times.change(key == "startDay", date = calendarDate(p.getString("value")))
            "startTime", "endTime" -> {
                if (times.allDay) throw CalendarProblem("全天日程只需选择日期。")
                times.change(key == "startTime", time = LocalTime.parse(p.getString("value"), clock))
            }
            else -> throw CalendarProblem("请选择日期或时间。")
        } ?: throw CalendarProblem("该时区不存在这个时刻，请重新选择。")
        if (next.start.year !in 1..9999 || next.endDate.year !in 1..9999) {
            throw CalendarProblem("请选择有效日期。")
        }
        times = next
        revision++
        return describeTimes()
    }

    fun form(p: JSONObject, calendarId: Long?): EventForm {
        checkRevision(p)
        if (initial.original != null && calendarId != initial.calendarId) throw CalendarProblem("不能移动已有日程。")
        if (!times.valid) throw CalendarProblem("结束时间须晚于开始时间。")
        val title = p.getString("title")
        if (title.isBlank()) throw CalendarProblem("请填写日程标题。")
        return initial.copy(
            title = title,
            location = p.getString("location"),
            description = p.getString("description"),
            times = times,
            calendarId = calendarId,
        )
    }

    private fun checkRevision(p: JSONObject) {
        if (p.getInt("revision") != revision) throw CalendarProblem("时间已更新，请核对后重试。")
    }
}
