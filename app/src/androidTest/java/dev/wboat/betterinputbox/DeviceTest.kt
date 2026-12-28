package dev.wboat.betterinputbox

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.os.Build
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.util.UUID

abstract class DeviceTest {
    protected val instrument get() = InstrumentationRegistry.getInstrumentation()
    protected val app get() = instrument.targetContext
    protected val journal get() = Journal.of(app)
    protected val snapshot get() = requireNotNull(journal.state.value)
    private var initial: Snapshot? = null

    @Before fun prepare() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableEmulator") == "yes")
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "Requires a disposable emulator" }
        runBlocking { journal.refresh() }
        initial = snapshot
    }

    @After fun cleanUpFixtures() {
        val before = initial ?: return
        runBlocking {
            snapshot.pending.filter { p -> before.pending.none { it.token == p.token } }
                .forEach { journal.keepAsNote(it.token) }
            val fixture = snapshot
            // Only remove records created by this case. The next test can run in any order.
            fixture.todos.filter { t -> before.todos.none { it.id == t.id } }.forEach { journal.deleteTask(it.id) }
            fixture.entries.filter { e -> before.entries.none { it.id == e.id } }.forEach { journal.remove(it) }
            (fixture.words.keys - before.words.keys).forEach { journal.changeWord(it, null) }
        }
    }

    protected fun await(what: String, timeoutMs: Long = 15_000, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        do {
            if (ready()) return
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < end)
        throw AssertionError("Timed out waiting for $what")
    }

    protected fun withLocalCalendar(test: (Long) -> Unit) {
        for (permission in listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) {
            instrument.uiAutomation.grantRuntimePermission(app.packageName, permission)
        }
        val resolver = app.contentResolver
        val account = "test-${UUID.randomUUID()}@example.invalid"
        val uri = Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .appendQueryParameter(Calendars.ACCOUNT_NAME, account).build()
        val data = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.NAME, account)
            put(Calendars.CALENDAR_DISPLAY_NAME, "本机日历")
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            put(Calendars.DELETED, 0)
            put(Calendars.SYNC_EVENTS, 1)
            put(Calendars.CALENDAR_TIME_ZONE, "UTC")
            put(Calendars.CALENDAR_COLOR, 0xff006955.toInt())
        }
        val id = ContentUris.parseId(requireNotNull(resolver.insert(uri, data)))
        try {
            await("visible local test calendar") {
                runBlocking { dev.wboat.betterinputbox.calendar.CalendarStore(resolver).calendars().any { it.id == id } }
            }
            test(id)
        } finally {
            resolver.delete(ContentUris.withAppendedId(uri, id), null, null)
        }
    }
}
