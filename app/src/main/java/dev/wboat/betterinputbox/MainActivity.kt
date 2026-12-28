package dev.wboat.betterinputbox

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.wboat.betterinputbox.ai.ModelBridge
import dev.wboat.betterinputbox.calendar.CalendarBridge
import dev.wboat.betterinputbox.media.MediaBridge
import dev.wboat.betterinputbox.media.MediaFiles
import dev.wboat.betterinputbox.notify.AlertBridge
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.UUID

private const val ORIGIN = "https://appassets.androidplatform.net"
private const val START = "$ORIGIN/assets/index.html"

/** A closed local origin. Documents, user content and remote services never run as the shell. */
class MainActivity : ComponentActivity() {
    lateinit var web: WebView
        private set
    private val journal by lazy { Journal.of(this) }
    private val data by lazy { JournalBridge(this, journal) }
    private val calendar by lazy { CalendarBridge(this) }
    private val model by lazy { ModelBridge(this) }
    private val alerts by lazy { AlertBridge(this) }
    private val media by lazy { MediaBridge(this) }
    private lateinit var host: FrameLayout
    private var pageJob = SupervisorJob()
    private var ready = false
    private var failed = false
    private var generation = 0
    private var dark = false
    private var choice: CompletableDeferred<List<Uri>>? = null
    private var grant: CompletableDeferred<Boolean>? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        choice?.complete(uris.distinct()); choice = null
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        grant?.complete(result.isNotEmpty() && result.values.all { it }); grant = null
        event("resume")
    }
    private val channel = UUID.randomUUID().toString()
    private val loader by lazy {
        WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        host = FrameLayout(this)
        setContentView(host)
        tone(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        ViewCompat.setOnApplyWindowInsetsListener(host) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        if (savedInstanceState == null) accept(intent)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!ready) { finish(); return }
                val current = generation
                web.evaluateJavascript("Boolean(window.B && B.handleBack())") { handled ->
                    if (current == generation && handled != "true" && !isFinishing) moveTaskToBack(true)
                }
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch {
                    journal.state.collect { if (it != null) event("changed") }
                }
                while (isActive) {
                    try { journal.refresh() } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { event("storageError") }
                    val s = journal.state.value
                    val now = System.currentTimeMillis()
                    val expires = s?.entries?.mapNotNull { it.expires }?.minOrNull() ?: Long.MAX_VALUE
                    val boundary = nextBoundary(now, s?.hour ?: 4)
                    // A new temporary entry is valid for 30 minutes. Recalculate for a changed hour.
                    withTimeoutOrNull((minOf(expires,boundary) - now).coerceIn(1000L, 1_800_000L)) {
                        journal.state.first { it?.hour != s?.hour || it?.today != s?.today }
                    }
                }
            }
        }
        openShell()
    }

    private fun tone(night: Boolean) {
        dark = night
        host.setBackgroundColor(Color.parseColor(if (night) "#181916" else "#F6F5F1"))
        WindowCompat.getInsetsController(window, host).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        event("resume")
    }
    override fun onResume() { super.onResume(); event("resume") }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); accept(intent) }
    private fun accept(intent: Intent) {
        MediaFiles.incoming(intent)?.let { data.receive(it); event("share") }
    }
    private fun event(name: String) {
        if (ready && !isDestroyed) web.evaluateJavascript("window.B?.event('$name')", null)
    }

    private fun closeShell() {
        ready = false
        generation++
        pageJob.cancel()
        if (host.childCount > 0) {
            host.removeAllViews()
            web.destroy()
        }
    }
    override fun onDestroy() { closeShell(); super.onDestroy() }

    private fun recovery(outdated: Boolean = false) {
        if (failed || isDestroyed || isFinishing) return
        failed = true
        closeShell()
        AlertDialog.Builder(this).setTitle(if (outdated) "请更新 Android 系统 WebView" else "页面未能打开")
            .setMessage(if (outdated) "需要支持安全通信的新版系统 WebView。更新后请重新打开应用。" else "已保存的记录仍在本机。可重新载入页面。")
            .setPositiveButton("重新载入") { _, _ -> openShell() }
            .setNegativeButton("退出") { _, _ -> finish() }.setCancelable(false).show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openShell() {
        failed = false
        val epoch = ++generation
        pageJob = SupervisorJob(lifecycleScope.coroutineContext.job)
        val scope = CoroutineScope(Dispatchers.Main.immediate + pageJob)
        try {
            val major = WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull()
            if ((major != null && major < 105) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                recovery(true); return
            }
            web = WebView(this)
            web.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
                domStorageEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setGeolocationEnabled(false)
                textZoom = (resources.configuration.fontScale * 100).toInt().coerceIn(85, 165)
            }
            web.setBackgroundColor(Color.TRANSPARENT)
            web.isSaveEnabled = false
            web.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            web.webViewClient = object : WebViewClientCompat() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val uri = request.url
                    if (request.method == "GET" && uri.scheme == "https" && uri.authority == WebViewAssetLoader.DEFAULT_DOMAIN && uri.path?.startsWith("/assets/") == true) {
                        loader.shouldInterceptRequest(uri)?.let { return it }
                    }
                    return WebResourceResponse("text/plain", "UTF-8", 403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (epoch == generation) recovery()
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(web,"JournalHost", setOf(ORIGIN)) { view, msg, origin, main, proxy ->
                if (!main || view !== web || epoch != generation || origin.toString().trimEnd('/') != ORIGIN) return@addWebMessageListener
                val raw = msg.data ?: return@addWebMessageListener
                if (raw.length > 2_500_000) return@addWebMessageListener
                scope.launch {
                    val request = try {
                        if (raw.length < 8192) JSONObject(raw) else withContext(Dispatchers.Default) { JSONObject(raw) }
                    } catch (_: Exception) { return@launch }
                    val id = request.optInt("id", -1)
                    if (id < 1 || epoch != generation) return@launch
                    val reply = JSONObject().put("id", id)
                    try {
                        val result = route(request.getString("method"), request.optJSONObject("args") ?: JSONObject())
                        reply.put("value", result ?: JSONObject.NULL)
                    } catch (e: CancellationException) {
                        if (!isActive) throw e
                        reply.put("error", "操作已取消")
                    } catch (e: Exception) {
                        val detail = when (e) {
                            is IllegalArgumentException, is dev.wboat.betterinputbox.media.AttachmentException -> e.message?.takeIf { it.length <= 150 && it.any { c -> c in '\u4e00'..'\u9fff' } }
                            is SecurityException -> "没有访问权限，请检查系统设置"
                            is android.content.ActivityNotFoundException -> "此设备没有可用的应用处理该操作"
                            is android.database.sqlite.SQLiteFullException -> "存储空间不足，请腾出空间后重试"
                            else -> null
                        }
                        reply.put("error", detail ?: "操作未完成，请检查后重试")
                    }
                    val encoded = withContext(Dispatchers.Default) { reply.toString() }
                    if (epoch == generation && !isDestroyed) {
                        // Bound each WebView IPC message, including photos and multi-year journals.
                        try {
                            if (encoded.length <= 110_000) proxy.postMessage(encoded)
                            else {
                                var i = 0
                                while (i < encoded.length) {
                                    var j = minOf(encoded.length, i + 100_000)
                                    if (encoded[j - 1].isHighSurrogate()) j--
                                    proxy.postMessage(JSONObject().put("id", id).put("part", encoded.substring(i,j)).put("last",j == encoded.length).toString())
                                    i = j
                                    yield()
                                }
                            }
                        } catch (_: RuntimeException) { if (epoch == generation) recovery() }
                    }
                }
            }
            host.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            web.loadUrl(START)
            scope.launch { delay(15_000); if (!ready && epoch == generation) recovery() }
        } catch (_: RuntimeException) { recovery(true) }
    }

    private suspend fun route(method: String, p: JSONObject): Any? = when {
        method == "ready" -> { ready = true; channel }
        method == "guard" -> {
            if (p.getBoolean("value")) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            true
        }
        method == "tone" -> { tone(p.optBoolean("dark")); true }
        method == "haptic" -> web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        method == "pick" -> {
            check(choice == null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            val deferred = CompletableDeferred<List<Uri>>()
            choice = deferred
            try {
                picker.launch(arrayOf(if (p.optBoolean("images")) "image/*" else "*/*"))
                data.stage(deferred.await())
            } finally { if (choice === deferred) choice = null }
        }
        method == "permission" -> {
            val names = when (p.getString("kind")) {
                "alerts" -> if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                "calendar" -> arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                else -> throw IllegalArgumentException("未知权限")
            }
            if (names.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) true else {
                check(grant == null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                val answer = CompletableDeferred<Boolean>()
                grant = answer
                try { permissions.launch(names); answer.await() } finally { if (grant === answer) grant = null }
            }
        }
        method == "system" -> {
            val pkg = Uri.fromParts("package",packageName,null)
            val target = when (p.getString("kind")) {
                "app" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
                "exact" -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)
                "alerts" -> {
                    val key = p.optString("channel")
                    val i = if (key in listOf("today","due")) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID,key)
                        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    i.putExtra(Settings.EXTRA_APP_PACKAGE,packageName)
                }
                else -> throw IllegalArgumentException("未知设置项")
            }
            try { startActivity(target) } catch (_: RuntimeException) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,pkg)) }
            true
        }
        method.startsWith("calendar.") -> calendar.run(method,p)
        method.startsWith("alerts.") -> alerts.run(method,p)
        method.startsWith("model.") -> model.run(method,p)
        method in listOf("thumb","file","link","copy") -> media.run(method,p)
        else -> data.run(method,p)
    }
}
