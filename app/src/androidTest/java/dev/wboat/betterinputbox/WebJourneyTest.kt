package dev.wboat.betterinputbox

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.graphics.PointF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.wboat.betterinputbox.calendar.CalendarStore
import dev.wboat.betterinputbox.calendar.EventForm
import dev.wboat.betterinputbox.calendar.EventTimes
import dev.wboat.betterinputbox.notify.alertPreferences
import dev.wboat.betterinputbox.notify.options
import dev.wboat.betterinputbox.notify.save
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject.quote
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZonedDateTime
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WebJourneyTest : DeviceTest() {
    private lateinit var activity: MainActivity

    private fun launch(intent: Intent = Intent.makeMainActivity(ComponentName(app, MainActivity::class.java)), test: () -> Unit) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        android.util.Log.i("Journey", "Launching fixture activity")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { activity = it }
            val version = WebView.getCurrentWebViewPackage()?.versionName.orEmpty()
            assertTrue("WebView 105+ required, found $version", (version.substringBefore('.').toIntOrNull() ?: 0) >= 105)
            try {
                await("application window focus", 25_000) { windowMatches { it.hasWindowFocus() } }
                android.util.Log.i("Journey", "Focused with WebView $version")
                await("local WebView and native bridge", 35_000) {
                    js("location.href === 'https://appassets.androidplatform.net/assets/index.html' && " +
                        "!!window.B?.native && !!B.state?.today && Array.isArray(B.errors)", loading = true) == true
                }
                page("home")
                // No input values, record content or model settings are captured here.
                js("""(() => {
                    window.fixtureTouches = [];
                    for (const type of ['pointerdown','pointerup','pointercancel','click','contextmenu']) {
                        document.addEventListener(type, event => {
                            const target = event.target.closest?.('button,input,textarea');
                            const label = target?.id || target?.localName || event.target.localName;
                            window.fixtureTouches.push([type, label, Math.round(event.timeStamp)]);
                            if (window.fixtureTouches.length > 8) window.fixtureTouches.shift();
                        }, {capture:true, passive:true});
                    }
                    return true;
                })()""")
                test()
                expect("!!window.B?.state && Array.isArray(B.errors)")
            } catch (failure: Throwable) {
                runCatching {
                    val trace = js("[window.fixtureTouches, page?.dataset.page, !!document.querySelector('dialog[open]'), document.hasFocus()]")
                    android.util.Log.i("Journey", "Last events $trace")
                }
                // Only the isolated fixture emulator can reach this site. Keep secure pages private.
                if (windowMatches { (it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0 }) {
                    val fd = instrument.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/bib/failure-${SystemClock.uptimeMillis()}.png")
                    ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
                }
                throw failure
            }
        }
    }

    // The callback runs on the UI thread. Wait on the instrumentation thread only. Never dump
    // HTML, field values or console messages into CI logs, including on a failed assertion.
    private fun js(expression: String, loading: Boolean = false): Any {
        val response = ArrayBlockingQueue<String>(1)
        val script = """(() => {
            const page = document.querySelector('.page.active');
            const q = selector => page?.querySelector(selector);
            const body = q('.page-body');
            return [window.B?.errors || [], ($expression)];
        })()"""
        activity.runOnUiThread {
            activity.web.evaluateJavascript(script) { response.offer(it ?: "null") }
        }
        val raw = response.poll(8, TimeUnit.SECONDS) ?: if (loading) return false else throw AssertionError("WebView did not answer")
        // The renderer may discard probes issued while it replaces about:blank.
        if (loading && raw == "null") return false
        check(raw != "null") { "WebView probe failed: $expression" }
        val data = JSONArray(raw)
        val errors = data.getJSONArray(0)
        assertTrue("JavaScript errors: $errors", errors.length() == 0)
        return data.get(1)
    }

    private fun expect(expression: String) = await(expression) { js(expression) == true }

    private fun page(name: String) {
        android.util.Log.i("Journey", "Checking page $name")
        expect("page?.dataset.page === '$name' && !!body")
        // The active class changes before the old page has finished sliding away.
        SystemClock.sleep(420)
        expect("page?.dataset.page === '$name' && !page.getAnimations().some(a => a.playState === 'running' && " +
            "Number.isFinite(a.effect?.getComputedTiming().endTime))")
    }

    private fun back() = instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun windowMatches(predicate: (MainActivity) -> Boolean): Boolean {
        var matches = false
        instrument.runOnMainSync { matches = predicate(activity) }
        return matches
    }

    private fun protectedWindow(enabled: Boolean) = await("window protection = $enabled") {
        windowMatches { ((it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) == enabled }
    }

    private fun hideKeyboard() {
        js("document.activeElement?.blur()")
        instrument.runOnMainSync { activity.window.insetsController?.hide(WindowInsets.Type.ime()) }
        await("keyboard to close") {
            windowMatches { it.hasWindowFocus() && it.web.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false }
        }
    }

    private fun screenshot(name: String) {
        protectedWindow(false)
        hideKeyboard()
        expect("!document.querySelector('#labToast:not([hidden]),dialog[open]') && document.fonts.status === 'loaded'")
        instrument.waitForIdleSync()
        // Give the compositor two or more frames even on software-rendered emulator images.
        SystemClock.sleep(350)
        val fd = instrument.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/bib/$name.png")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }

    // Measure twice after scrolling and confirm that an overlay isn't intercepting the hit.
    // The view can be inset from the physical display, especially when the IME is visible.
    private fun target(selector: String, text: String? = null, at: Double = 0.5): PointF {
        val filter = text?.let { "e.textContent.trim() === ${quote(it)}" } ?: "true"
        val probe = """(() => {
            const el = [...page.querySelectorAll(${quote(selector)})].find(e => $filter);
            if (!el || el.disabled || !el.getClientRects().length) return null;
            const r = el.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height * $at;
            if (!el.contains(document.elementFromPoint(x, y))) {
                el.scrollIntoView({block: 'center', inline: 'nearest'});
                return null;
            }
            return [x, y, visualViewport.width];
        })()"""
        var previous: PointF? = null
        await("stable hit target $selector") {
            val values = js(probe) as? JSONArray ?: run {
                previous = null
                return@await false
            }
            val origin = IntArray(2)
            var width = 0
            instrument.runOnMainSync {
                activity.web.getLocationOnScreen(origin)
                width = activity.web.width
            }
            val scale = width / values.getDouble(2)
            val point = PointF((origin[0] + values.getDouble(0) * scale).toFloat(),
                (origin[1] + values.getDouble(1) * scale).toFloat())
            val stable = previous == point
            previous = point
            stable
        }
        return requireNotNull(previous)
    }

    private fun gesture(from: PointF, holdMs: Long = 75, to: PointF? = null) {
        await("foreground touch target") { windowMatches { it.hasWindowFocus() && it.web.isShown } }
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, point: PointF) {
            val coords = MotionEvent.PointerCoords().apply {
                x = point.x; y = point.y; pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f; size = 0.1f
            }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1,
                arrayOf(pointer), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                assertTrue("Touch dispatch failed", instrument.uiAutomation.injectInputEvent(event, false))
            } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, from)
        try {
            if (to == null) SystemClock.sleep(holdMs)
            else for (step in 1..16) {
                SystemClock.sleep(18)
                send(MotionEvent.ACTION_MOVE, PointF(from.x, from.y + (to.y - from.y) * step / 16f))
            }
        } finally { send(MotionEvent.ACTION_UP, to ?: from) }
        android.util.Log.i("Journey", "Dispatched at $from in ${SystemClock.uptimeMillis()-start} ms")
    }

    private fun tap(selector: String, text: String? = null) {
        android.util.Log.i("Journey", "Tapping $selector")
        gesture(target(selector, text))
    }

    // A real tap must focus the field. Inject only the Unicode payload so these tests don't
    // require a particular keyboard language or a clipboard grant on the runner.
    private fun type(selector: String, text: String) {
        tap(selector)
        expect("document.activeElement === q(${quote(selector)})")
        // Wait for the actual IME rather than racing its show request with blur().
        await("software keyboard to open") {
            windowMatches { it.web.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
        }
        SystemClock.sleep(350)
        js("""(() => {
            const field = document.activeElement;
            field.value = ${quote(text)};
            field.dispatchEvent(new Event('input', {bubbles: true}));
        })()""")
        hideKeyboard()
        SystemClock.sleep(450)
        await("layout restored after typing") {
            windowMatches { it.hasWindowFocus() && it.web.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false }
        }
        expect("q(${quote(selector)})?.value === ${quote(text)}")
    }

    private fun assertUnbrokenTask() {
        expect("""[...page.querySelectorAll('.task')].some(t => {
            const range = document.createRange();
            range.selectNodeContents(t);
            return t.textContent.trim() === '取快递' && range.getClientRects().length > 0 &&
                range.getBoundingClientRect().height < 2 * parseFloat(getComputedStyle(t).fontSize);
        })""")
    }

    @Test fun todayAndShorthand() = launch {
        expect("!!q('textarea#composer')")
        screenshot("empty")
        type("#composer", "快递 电话 洗")
        tap("#send")
        await("three unconfirmed words") { snapshot.pending.size == 3 }
        page("meanings")
        expect("!!q('#resolve')")
        screenshot("meanings")
        tap("#resolve")
        await("three confirmed tasks") { snapshot.pending.isEmpty() && snapshot.todos.size == 3 }
        page("home")
        expect("B.state.pending.length === 0 && B.state.todos.length === 3")
        tap("#sky")
        page("sky")
        tap(".moods button", "晴")
        expect("q('.moods button[aria-pressed=true]')?.dataset.weather === '晴'")
        tap("#save-sky")
        page("home")
        expect("B.state.skies[B.state.today]?.morning === '晴' && q('#sky')?.dataset.weather === '晴'")
        val note = "河边的风很舒服，想在这里再走一会儿。"
        type("#composer", note)
        tap("#send")
        expect("body.textContent.includes(${quote(note)})")
        assertUnbrokenTask()
        tap(".task", "取快递")
        await("completed task") { snapshot.todos.any { it.word == "快递" && it.done } }
        expect("B.state.todos.some(t => t.word === '快递' && t.done) && !!q('.task[aria-checked=true]')")
        screenshot("today")
        tap(".task", "取快递")
        await("undo completion") { snapshot.todos.any { it.word == "快递" && !it.done } }
        expect("B.state.todos.some(t => t.word === '快递' && !t.done) && !q('.task[aria-checked=true]')")
        gesture(target(".task", "取快递"), ViewConfiguration.getLongPressTimeout() + 450L)
        page("edit")
        expect("q('#task-title')?.value === '取快递'")
        tap(".back")
        page("home")
        tap("#history")
        page("history")
        assertUnbrokenTask()
        screenshot("history")
        back()
        page("home")
    }

    @Test fun searchScrollOpenAndReturn() {
        runBlocking {
            repeat(17) { journal.capture("河畔散步，第 $it 次记录") }
            for (note in listOf(
                "从桥下沿河往西，有条安静的小路。", "把新洗的照片夹进书里。", "木棉花谢了，树上有两窝小鸟。",
                "旧书店搬到路口的白楼二层。", "书单里加上《草木缘情》。", "面包发酵两小时，烤出来正好。",
                "周末和小林一起骑车去看海。", "窗台上的薄荷冒出了新叶。", "下次散步带上相机和长焦镜头。"
            )) journal.capture(note)
        }
        launch {
            tap("#search")
            page("search")
            expect("page.querySelectorAll('.library-entry').length >= 20 && body.scrollHeight > body.clientHeight")
            screenshot("search")
            gesture(target(".page-body", at = 0.80), to = target(".page-body", at = 0.38))
            expect("body.scrollTop > 24")
            type(".library-search input", "第 16 次")
            expect("page.querySelectorAll('.library-entry').length === 1 && q('.library-entry').textContent.includes('第 16 次')")
            tap(".library-entry")
            page("detail")
            expect("q('.library-text')?.textContent === '河畔散步，第 16 次记录'")
            back()
            page("search")
            expect("q('.library-search input')?.value === '第 16 次'")
            tap(".back")
            page("home")
        }
    }

    private fun exerciseNotificationSwitch() {
        val preferences = app.alertPreferences()
        val original = preferences.options()
        val control = "#alerts-ongoing [role=switch]"
        try {
            tap(control)
            await("notification switch persisted") { preferences.options().ongoing != original.ongoing }
            expect("q('$control')?.getAttribute('aria-checked') === '${!original.ongoing}'")
            screenshot("alerts")
            tap(control)
            await("notification switch restored") { preferences.options() == original }
        } finally {
            preferences.save(original)
            runBlocking { journal.refresh() }
        }
    }

    @Test fun shortcutsAndSettings() = launch {
        instrument.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        tap("#more")
        expect("document.querySelector('dialog[open]')?.getAnimations().length === 0")
        back()
        expect("!document.querySelector('dialog[open]')")
        page("home")
        tap("#sky")
        page("sky")
        back()
        page("home")
        // Observe the animation when the new page mounts, without racing a slow host's frames.
        js("""(() => {
            const observer = new MutationObserver(() => {
                const incoming = document.querySelector('.page.active[data-page="settings"]');
                if (!incoming) return;
                observer.disconnect();
                const motion = incoming.getAnimations().find(a => a.effect.getTiming().duration > 0);
                if (motion) motion.finished.then(() => window.settingsAnimated = true);
            });
            observer.observe(document.querySelector('#book'), {childList: true});
        })()""")
        tap("#settings")
        page("settings")
        expect("window.settingsAnimated === true")
        screenshot("settings")
        tap("#alerts")
        page("alerts")
        expect("!!q('#alerts-ongoing') && !!q('#alerts-reminders')")
        exerciseNotificationSwitch()
        tap(".back")
        page("settings")
        tap("#models")
        page("models")
        expect("!!q('input#model-key[type=password]') && !!q('#model-provider')")
        protectedWindow(true)
        back()
        page("settings")
        protectedWindow(false)
        tap("#words")
        page("words")
        back()
        page("settings")
        back()
        page("home")
    }

    @Test fun calendarAgendaAndNestedBack() {
        withLocalCalendar { id ->
            runBlocking {
                val store = CalendarStore(app.contentResolver)
                val calendar = store.calendars().single { it.id == id }
                val now = ZonedDateTime.now()
                val day = now.toLocalDate()
                val start = day.atTime(15, 30).atZone(now.zone).toInstant().toEpochMilli()
                store.save(EventForm("还书，逛旧书店", EventTimes.new(day, start, now), calendarId = id), calendar)
            }
            launch {
                tap("#calendar")
                page("calendar")
                expect("q('.cal-agenda')?.textContent.includes('逛旧书店')")
                screenshot("calendar")
                tap("[data-cal=new]")
                expect("!!q('.cal-editor [data-cal=title]') && !!q('[data-cal=save]')")
                back()
                expect("q('.cal-agenda')?.textContent.includes('逛旧书店')")
                back()
                page("home")
            }
        }
    }

    @Test fun shareTextAndSave() {
        val text = "周末去市图书馆借一本植物图鉴。"
        val share = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        launch(share) {
            expect("q('#composer')?.value === ${quote(text)}")
            tap("#send")
            await("shared record") { snapshot.entries.count { it.text == text } == 1 }
            expect("q('#composer')?.value === '' && body.textContent.includes(${quote(text)})")
        }
    }
}
