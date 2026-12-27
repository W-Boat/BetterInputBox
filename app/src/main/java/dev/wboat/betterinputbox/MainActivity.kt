package dev.wboat.betterinputbox

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.*
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wboat.betterinputbox.ai.ModelApi
import dev.wboat.betterinputbox.ai.ModelSettings
import dev.wboat.betterinputbox.calendar.CalendarScreen
import dev.wboat.betterinputbox.media.Incoming
import dev.wboat.betterinputbox.media.MediaFiles
import dev.wboat.betterinputbox.notify.NotificationSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

sealed interface Page {
    data object Home : Page
    data object History : Page
    data object Search : Page
    data object Settings : Page
    data object Models : Page
    data object Alerts : Page
    data class Calendar(val day: LocalDate = LocalDate.now(),val title: String? = null,val start: Long? = null) : Page
    data class Detail(val id: Long) : Page
    // Keep the unsaved draft while the user visits permission settings or a linked record.
    class Edit(val task: Todo? = null,val source: Entry? = null) : Page {
        var title by mutableStateOf(task?.title ?: source?.takeUnless { it.hidden }?.heading.orEmpty())
        var must by mutableStateOf(task?.must ?: true)
        var due by mutableStateOf(task?.due)
    }
}

fun Long.whenText(pattern: String = "HH:mm"): String = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))

class MainActivity : ComponentActivity() {
    private val vm by viewModels<BookModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT>=29) window.isNavigationBarContrastEnforced=false
        if (savedInstanceState == null) receive(intent)
        setContent { BookApp(vm) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); receive(intent) }
    private fun receive(intent: Intent) { MediaFiles.incoming(intent)?.let(vm::incoming) }
}

data class Message(val text: String,val label: String? = null,val action: () -> Unit = {})
class BookModel(app: Application) : AndroidViewModel(app) {
    val db = Journal.of(app)
    val pages = mutableStateListOf<Page>(Page.Home)
    val feedback = Channel<Message>(Channel.BUFFERED)
    var input by mutableStateOf("")
    var attachments by mutableStateOf<List<Uri>>(emptyList())
    var asNote by mutableStateOf(false)
    var parent by mutableStateOf<Long?>(null)
    var sensitive by mutableStateOf(false)
    var sending by mutableStateOf(false)
    var asking by mutableStateOf(false)
    var thinking by mutableIntStateOf(0)
    var loadError by mutableStateOf(false)
    var selected by mutableStateOf<LocalDate?>(null)
    var filter by mutableStateOf("全部")
    var query by mutableStateOf("")
    val meanings = mutableStateMapOf<String,Meaning>()
    private val pendingShares = ArrayDeque<Incoming>()
    private var request = UUID.randomUUID().toString()
    var scroll by mutableIntStateOf(0)
    var scrollToNote = false
    fun go(page: Page) { if (pages.last() != page) pages.add(page) }
    fun back() { if (pages.size > 1) pages.removeAt(pages.lastIndex) }
    fun home() { while (pages.size > 1) back() }
    fun info(text: String,label: String? = null,action: () -> Unit = {}) { feedback.trySend(Message(text,label,action)) }
    fun execute(block: suspend Journal.() -> Unit) = viewModelScope.launch {
        try { db.block() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { info(if (e is IllegalArgumentException) e.message ?: "请检查内容" else "操作未完成，请检查可用空间后重试") }
    }
    suspend fun refresh() {
        try { db.refresh(); loadError = false } catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadError = true }
    }
    fun incoming(value: Incoming) {
        if (sending || input.isNotEmpty() || attachments.isNotEmpty()) {
            pendingShares.add(value); info("已保留新分享，处理完当前输入后显示"); return
        }
        home(); input = value.text; attachments = value.uris; asNote = true
    }
    fun write(e: Entry, copy: Boolean) {
        if (input.isNotBlank() || sending || attachments.isNotEmpty()) { info("请先处理输入框中的内容"); return }
        parent = e.id; input = if (copy) e.text else ""; asNote = true; home()
    }
    fun clear() {
        input=""; attachments=emptyList(); parent=null; asNote=false; sensitive=false; request=UUID.randomUUID().toString()
        pendingShares.removeFirstOrNull()?.let(::incoming)
    }
    fun send(privateEntry: Boolean = false, temporary: Boolean = false) {
        if (sending || (input.isBlank() && attachments.isEmpty())) return
        val text = input
        if (!privateEntry && Rules.sensitive(text)) { sensitive=true; return }
        sensitive=false; sending=true
        viewModelScope.launch {
            try {
                val files = MediaFiles.importAll(getApplication(),attachments)
                val receipt = try {
                    db.capture(text,files,asNote,privateEntry,temporary,parent,request)
                } catch(e: Exception) {
                    if (e !is CancellationException) withContext(Dispatchers.IO) { MediaFiles.delete(getApplication(),files) }
                    if (!privateEntry && files.any { Rules.sensitive(it.name) }) sensitive=true
                    throw e
                }
                sending=false; clear()
                if (receipt.original || receipt.counted==0) {
                    scrollToNote=receipt.original
                    scroll++
                }
                val reused = receipt.reused
                if (receipt.ask.isNotEmpty()) { asking=true; suggest(receipt.ask) }
                if (reused!=null) info("已有一件未完成的事", "另建一件") {
                    db.state.value?.todos?.find { it.id==reused }?.let { t -> execute { saveTodo(null,t.title,t.must,null,word=t.word) } }
                } else if (receipt.counted>0) info("已计 ${receipt.counted} 次")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                info(when (e) {
                    is java.io.IOException, is IllegalArgumentException -> e.message ?: "保存失败，请重试"
                    else -> "未能保存，已保留输入，请检查存储空间"
                })
            } finally { sending=false }
        }
    }
    fun suggest(words: List<String>) {
        if (words.isEmpty()) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            if (!withContext(Dispatchers.IO) { runCatching { ModelApi.enabled(app) }.getOrDefault(false) }) return@launch
            thinking++
            try {
                val result = ModelApi.suggest(app,words)
                for ((key,title) in result) {
                    if (key !in words || key in meanings || Rules.sensitive(title)) continue
                    val p = db.state.value?.pending?.find { it.token==key } ?: continue
                    if (p.onlyCount || (p.draft.isNotBlank() && p.draft!=Rules.hints[key])) continue
                    db.draft(key,Meaning(title,false))
                }
            } catch(e: CancellationException) { throw e }
            catch (_: Exception) { info("模型暂时不可用，仍可自己填写含义") }
            finally { thinking-- }
        }
    }
    fun change(p: Pending, m: Meaning) {
        meanings[p.token]=m
        execute { draft(p.token,m) }
    }
    fun meaning(p: Pending) = meanings[p.token] ?: Meaning(p.draft,p.onlyCount)
    fun resolve(rows: List<Pending>) {
        val picked = rows.associate { it.token to meaning(it) }.filterValues { it.onlyCount || it.title.isNotBlank() }
        if (picked.isEmpty()) { info("填写一个含义，或选只计次"); return }
        execute {
            resolve(picked)
            picked.keys.forEach { meanings.remove(it) }
            asking = !state.value?.pending.isNullOrEmpty()
            if(picked.values.any { !it.onlyCount }) { scrollToNote=false; scroll++ }
        }
    }
}

private val Light = lightColorScheme(primary=Color(0xFF14695F), onPrimary=Color.White,
    surface=Color(0xFFFBF8F1), background=Color(0xFFFBF8F1), onSurface=Color(0xFF251F19), onBackground=Color(0xFF251F19),
    secondaryContainer=Color(0xFFEBEEE8),onSecondaryContainer=Color(0xFF4E645E))
private val Dark = darkColorScheme(primary=Color(0xFF86D5C6),onPrimary=Color(0xFF093E37),
    surface=Color(0xFF121D1B),background=Color(0xFF121D1B),onSurface=Color(0xFFE4EFE9),onBackground=Color(0xFFE4EFE9))

@Composable
private fun BookApp(vm: BookModel) {
    val snap by vm.db.state.collectAsStateWithLifecycle()
    val page=vm.pages.last()
    val window=LocalActivity.current?.window
    val protect=page==Page.Models || vm.sensitive ||
        (page is Page.Detail && snap?.entries?.any {it.id==page.id && it.hidden}==true)
    DisposableEffect(window,protect) {
        if(protect) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if(protect) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val snackbar=remember { SnackbarHostState() }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    BackHandler(enabled=page!=Page.Home) { vm.back() }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                vm.refresh()
                val now=System.currentTimeMillis()
                val s=vm.db.state.value
                val expire=s?.entries?.mapNotNull { it.expires }?.minOrNull() ?: Long.MAX_VALUE
                delay((minOf(expire,nextBoundary(now,s?.hour ?: 4)) - now).coerceIn(500L,60_000L))
            }
        }
    }
    LaunchedEffect(Unit) {
        for (message in vm.feedback) {
            if (snackbar.showSnackbar(message.text,message.label,duration=SnackbarDuration.Short)==SnackbarResult.ActionPerformed) message.action()
        }
    }
    MiuixTheme(colors=if(isSystemInDarkTheme()) Dark else Light) {
        Surface(Modifier.fillMaxSize()) {
            if(page==Page.Home) snap?.let { data ->
                val today=data.todos.filter{it.day==data.today && !it.archived}
                DaySky(data.skies[data.today],today.count {it.done}.toFloat()/today.size.coerceAtLeast(1),vm.asking && data.pending.isNotEmpty())
            }
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(),contentAlignment=Alignment.TopCenter) {
                val data = snap
                Box(Modifier.widthIn(max=720.dp).fillMaxSize()) {
                    if(data==null) {
                        if (vm.loadError) Button(onClick={ vm.execute { vm.refresh() } }, modifier=Modifier.align(Alignment.Center)) { Text("重新读取记录") }
                        else CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else key(page) {
                        when(page) {
                            Page.Home -> Today(vm,data)
                            Page.History -> History(vm,data)
                            Page.Search -> SearchScreen(vm,data)
                            Page.Settings -> Settings(vm,data)
                            Page.Models -> ModelSettings(vm::back)
                            Page.Alerts -> NotificationSettings(vm::back)
                            is Page.Calendar -> CalendarScreen(page.day,page.title,page.start,vm::back)
                            is Page.Edit -> TaskEditor(vm,data,page)
                            is Page.Detail -> Detail(vm,data,page.id)
                        }
                    }
                    SnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).padding(bottom=if(page==Page.Home) 82.dp else 0.dp))
                }
            }
        }
    }
}

@Composable
fun Header(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    SmallTopAppBar(title=title, defaultWindowInsetsPadding=false, navigationIcon={
        IconButton(onClick=back) { Icon(MiuixIcons.Regular.Back,"返回",Modifier.size(26.dp)) }
    },actions=actions)
}

@Composable
fun Settings(vm: BookModel,s: Snapshot) {
    Column(Modifier.fillMaxSize()) {
        Header("设置",vm::back)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((name,page) in listOf("实时通知与提醒" to Page.Alerts,"模型服务" to Page.Models,"系统日历" to Page.Calendar())) {
                BasicComponent(title=name,onClick={vm.go(page)})
            }
            BasicComponent(title="简写与计次",onClick={ vm.filter="词义"; vm.query=""; vm.go(Page.Search) })
            var hours by remember { mutableStateOf(false) }
            BasicComponent(title="新的一天从 ${s.hour} 点开始",summary="已约定的提醒照原时间触发。",onClick={hours=true})
            if(hours) {
                var value by remember {mutableIntStateOf(s.hour)}
                WindowDialog(show=true,title="换日时间",onDismissRequest={hours=false}) {
                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                        NumberPicker(value,{value=it},Modifier.fillMaxWidth(),range=0..23,label={"$it 点"})
                        TextButton("保存",{vm.execute {setHour(value)};hours=false},Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColorsPrimary())
                    }
                }
            }
            Text("记录和附件保存在本机。卸载前请自行留存重要内容。私密记录隐藏预览，不能替代密码管理器。",Modifier.padding(24.dp),style=MiuixTheme.textStyles.body2,color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
