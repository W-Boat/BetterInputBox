package dev.wboat.betterinputbox.calendar

import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class CalendarRulesTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val newYork = ZoneId.of("America/New_York")
    private val march = LocalDate.of(2025, 3, 9)

    private fun millis(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun allDayUsesUtcAndTimedEntriesUseDeviceDay() {
        val day = CalendarDay(march, shanghai)
        val eightAm = millis("2025-03-09T00:00:00Z")
        val midnight = millis("2025-03-08T16:00:00Z")
        val nextMidnight = millis("2025-03-09T16:00:00Z")
        val nextUtc = millis("2025-03-10T00:00:00Z")
        assertEquals(midnight, day.queryStart)
        assertEquals(nextUtc, day.queryEnd)
        assertTrue(day.overlaps(eightAm, nextUtc, allDay = true))
        assertFalse(day.overlaps(millis("2025-03-08T00:00:00Z"), eightAm, allDay = true))
        assertFalse(day.overlaps(midnight - 1, midnight, allDay = false))
        assertTrue(day.overlaps(midnight - 1, midnight + 1, allDay = false))
        assertTrue(day.overlaps(midnight, midnight, allDay = false))
        assertFalse(day.overlaps(nextMidnight, nextUtc, allDay = false))
    }

    @Test fun shortAndLongCivilDaysDoNotAssumeTwentyFourHours() {
        val spring = CalendarDay(march, newYork)
        val autumn = CalendarDay(LocalDate.of(2025, 11, 2), newYork)
        assertEquals(millis("2025-03-09T00:00:00Z"), spring.queryStart)
        assertEquals(millis("2025-03-10T04:00:00Z"), spring.queryEnd)
        assertEquals(millis("2025-11-03T05:00:00Z"), autumn.queryEnd)
        assertFalse(spring.overlaps(millis("2025-03-09T04:59:00Z"), millis("2025-03-09T05:00:00Z"), false))
        assertTrue(autumn.overlaps(millis("2025-11-03T04:30:00Z"), millis("2025-11-03T05:00:00Z"), false))
    }

    @Test fun draftUsesExactInstantAndRespectsDstGap() {
        val start = millis("2025-03-09T06:30:00.123Z")
        val times = EventTimes.new(march.minusDays(1), start, march.atStartOfDay(newYork))
        assertEquals(start, times.beginMillis)
        assertEquals(1, times.start.hour)
        assertEquals(3, times.end.hour)
        assertEquals(Duration.ofHours(1), Duration.between(times.start, times.end))
        assertNull(times.change(true, time = LocalTime.of(2, 30)))
        assertFalse(checkNotNull(times.change(false, time = LocalTime.of(1, 30))).valid)
    }

    @Test fun changingTimeDuringAutumnOverlapKeepsLaterOffsetAndDuration() {
        val times = EventTimes.fromProvider(
            millis("2025-11-02T06:15:00Z"), millis("2025-11-02T06:45:00Z"), false, newYork,
        )
        val changed = checkNotNull(times.change(true, time = LocalTime.of(1, 30)))
        assertEquals(millis("2025-11-02T06:30:00Z"), changed.beginMillis)
        assertEquals(millis("2025-11-02T07:00:00Z"), changed.endMillis)
    }

    @Test fun allDayEditorShowsInclusiveEndAndStoresExclusiveEnd() {
        val late = march.atTime(23, 0).atZone(shanghai)
        val allDay = EventTimes(late, late.plusHours(1), false).asAllDay(true, shanghai)
        assertEquals("UTC", allDay.start.zone.id)
        assertEquals(march, allDay.displayDate(newYork))
        assertEquals(march, allDay.endDate)
        assertEquals(millis("2025-03-10T00:00:00Z"), allDay.endMillis)
        val changed = checkNotNull(allDay.change(false, date = march.plusDays(2)))
        assertEquals(millis("2025-03-12T00:00:00Z"), changed.endMillis)
        assertEquals(march.plusDays(2), changed.asAllDay(false, newYork).endDate)
    }

    @Test fun readOnlyAndUnsyncedCalendarsAreNotWriteTargets() {
        val choice = CalendarChoice(1L, "个人", "me", "me", false, Calendars.CAL_ACCESS_READ, true)
        assertFalse(choice.writable)
        assertFalse(choice.copy(access = Calendars.CAL_ACCESS_OWNER, synced = false).writable)
        assertTrue(choice.copy(access = Calendars.CAL_ACCESS_CONTRIBUTOR).writable)
        assertTrue(choice.copy(access = Calendars.CAL_ACCESS_OWNER, local = true, synced = false).writable)
        assertFalse(choice.owns("guest", false))
        assertFalse(choice.copy(owner = "team").owns("team", true))
        assertTrue(choice.copy(owner = "team").owns("ME", false))
    }

    @Test fun recurrenceAndDetachedExceptionsAreProtected() {
        assertFalse(isSeries(mapOf(Events.RRULE to null, Events.RDATE to "")))
        for (column in listOf(Events.RRULE, Events.RDATE, Events.ORIGINAL_ID, Events.ORIGINAL_SYNC_ID, Events.ORIGINAL_INSTANCE_TIME)) {
            assertTrue(column, isSeries(mapOf(column to "1")))
        }
    }
}
