package dev.wboat.betterinputbox

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.wboat.betterinputbox.ai.ModelStore
import dev.wboat.betterinputbox.calendar.*
import dev.wboat.betterinputbox.notify.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZonedDateTime
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidJourneyTest : DeviceTest() {
    @Test fun journalReusesUnfinishedTasksAndCountsEachSendOnce() {
        runBlocking {
            journal.capture("洗")
            journal.resolve(mapOf("洗" to Meaning("洗澡", false)))
            assertNotNull(journal.capture("洗").reused)
            val old = snapshot.todos.single { it.word=="洗" }
            journal.done(old.id,true)
            journal.capture("洗")
            assertEquals(2, snapshot.todos.count { it.word=="洗" })
            val start = snapshot.entries.size
            val operation = UUID.randomUUID().toString()
            journal.capture("响 响",op=operation)
            journal.resolve(mapOf("响" to Meaning("",true)))
            journal.capture("响 响",op=operation)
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
    }

    @Test fun modelKeyIsProtectedAndRemovable() {
        val secret = UUID.randomUUID().toString()
        val url = "https://example.invalid/v1"
        try {
            ModelStore.enable(app,url,secret,"local-test")
            assertTrue(ModelStore.active(app).first.key == secret)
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
            await("ongoing notification actions") { ongoing()?.actions?.size == 2 }
            val notice = requireNotNull(ongoing())
            assertEquals(Notification.VISIBILITY_SECRET,notice.visibility)
            assertTrue(notice.actions.any { !it.remoteInputs.isNullOrEmpty() })
            notice.actions.first().actionIntent.send()
            await("notification completion") { snapshot.todos.any {it.id==first.id && it.done} }
            val action=notice.actions.single { !it.remoteInputs.isNullOrEmpty() }
            val reply="来自通知栏的模拟速记。"
            val results=Bundle().apply { putCharSequence(action.remoteInputs!!.single().resultKey,reply) }
            val intent=Intent()
            android.app.RemoteInput.addResultsToIntent(action.remoteInputs,intent,results)
            action.actionIntent.send(app,0,intent)
            await("notification quick reply") { snapshot.entries.any { it.text==reply } }
        } finally {
            prefs.save(previous)
            runBlocking { journal.refresh() }
        }
    }

    @Test fun systemCalendarRoundTrip() {
        withLocalCalendar { id ->
            runBlocking {
                val store=CalendarStore(app.contentResolver)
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
        }
    }
}
