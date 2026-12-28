package dev.wboat.betterinputbox.calendar

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId

class CalendarDraftTest {
    private val origin = ZoneId.of("America/New_York")
    private val destination = ZoneId.of("Europe/London")
    private val day = LocalDate.of(2025, 3, 9)
    private val start = day.atTime(1, 30, 53, 123_000_000).atZone(origin)
    private val times = EventTimes(start, start.plusHours(2).withZoneSameInstant(destination), false)
    private val draft = CalendarDraft(EventForm("", times), origin)

    private fun change(field: String, value: Any, revision: Int = 0) = draft.change(
        JSONObject().put("field", field).put("value", value).put("revision", revision),
    )

    private fun fields(revision: Int = 0) = JSONObject().put("revision", revision)
        .put("title", "会面").put("description", "").put("location", "")

    @Test fun uneditedTimestampsAndDistinctZonesSurviveWebRoundTrip() {
        val t = draft.describeTimes()
        assertEquals("01:30", t.getString("startTime"))
        assertEquals("08:30", t.getString("endTime"))
        assertEquals(origin.id, t.getString("startZone"))
        assertEquals(destination.id, t.getString("endZone"))
        assertEquals(times, draft.form(fields(), 5).times)
    }

    @Test fun gapOrInvalidTimeDoesNotAdvanceRevision() {
        assertThrows(CalendarProblem::class.java) { change("startTime", "02:30") }
        assertThrows(DateTimeException::class.java) { change("startTime", "24:00") }
        assertEquals(0, draft.describeTimes().getInt("revision"))
        assertEquals(times, draft.form(fields(), 5).times)
    }

    @Test fun allDayToggleIsReversibleButOldWebValuesCannotBeSaved() {
        val allDay = change("allDay", true)
        assertEquals("UTC", allDay.getString("startZone"))
        assertEquals(day.toString(), allDay.getString("endDay"))
        assertThrows(CalendarProblem::class.java) { change("endDay", "2025-03-12") }
        assertThrows(CalendarProblem::class.java) { draft.form(fields(), 5) }
        change("allDay", false, 1)
        assertEquals(times, draft.form(fields(2), 5).times)
    }

    @Test fun invalidRangeAndMissingTitleCannotBeSaved() {
        assertThrows(CalendarProblem::class.java) { draft.form(fields().put("title", " "), 5) }
        assertFalse(change("endTime", "05:00").getBoolean("valid"))
        assertThrows(CalendarProblem::class.java) { draft.form(fields(1), 5) }
    }

    @Test fun editedEventCannotSwitchCalendarOrOverrideOriginalSnapshot() {
        val occurrence = Occurrence(1, 2, "日程", times.beginMillis, times.endMillis, false)
        val original = ExistingEvent(occurrence, mapOf("title" to "日程"), null)
        val editor = CalendarDraft(EventForm("日程", times, calendarId = 2, original = original), origin)
        assertThrows(CalendarProblem::class.java) { editor.form(fields(), 8) }
        val result = editor.form(fields().put("original", false).put("id", 6), 2)
        assertEquals(original, result.original)
        assertEquals("会面", result.title)
    }
}
