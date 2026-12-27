package dev.wboat.betterinputbox.calendar

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private val utc = ZoneId.of("UTC")

// CalendarContract stores all-day dates as UTC midnights, including the exclusive end.
internal class CalendarDay(date: LocalDate, zone: ZoneId) {
    private val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
    private val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val utcStart = date.atStartOfDay(utc).toInstant().toEpochMilli()
    private val utcEnd = date.plusDays(1).atStartOfDay(utc).toInstant().toEpochMilli()

    val queryStart = minOf(start, utcStart)
    val queryEnd = maxOf(end, utcEnd)

    fun overlaps(begin: Long, finish: Long, allDay: Boolean): Boolean {
        val from = if (allDay) utcStart else start
        val until = if (allDay) utcEnd else end
        return begin < until && (finish > from || (finish == begin && begin >= from))
    }
}

internal data class EventTimes(
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val allDay: Boolean,
) {
    val beginMillis get() = start.toInstant().toEpochMilli()
    val endMillis get() = end.toInstant().toEpochMilli()
    val valid get() = end.isAfter(start)
    val endDate: LocalDate get() = if (allDay) end.toLocalDate().minusDays(1) else end.toLocalDate()

    fun displayDate(zone: ZoneId): LocalDate =
        if (allDay) start.toLocalDate() else start.withZoneSameInstant(zone).toLocalDate()

    fun change(
        isStart: Boolean,
        date: LocalDate? = null,
        time: LocalTime? = null,
    ): EventTimes? {
        val old = if (isStart) start else end
        val pickedDay = when {
            date == null -> old.toLocalDate()
            allDay && !isStart -> date.plusDays(1)
            else -> date
        }
        val local = pickedDay.atTime(time ?: old.toLocalTime())
        // Keep the original offset during an overlap. Never silently shift a nonexistent time.
        if (old.zone.rules.getValidOffsets(local).isEmpty()) return null
        val picked = ZonedDateTime.ofLocal(local, old.zone, old.offset)
        if (!isStart) return copy(end = picked)
        val shift = Duration.between(start.toInstant(), picked.toInstant())
        return copy(start = picked, end = if (valid) end.plus(shift) else end)
    }

    fun asAllDay(enabled: Boolean, localZone: ZoneId): EventTimes {
        if (enabled == allDay) return this
        val first = start.toLocalDate()
        val last = maxOf(first, end.minusNanos(1).toLocalDate())
        return if (enabled) {
            EventTimes(first.atStartOfDay(utc), last.plusDays(1).atStartOfDay(utc), true)
        } else {
            EventTimes(first.atTime(9, 0).atZone(localZone), last.atTime(10, 0).atZone(localZone), false)
        }
    }

    companion object {
        fun new(date: LocalDate, draftStart: Long?, now: ZonedDateTime): EventTimes {
            val start = when {
                draftStart != null -> Instant.ofEpochMilli(draftStart).atZone(now.zone)
                date == now.toLocalDate() -> now.truncatedTo(ChronoUnit.MINUTES)
                else -> date.atTime(9, 0).atZone(now.zone)
            }
            return EventTimes(start, start.plusHours(1), false)
        }

        fun fromProvider(
            begin: Long,
            finish: Long,
            allDay: Boolean,
            zone: ZoneId,
            endZone: ZoneId = zone,
        ) = EventTimes(
            Instant.ofEpochMilli(begin).atZone(if (allDay) utc else zone),
            Instant.ofEpochMilli(finish).atZone(if (allDay) utc else endZone),
            allDay,
        )
    }
}
