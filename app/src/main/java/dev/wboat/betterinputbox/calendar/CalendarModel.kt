package dev.wboat.betterinputbox.calendar

import android.Manifest
import android.app.Application
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

internal class CalendarModel(application: Application) : AndroidViewModel(application) {
    private val store = CalendarStore(application.contentResolver)
    private var loadingJob: Job? = null
    private var action: Job? = null
    private var fromRecord = false

    var session by mutableStateOf<String?>(null)
        private set
    var date by mutableStateOf(LocalDate.now())
        private set
    var zone by mutableStateOf(ZoneId.systemDefault())
        private set
    var calendars by mutableStateOf(emptyList<CalendarChoice>())
        private set
    var items by mutableStateOf(emptyList<Occurrence>())
        private set
    var form by mutableStateOf<EventForm?>(null)
    var canRead by mutableStateOf(false)
        private set
    var canWrite by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var offerSystemEditor by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)

    val selected get() = calendars.firstOrNull { it.id == form?.calendarId }
    val canChange: Boolean get() {
        val calendar = selected ?: return false
        if (!canWrite || !calendar.writable) return false
        val original = form?.original ?: return true
        return original.readOnlyReason == null && original.occurrence.calendarId == calendar.id
    }

    // A new visit gets a fresh draft. Activity recreation retains the editor and in-flight writes.
    fun resume(key: String, initialDate: LocalDate, draftTitle: String?, draftStart: Long?) {
        if (session != key) {
            action?.cancel()
            session = key
            busy = false
            offerSystemEditor = false
            notice = null
            date = initialDate
            fromRecord = draftTitle != null
            form = draftTitle?.let { EventForm(it, EventTimes.new(date, draftStart, ZonedDateTime.now())) }
        }
        refresh()
    }

    fun refresh() {
        loadingJob?.cancel()
        zone = ZoneId.systemDefault()
        canRead = granted(Manifest.permission.READ_CALENDAR)
        canWrite = canRead && granted(Manifest.permission.WRITE_CALENDAR)
        error = null
        items = emptyList()
        calendars = emptyList()
        loading = canRead
        if (!canRead) {
            if (form?.original != null) form = null
            return
        }
        loadingJob = viewModelScope.launch {
            try {
                calendars = store.calendars()
                val current = form
                if (current == null) {
                    items = store.occurrences(date, zone, calendars)
                } else if (current.original == null && current.calendarId == null) {
                    form = current.copy(calendarId = calendars.firstOrNull { it.writable }?.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                accessDenied()
            } catch (_: Exception) {
                error = "暂时无法读取系统日历。"
            }
            loading = false
        }
    }

    fun showDay(day: LocalDate) {
        date = day
        form = null
        offerSystemEditor = false
        fromRecord = false
        refresh()
    }

    fun back(exit: () -> Unit) {
        if (busy) return
        if (form != null && !fromRecord) {
            showDay(date)
        } else {
            loadingJob?.cancel()
            session = null
            calendars = emptyList()
            items = emptyList()
            form = null
            exit()
        }
    }

    fun create() {
        offerSystemEditor = false
        form = EventForm(
            title = "",
            times = EventTimes.new(date, null, ZonedDateTime.now(zone)),
            calendarId = calendars.firstOrNull { it.writable }?.id,
        )
    }

    fun open(item: Occurrence) {
        val calendar = calendars.firstOrNull { it.id == item.calendarId } ?: return
        perform("无法打开这条日程，请刷新后重试。") {
            val current = store.open(item, calendar, zone)
            if (canRead) form = current
            offerSystemEditor = false
        }
    }

    fun save() {
        val current = form ?: return
        val calendar = selected ?: return
        if (!canChange || !current.times.valid || current.title.isBlank()) return
        perform("保存失败，请检查日历账户和写入权限。") {
            store.save(current, calendar)
            showDay(current.times.displayDate(zone))
            notice = "日程已保存"
        }
    }

    fun delete() {
        val original = form?.original ?: return
        val calendar = selected ?: return
        if (!canChange) return
        perform("删除失败，请刷新后重试。") {
            store.delete(original, calendar)
            showDay(date)
            notice = "日程已删除"
        }
    }

    private fun perform(failure: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        action = viewModelScope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                refresh()
                offerSystemEditor = true
                notice = "系统拒绝了本次操作，请检查日历权限。"
            } catch (_: OperationApplicationException) {
                offerSystemEditor = true
                notice = "日程或日历可能已变更，请重新打开后再试。"
            } catch (_: Exception) {
                offerSystemEditor = true
                notice = failure
            }
            busy = false
        }
    }

    private fun granted(permission: String): Boolean =
        getApplication<Application>().checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun accessDenied() {
        canRead = false
        canWrite = false
        calendars = emptyList()
        items = emptyList()
        if (form?.original != null) form = null
    }
}
