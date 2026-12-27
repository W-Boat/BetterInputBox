package dev.wboat.betterinputbox

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import dev.wboat.betterinputbox.ai.ModelStore
import dev.wboat.betterinputbox.calendar.*
import dev.wboat.betterinputbox.notify.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.ZonedDateTime
import java.util.UUID

// Only the disposable Actions emulator is eligible for the fixtures and screenshots.
class AndroidJourneyTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrument.targetContext
    private val journal get() = Journal.of(app)
    private val snapshot get() = requireNotNull(journal.state.value)

    @Before fun prepare() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableEmulator") == "yes")
        assumeTrue(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        ui.waitUntil(15_000) { journal.state.value != null }
    }

    private fun screenshot(name: String) {
        ui.mainClock.advanceTimeBy(900)
        ui.waitForIdle()
        instrument.waitForIdleSync()
        instrument.uiAutomation.waitForIdle(240,5_000)
        val fd = instrument.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/bib/$name.png")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }

    @Test fun todayAndShorthand() {
        val composer = ui.onNodeWithTag("composer")
        composer.assertIsDisplayed()
        screenshot("empty")
        composer.performTextInput("快递 电话 洗")
        ui.onNodeWithContentDescription("发送").performClick()
        ui.waitUntil(10_000) { snapshot.pending.size == 3 }
        ui.onNodeWithText("确认并记住").assertIsDisplayed()
        screenshot("meanings")
        ui.onNodeWithText("确认并记住").performClick()
        ui.waitUntil(10_000) { snapshot.pending.isEmpty() && snapshot.todos.any { it.word == "洗" } }
        ui.runOnIdle { ui.activity.currentFocus?.let { view ->
            ui.activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
        } }
        runBlocking { journal.sky(snapshot.today, Weather("晴", null, "")) }
        val line = ui.onNodeWithTag("sentence")
        line.assertTextContains("取快递", substring=true)
        val results = mutableListOf<TextLayoutResult>()
        line.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val offset = layout.layoutInput.text.text.indexOf("取快递")
        assertEquals(layout.getLineForOffset(offset),layout.getLineForOffset(offset+2))
        val point = layout.getBoundingBox(offset).center
        line.performTouchInput { click(point) }
        ui.waitUntil(5_000) { snapshot.todos.any { it.word=="快递" && it.done } }
        val note="河边的风很舒服，想在这里再走一会儿。"
        runBlocking { journal.capture(note) }
        ui.waitUntil(8_000) { ui.onAllNodesWithText(note).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("已做完 1 件").assertIsDisplayed()
        ui.onNodeWithText(note).assertIsDisplayed()
        screenshot("today")
        line.performTouchInput { click(point) }
        ui.waitUntil(5_000) { snapshot.todos.none { it.word=="快递" && it.done } }
        line.performTouchInput { longClick(point) }
        ui.onNodeWithText("编辑事项").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("以前").performClick()
        ui.onNodeWithContentDescription("上个月").assertIsDisplayed()
        val history = mutableListOf<TextLayoutResult>()
        ui.onNodeWithTag("sentence").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(history) }
        val past = history.single()
        val previousOffset = past.layoutInput.text.text.indexOf("取快递")
        assertTrue(previousOffset>=0)
        assertEquals(past.getLineForOffset(previousOffset),past.getLineForOffset(previousOffset+2))
        screenshot("history")
        ui.onNodeWithText("今天").performClick()
        runBlocking {
            assertNotNull(journal.capture("洗").reused)
            val old = snapshot.todos.single { it.word=="洗" }
            journal.done(old.id,true)
            journal.capture("洗")
            assertEquals(2, snapshot.todos.count { it.word=="洗" })
            val start = snapshot.entries.size
            journal.capture("响 响",op="draft")
            journal.resolve(mapOf("响" to Meaning("",true)))
            journal.capture("响 响",op="draft")
            assertEquals(2,snapshot.words.getValue("响").count)
            assertEquals(start,snapshot.entries.size)
            repeat(21) { journal.capture("今天洗了衣服，第 $it 次记录") }
            assertEquals(start+21,snapshot.entries.size)
            assertEquals(2,snapshot.todos.count {it.word=="洗"})
            assertFalse(AppBridge.capture(app,"取件码 0000"))
            journal.changeWord("洗",Meaning("清洗水杯",false))
            journal.capture("洗")
            assertTrue(snapshot.todos.any { it.word=="洗" && it.title=="清洗水杯" })
            assertEquals(2,snapshot.todos.count { it.word=="洗" && it.title=="洗澡" })
        }
        ui.onNodeWithContentDescription("查找").performClick()
        ui.onNodeWithText("全部主题").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextInput("第 16 次")
        ui.onNodeWithText("今天洗了衣服，第 16 次记录").assertIsDisplayed()
    }

    @Test fun settingsScreensOpenAndClose() {
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("实时通知与提醒").performClick()
        ui.onNodeWithText("通知栏显示今日待办").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("模型服务").performClick()
        ui.onNodeWithText("服务商").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("系统日历").performClick()
        ui.onNodeWithText("新建").performClick()
        ui.onNodeWithText("新建日程").assertIsDisplayed()
    }

    @Test fun modelKeyIsProtectedAndRemovable() {
        val secret = UUID.randomUUID().toString()
        val url = "https://example.invalid/v1"
        try {
            ModelStore.enable(app,url,secret,"local-test")
            assertEquals(secret, ModelStore.active(app).first.key)
            assertFalse(app.getSharedPreferences("model",Context.MODE_PRIVATE).all.values.any { it.toString().contains(secret) })
            ModelStore.disable(app)
            assertTrue(runCatching { ModelStore.active(app) }.isFailure)
        } finally { ModelStore.delete(app) }
        assertNull(ModelStore.saved(app))
    }

    @Test fun notificationRoundTrip() {
        instrument.uiAutomation.grantRuntimePermission(app.packageName,Manifest.permission.POST_NOTIFICATIONS)
        val prefs = app.alertPreferences()
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        fun ongoing() = manager.activeNotifications.firstOrNull { it.notification.channelId==TODAY_CHANNEL }?.notification
        val previous = prefs.options()
        try {
            runBlocking { journal.saveTodo(null,"模拟器事项",false,null) }
            val first = snapshot.todos.first { !it.archived && !it.done && it.day==snapshot.today }
            prefs.save(previous.copy(ongoing=true))
            runBlocking { journal.refresh() }
            ui.waitUntil(8_000) { ongoing()?.actions?.size == 2 }
            val notice = requireNotNull(ongoing())
            assertEquals(Notification.VISIBILITY_SECRET,notice.visibility)
            assertTrue(notice.actions.any { !it.remoteInputs.isNullOrEmpty() })
            notice.actions.first().actionIntent.send()
            ui.waitUntil(8_000) { snapshot.todos.any {it.id==first.id && it.done} }
            val action=notice.actions.single { !it.remoteInputs.isNullOrEmpty() }
            val reply="来自通知栏的模拟速记。"
            val results=Bundle().apply { putCharSequence(action.remoteInputs!!.single().resultKey,reply) }
            val intent=Intent()
            android.app.RemoteInput.addResultsToIntent(action.remoteInputs,intent,results)
            action.actionIntent.send(app,0,intent)
            ui.waitUntil(8_000) { snapshot.entries.any { it.text==reply } }
            runBlocking { journal.remove(snapshot.entries.single { it.text==reply }) }
        } finally {
            prefs.save(previous)
            runBlocking {
                snapshot.todos.filter {it.title=="模拟器事项"}.forEach {journal.deleteTask(it.id)}
                journal.refresh()
            }
        }
    }

    @Test fun systemCalendarRoundTrip() {
        for (permission in listOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)) {
            instrument.uiAutomation.grantRuntimePermission(app.packageName,permission)
        }
        val resolver=app.contentResolver
        val account="test-${UUID.randomUUID()}@example.invalid"
        val uri=Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
            .appendQueryParameter(Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL)
            .appendQueryParameter(Calendars.ACCOUNT_NAME,account).build()
        val data = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME,account); put(Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.OWNER_ACCOUNT,account); put(Calendars.NAME,account); put(Calendars.CALENDAR_DISPLAY_NAME,"测试日历")
            put(Calendars.CALENDAR_ACCESS_LEVEL,Calendars.CAL_ACCESS_OWNER); put(Calendars.VISIBLE,1); put(Calendars.SYNC_EVENTS,1)
            put(Calendars.CALENDAR_TIME_ZONE,"UTC"); put(Calendars.CALENDAR_COLOR,0xff006955.toInt())
        }
        val id=ContentUris.parseId(requireNotNull(resolver.insert(uri,data)))
        try {
            runBlocking {
                val store=CalendarStore(resolver)
                val calendar=store.calendars().single {it.id==id}
                val now=ZonedDateTime.now()
                val day=now.toLocalDate().plusDays(1)
                suspend fun read()=store.occurrences(day,now.zone,listOf(calendar))
                store.save(EventForm("草稿",EventTimes.new(day,null,now),calendarId=id),calendar)
                val event=store.open(read().single(),calendar,now.zone)
                assertEquals("草稿",event.title)
                store.save(event.copy(title="修改后"),calendar)
                val changed=store.open(read().single(),calendar,now.zone)
                assertEquals("修改后",changed.title)
                store.delete(requireNotNull(changed.original),calendar)
                assertTrue(read().isEmpty())
            }
        } finally { resolver.delete(ContentUris.withAppendedId(uri,id),null,null) }
    }
}
