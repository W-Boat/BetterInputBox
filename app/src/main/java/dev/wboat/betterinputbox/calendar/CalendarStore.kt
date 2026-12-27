package dev.wboat.betterinputbox.calendar

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId

internal data class CalendarChoice(
    val id: Long,
    val name: String,
    val account: String?,
    val owner: String?,
    val local: Boolean,
    val access: Int,
    val synced: Boolean,
) {
    val writable get() = access >= Calendars.CAL_ACCESS_CONTRIBUTOR && (local || synced)
    val label: String get() {
        val destination = if (local) "本机" else owner?.takeIf { it.isNotBlank() } ?: account
        return if (destination.isNullOrBlank() || destination == name) name else "$name · $destination"
    }

    fun owns(organizer: String?, isOrganizer: Boolean): Boolean {
        // On delegated calendars the provider may compare the organizer with the calendar's
        // owner rather than the signed-in account. Do not treat all their events as ours.
        if (local) return isOrganizer || organizer.isNullOrBlank()
        if (!account.isNullOrBlank() && !owner.isNullOrBlank() && !account.equals(owner, true)) {
            return account.equals(organizer, true)
        }
        return isOrganizer
    }
}

internal data class Occurrence(
    val id: Long,
    val calendarId: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
)

internal data class ExistingEvent(
    val occurrence: Occurrence,
    val snapshot: Map<String, String?>,
    val readOnlyReason: String?,
)

internal data class EventForm(
    val title: String,
    val times: EventTimes,
    val location: String = "",
    val description: String = "",
    val calendarId: Long? = null,
    val original: ExistingEvent? = null,
)

internal fun isSeries(values: Map<String, String?>): Boolean =
    !values[Events.RRULE].isNullOrBlank() || !values[Events.RDATE].isNullOrBlank() ||
        !values[Events.ORIGINAL_ID].isNullOrBlank() || !values[Events.ORIGINAL_SYNC_ID].isNullOrBlank() ||
        values[Events.ORIGINAL_INSTANCE_TIME] != null

private val eventColumns = arrayOf(
    Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION,
    Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.EVENT_TIMEZONE, Events.EVENT_END_TIMEZONE,
    Events.STATUS, Events.DELETED, Events.ORGANIZER, Events.IS_ORGANIZER,
    Events.RRULE, Events.RDATE, Events.ORIGINAL_ID, Events.ORIGINAL_SYNC_ID, Events.ORIGINAL_INSTANCE_TIME,
)

internal class CalendarStore(private val resolver: ContentResolver) {
    suspend fun calendars(): List<CalendarChoice> = withContext(Dispatchers.IO) {
        val columns = arrayOf(
            Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
            Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_ACCESS_LEVEL,
            Calendars.SYNC_EVENTS,
        )
        val choices = mutableListOf<CalendarChoice>()
        val selection = "${Calendars.VISIBLE}=1 AND ${Calendars.DELETED}=0 AND " +
            "${Calendars.CALENDAR_ACCESS_LEVEL}>=${Calendars.CAL_ACCESS_READ}"
        checkNotNull(resolver.query(Calendars.CONTENT_URI, columns, selection, null, null)).use { cursor ->
            while (cursor.moveToNext()) {
                choices += CalendarChoice(
                    id = cursor.getLong(0),
                    name = cursor.getString(1).orEmpty().ifBlank { "未命名日历" },
                    account = cursor.getString(2),
                    owner = cursor.getString(3),
                    local = cursor.getString(4) == CalendarContract.ACCOUNT_TYPE_LOCAL,
                    access = cursor.getInt(5),
                    synced = cursor.getInt(6) == 1,
                )
            }
        }
        choices.sortedWith(compareByDescending<CalendarChoice> { it.writable }.thenByDescending { it.local }.thenBy { it.label })
    }

    suspend fun occurrences(date: LocalDate, zone: ZoneId, calendars: List<CalendarChoice>): List<Occurrence> =
        withContext(Dispatchers.IO) {
            val day = CalendarDay(date, zone)
            val columns = arrayOf(
                Instances.EVENT_ID, Instances.CALENDAR_ID, Instances.TITLE, Instances.BEGIN,
                Instances.END, Instances.ALL_DAY, Instances.STATUS,
            )
            val visible = calendars.mapTo(mutableSetOf()) { it.id }
            val result = mutableListOf<Occurrence>()
            checkNotNull(Instances.query(resolver, columns, day.queryStart, day.queryEnd)).use { cursor ->
                while (cursor.moveToNext()) {
                    val calendarId = cursor.getLong(1)
                    if (calendarId !in visible || cursor.getInt(6) == Events.STATUS_CANCELED) continue
                    val begin = cursor.getLong(3)
                    val end = cursor.getLong(4)
                    val allDay = cursor.getInt(5) == 1
                    if (day.overlaps(begin, end, allDay)) {
                        result += Occurrence(cursor.getLong(0), calendarId, cursor.getString(2).orEmpty(), begin, end, allDay)
                    }
                }
            }
            result.sortedWith(compareByDescending<Occurrence> { it.allDay }.thenBy { it.begin })
        }

    suspend fun open(item: Occurrence, calendar: CalendarChoice, localZone: ZoneId): EventForm =
        withContext(Dispatchers.IO) {
            val uri = ContentUris.withAppendedId(Events.CONTENT_URI, item.id)
            val values = checkNotNull(resolver.query(uri, eventColumns, null, null, null)).use { cursor ->
                check(cursor.moveToFirst())
                eventColumns.associateWith { cursor.getString(cursor.getColumnIndexOrThrow(it)) }
            }
            check(values[Events.CALENDAR_ID]?.toLongOrNull() == calendar.id)
            check(values[Events.DELETED] != "1" && values[Events.STATUS] != Events.STATUS_CANCELED.toString())
            val series = isSeries(values)
            val allDay = values[Events.ALL_DAY] == "1"
            val begin = if (series) item.begin else values[Events.DTSTART]?.toLongOrNull() ?: item.begin
            val end = if (series) item.end else values[Events.DTEND]?.toLongOrNull() ?: item.end
            val zone = parseZone(values[Events.EVENT_TIMEZONE], localZone)
            val endZone = parseZone(values[Events.EVENT_END_TIMEZONE], zone ?: localZone)
            val reason = when {
                series -> "重复日程和单次例外请在系统日历中处理。"
                !calendar.writable -> "这个日历仅供查看。"
                !calendar.owns(values[Events.ORGANIZER], values[Events.IS_ORGANIZER] == "1") ->
                    "只能修改自己组织的日程。"
                !allDay && (zone == null || endZone == null) -> "无法识别日程时区，请在系统日历中处理。"
                else -> null
            }
            EventForm(
                title = values[Events.TITLE].orEmpty(),
                times = EventTimes.fromProvider(begin, end, allDay, zone ?: localZone, endZone ?: localZone),
                location = values[Events.EVENT_LOCATION].orEmpty(),
                description = values[Events.DESCRIPTION].orEmpty(),
                calendarId = calendar.id,
                original = ExistingEvent(item, values, reason),
            )
        }

    suspend fun save(form: EventForm, calendar: CalendarChoice) = withContext(Dispatchers.IO) {
        require(form.title.isNotBlank() && form.times.valid && form.calendarId == calendar.id)
        val values = ContentValues().apply {
            put(Events.TITLE, form.title)
            put(Events.EVENT_LOCATION, form.location)
            put(Events.DESCRIPTION, form.description)
            put(Events.DTSTART, form.times.beginMillis)
            put(Events.DTEND, form.times.endMillis)
            put(Events.EVENT_TIMEZONE, form.times.start.zone.id)
            put(Events.EVENT_END_TIMEZONE, form.times.end.zone.id)
            val allDay: Int = if (form.times.allDay) 1 else 0
            put(Events.ALL_DAY, allDay)
        }
        val operations = arrayListOf(assertWritable(calendar))
        val original = form.original
        if (original == null) {
            values.put(Events.CALENDAR_ID, calendar.id)
            val organizer = if (calendar.local) calendar.owner else calendar.account
            if (!organizer.isNullOrBlank()) values.put(Events.ORGANIZER, organizer)
            operations += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build()
        } else {
            operations += assertUnchanged(original, calendar)
            val uri = ContentUris.withAppendedId(Events.CONTENT_URI, original.occurrence.id)
            operations += ContentProviderOperation.newUpdate(uri).withValues(values).withExpectedCount(1).build()
        }
        val result = resolver.applyBatch(CalendarContract.AUTHORITY, operations).last()
        if (original == null) checkNotNull(result.uri) else check(result.count == 1)
        Unit
    }

    suspend fun delete(original: ExistingEvent, calendar: CalendarChoice) = withContext(Dispatchers.IO) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, original.occurrence.id)
        val operations = arrayListOf(
            assertWritable(calendar),
            assertUnchanged(original, calendar),
            ContentProviderOperation.newDelete(uri).withExpectedCount(1).build(),
        )
        check(resolver.applyBatch(CalendarContract.AUTHORITY, operations).last().count == 1)
    }

    // Assert inside the provider batch. A sync, permission change, or another editor can
    // otherwise replace a single event with a series between opening the form and saving.
    private fun assertUnchanged(event: ExistingEvent, calendar: CalendarChoice): ContentProviderOperation {
        require(event.occurrence.calendarId == calendar.id && event.readOnlyReason == null)
        require(!isSeries(event.snapshot))
        require(calendar.owns(event.snapshot[Events.ORGANIZER], event.snapshot[Events.IS_ORGANIZER] == "1"))
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, event.occurrence.id)
        val expected = ContentValues()
        event.snapshot.forEach { (column, value) -> expected.put(column, value) }
        return ContentProviderOperation.newAssertQuery(uri).withValues(expected).withExpectedCount(1).build()
    }

    private fun assertWritable(calendar: CalendarChoice): ContentProviderOperation {
        require(calendar.writable)
        return ContentProviderOperation.newAssertQuery(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar.id))
            .withValue(Calendars.VISIBLE, 1)
            .withValue(Calendars.DELETED, 0)
            .withValue(Calendars.CALENDAR_ACCESS_LEVEL, calendar.access)
            .withValue(Calendars.SYNC_EVENTS, if (calendar.synced) 1 else 0)
            .withValue(Calendars.ACCOUNT_NAME, calendar.account)
            .withValue(Calendars.OWNER_ACCOUNT, calendar.owner)
            .withExpectedCount(1).build()
    }

    private fun parseZone(name: String?, fallback: ZoneId): ZoneId? = try {
        if (name.isNullOrBlank()) fallback else ZoneId.of(name)
    } catch (_: DateTimeException) {
        null
    }
}
