package dev.wboat.betterinputbox.calendar

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

internal class CalendarBridge(private val activity: Activity) {
    private val store = CalendarStore(activity.contentResolver)
    private val drafts = linkedMapOf<String, CalendarDraft>()
    private val mutex = Mutex()

    // Serialize requests for this activity. A completed mutation consumes its token before
    // another request can enter. CalendarStore moves all ContentResolver work to Dispatchers.IO.
    suspend fun run(method: String, p: JSONObject): Any? = mutex.withLock {
        try {
            when (method) {
                "calendar.list" -> list(calendarDate(p.getString("day")))
                "calendar.status" -> access().json()
                "calendar.open" -> open(p)
                "calendar.change" -> draft(p).change(p)
                "calendar.save", "calendar.delete" -> write(p, deleting = method == "calendar.delete")
                "calendar.system" -> launch(p)
                "calendar.close" -> {
                    drafts.remove(p.getString("token"))
                    null
                }
                else -> throw CalendarProblem("不支持此日历操作。")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CalendarProblem) {
            throw e
        } catch (_: SecurityException) {
            throw CalendarProblem("系统拒绝了本次操作，请检查日历权限。")
        } catch (_: ActivityNotFoundException) {
            throw CalendarProblem("没有可用的系统日历应用。")
        } catch (_: OperationApplicationException) {
            throw CalendarProblem("日程或日历已变更，请重新打开后再试。")
        } catch (_: DateTimeException) {
            throw CalendarProblem("请选择有效的日期和时间。")
        } catch (_: JSONException) {
            throw CalendarProblem("日程信息不完整，请核对后再试。")
        } catch (_: Exception) {
            throw CalendarProblem(when (method) {
                "calendar.save" -> "无法保存，请检查日历账户和写入权限。"
                "calendar.delete" -> "无法删除，请刷新后重试。"
                "calendar.system" -> "无法打开系统日历。"
                else -> "无法读取日程，请刷新后重试。"
            })
        }
    }

    private class Access(
        val read: Boolean,
        val write: Boolean,
        val choices: List<CalendarChoice> = emptyList(),
        val error: String? = null,
    ) {
        fun json(): JSONObject {
            val calendars = JSONArray()
            val counts = mutableMapOf<String, Int>()
            for (choice in choices) {
                // Do not send account, owner or organizer columns to the WebView.
                val name = choice.name.replace(email) { "${it.value.first()}…@…" } + if (choice.local) " · 本机" else ""
                val index = (counts[name] ?: 0) + 1
                counts[name] = index
                calendars.put(JSONObject()
                    .put("id", choice.id.toString())
                    .put("label", if (index == 1) name else "$name ($index)")
                    .put("writable", choice.writable))
            }
            return JSONObject().put("read", read).put("write", write).put("calendars", calendars)
                .put("error", error ?: JSONObject.NULL)
        }

        fun choice(id: String): CalendarChoice {
            if (!read) throw CalendarProblem("请先授权访问系统日历。")
            if (error != null) throw CalendarProblem(error)
            return choices.find { it.id.toString() == id } ?: throw CalendarProblem("日历已不可用，请重新选择。")
        }
    }

    private suspend fun access(): Access {
        if (!granted(Manifest.permission.READ_CALENDAR)) return Access(false, false)
        return try {
            val choices = store.calendars()
            if (!granted(Manifest.permission.READ_CALENDAR)) Access(false, false)
            else Access(true, granted(Manifest.permission.WRITE_CALENDAR), choices)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            Access(false, false)
        } catch (_: Exception) {
            Access(true, false, error = "暂时无法读取系统日历。")
        }
    }

    private suspend fun list(day: LocalDate): JSONObject = withContext(Dispatchers.Default) {
        val access = access()
        val zone = ZoneId.systemDefault()
        val items = JSONArray()
        if (access.choices.isNotEmpty()) {
            val occurrences = try {
                store.occurrences(day, zone, access.choices)
            } catch (_: SecurityException) {
                return@withContext Access(false, false).json().put("items", items)
            }
            for (item in occurrences) {
                val interval = if (item.allDay) "全天" else {
                    "${formatHour(item.begin, day, zone)} – ${formatHour(item.end, day, zone)}"
                }
                items.put(JSONObject().put("id", item.id.toString()).put("calendarId", item.calendarId.toString())
                    .put("begin", item.begin).put("title", item.title.ifBlank { "无标题" }).put("interval", interval))
            }
        }
        if (!granted(Manifest.permission.READ_CALENDAR)) Access(false, false).json().put("items", JSONArray())
        else access.json().put("items", items).put("zone", zone.id)
    }

    private suspend fun open(p: JSONObject): JSONObject {
        val access = access()
        val zone = ZoneId.systemDefault()
        val day = calendarDate(p.getString("day"))
        val form = if (!p.isNull("item")) {
            // Select only a visible instance of this day. Never trust a caller-supplied
            // event snapshot, ownership flag or implicit conversion from edit to insert.
            val item = p.getJSONObject("item")
            val calendar = access.choice(item.getString("calendarId"))
            val id = item.getString("id")
            val begin = item.getLong("begin")
            val occurrence = store.occurrences(day, zone, listOf(calendar)).find {
                it.id.toString() == id && it.begin == begin
            } ?: throw CalendarProblem("日程已变更，请刷新后再试。")
            store.open(occurrence, calendar, zone).also {
                if (!granted(Manifest.permission.READ_CALENDAR)) throw SecurityException()
            }
        } else {
            val start = if (p.isNull("start")) null else p.getLong("start")
            val times = EventTimes.new(day, start, ZonedDateTime.now(zone))
            if (times.start.year !in 1..9999 || times.end.year !in 1..9999) throw CalendarProblem("开始时间超出范围。")
            EventForm("", times, calendarId = access.choices.firstOrNull { it.writable }?.id)
        }
        val draft = CalendarDraft(form, zone)
        val token = UUID.randomUUID().toString()
        if (drafts.size >= 8) drafts.remove(drafts.keys.first())
        drafts[token] = draft
        return JSONObject().put("token", token).put("access", access.json())
            .put("existing", form.original != null).put("reason", form.original?.readOnlyReason ?: JSONObject.NULL)
            .put("calendarId", form.calendarId?.toString() ?: JSONObject.NULL).put("times", draft.describeTimes())
            .put("title", form.title).put("location", form.location).put("description", form.description)
    }

    private suspend fun write(p: JSONObject, deleting: Boolean): JSONObject {
        if (p.opt("confirmed") != true) throw CalendarProblem("请先确认本次操作。")
        val draft = draft(p)
        val access = access()
        val calendar = access.choice(p.getString("calendarId"))
        if (!access.write || !calendar.writable) throw CalendarProblem("当前日历不可写。")
        val original = draft.initial.original
        if (original != null) {
            if (calendar.id != original.occurrence.calendarId) throw CalendarProblem("不能移动已有日程。")
            if (original.readOnlyReason != null) throw CalendarProblem(original.readOnlyReason)
        }
        val result = JSONObject()
        if (deleting) {
            store.delete(original ?: throw CalendarProblem("草稿尚未写入日历。"), calendar)
        } else {
            val form = draft.form(p, calendar.id)
            result.put("day", form.times.displayDate(ZoneId.systemDefault()).toString())
            store.save(form, calendar)
        }
        drafts.remove(p.getString("token"))
        return result
    }

    private suspend fun launch(p: JSONObject): Boolean {
        val intent = if (p.isNull("token")) {
            val begin = calendarDate(p.getString("day")).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(begin.toString()).build()
            Intent(Intent.ACTION_VIEW, uri)
        } else {
            val draft = draft(p)
            val original = draft.initial.original
            if (original != null) {
                val item = original.occurrence
                val calendar = access().choice(item.calendarId.toString())
                val action = if (original.readOnlyReason == null && calendar.writable) Intent.ACTION_EDIT else Intent.ACTION_VIEW
                Intent(action, ContentUris.withAppendedId(Events.CONTENT_URI, item.id))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, item.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, item.end)
            } else {
                if (p.opt("confirmed") != true) throw CalendarProblem("请先确认转到系统日历。")
                val form = draft.form(p, null)
                Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
                    .putExtra(Events.TITLE, form.title)
                    .putExtra(Events.EVENT_LOCATION, form.location)
                    .putExtra(Events.DESCRIPTION, form.description)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, form.times.beginMillis)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, form.times.endMillis)
                    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, form.times.allDay)
            }
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            if (intent.action != Intent.ACTION_EDIT) throw e
            activity.startActivity(intent.setAction(Intent.ACTION_VIEW))
        }
        return true
    }

    private fun draft(p: JSONObject): CalendarDraft {
        val token = p.getString("token")
        val draft = drafts[token] ?: throw CalendarProblem("此草稿已关闭，请重新打开日历。")
        if (draft.initial.original != null && !granted(Manifest.permission.READ_CALENDAR)) {
            drafts.remove(token)
            throw CalendarProblem("请先授权访问系统日历。")
        }
        return draft
    }

    private fun granted(permission: String) = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun formatHour(ms: Long, day: LocalDate, zone: ZoneId): String {
        val time = Instant.ofEpochMilli(ms).atZone(zone)
        return (if (time.toLocalDate() == day) clock else datedClock).format(time)
    }

    private companion object {
        val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
        val datedClock = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
        val email = Regex("[^\\s@]+@[^\\s@]+")
    }
}
