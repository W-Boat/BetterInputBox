@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.wboat.betterinputbox

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

val weatherColors = linkedMapOf("晴" to Color(0xFFFFC363),"多云" to Color(0xFF9ABED2),
    "阴" to Color(0xFFA9AEB3),"细雨" to Color(0xFF76ADA2),"大雨" to Color(0xFF648CA6),
    "雾" to Color(0xFFC8BDAA),"雪" to Color(0xFFC1DDEB))

@Composable
fun Today(vm: BookModel,s: Snapshot) {
    val list=rememberLazyListState()
    val entries=remember(s) { s.entries.filter { it.day==s.today } }
    val tasks=s.todos.filter { it.day==s.today && !it.archived }
    val previous=s.todos.filter { it.day==s.today.minusDays(1) && !it.done && !it.archived }
    var showPrevious by remember { mutableStateOf(false) }
    var showSky by remember { mutableStateOf(false) }
    val sky=s.skies[s.today] ?: Weather(null,null,"")
    val focus=LocalFocusManager.current
    var jump by remember { mutableIntStateOf(vm.scroll) }
    LaunchedEffect(vm.scroll) {
        if (jump!=vm.scroll) {
            jump=vm.scroll
            withFrameNanos { }
            if(list.layoutInfo.totalItemsCount>0) list.scrollToItem(list.layoutInfo.totalItemsCount-1)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            TextButton("以前",{vm.selected=null;vm.go(Page.History)},colors=ButtonDefaults.textButtonColors(color=Color.Transparent,textColor=MiuixTheme.colorScheme.primary))
            Spacer(Modifier.weight(1f))
            TextButton("日历",{vm.go(Page.Calendar())},colors=ButtonDefaults.textButtonColors(color=Color.Transparent,textColor=MiuixTheme.colorScheme.onSurface))
            IconButton(onClick={vm.go(Page.Search)},modifier=Modifier.size(48.dp)) { Icon(MiuixIcons.Regular.Search,"查找",Modifier.size(25.dp)) }
            IconButton(onClick={vm.go(Page.Settings)},modifier=Modifier.size(48.dp)) { Icon(MiuixIcons.Regular.Settings,"设置",Modifier.size(25.dp)) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list, contentPadding=PaddingValues(bottom=18.dp)) {
            item(key="day") {
                val ink=weatherColors[sky.evening ?: sky.morning] ?: MiuixTheme.colorScheme.surface
                val shade by animateColorAsState(lerp(MiuixTheme.colorScheme.surface,ink,.28f),label="心情")
                Column(Modifier.fillMaxWidth().background(shade).padding(start=22.dp,end=18.dp,top=16.dp,bottom=18.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(s.today.format(DateTimeFormatter.ofPattern("M 月 d 日",Locale.CHINA)),Modifier.weight(1f),fontSize=32.sp,fontWeight=FontWeight.Medium,fontFamily=FontFamily.Serif)
                        TextButton(listOfNotNull(sky.morning,sky.evening).joinToString("转").ifBlank {"心情天气"},{showSky=true},colors=ButtonDefaults.textButtonColors(color=Color.Transparent,textColor=MiuixTheme.colorScheme.primary))
                    }
                    if(tasks.isNotEmpty()) DaySentence(tasks,false,{vm.execute {done(it.id,!it.done)}},{vm.go(Page.Edit(it))})
                    else Text(s.today.format(DateTimeFormatter.ofPattern("EEEE",Locale.CHINA)),color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            if (previous.isNotEmpty()) item(key="yesterday") {
                BasicComponent(title=if(showPrevious) "收起昨天的事" else "昨天还惦记的事 · ${previous.size}",onClick={showPrevious=!showPrevious})
                if(showPrevious) previous.forEach { t ->
                    Row(Modifier.padding(horizontal=22.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(t.title,Modifier.weight(1f)); TextButton("带到今天",{vm.execute{ carry(t,true) }}); Spacer(Modifier.width(6.dp)); TextButton("放下",{vm.execute{carry(t,false)}})
                    }
                }
            }
            items(entries,key={"entry${it.id}"}) { EntryLine(it) { vm.go(Page.Detail(it.id)) } }
            if(sky.last.isNotBlank()) item { Text(sky.last,Modifier.padding(24.dp),fontSize=19.sp,lineHeight=30.sp,fontFamily=FontFamily.Serif) }
            if(entries.isEmpty() && tasks.isEmpty() && s.entries.isEmpty() && s.words.isEmpty() && s.pending.isEmpty()) item {
                Text("可以先写「快递 电话 洗」。\n想记一段话，直接写下来就好。",Modifier.padding(start=24.dp,top=26.dp),style=MiuixTheme.textStyles.body1,lineHeight=28.sp,color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        if(s.pending.isNotEmpty()) {
            if(vm.asking) {
                BackHandler { vm.asking=false; focus.clearFocus() }
                WordQuestions(vm,s.pending)
            } else TextButton("接着确认 ${s.pending.size} 个词",{vm.asking=true},modifier=Modifier.padding(horizontal=12.dp))
        }
        Composer(vm)
    }
    if (showSky) WeatherDialog(sky,{showSky=false}) { result -> vm.execute {this.sky(s.today,result); showSky=false} }
}

@Composable
fun DaySentence(input: List<Todo>, past: Boolean, toggle: (Todo)->Unit, edit: (Todo)->Unit, enabled: Boolean=true) {
    if(input.isEmpty()) return
    var expanded by remember {mutableStateOf(false)}
    val items=if(expanded) input.sortedBy {it.must} else input.sortedWith(compareBy<Todo>{it.done}.thenBy{it.must})
    val font = MiuixTheme.textStyles.title2.copy(fontFamily=FontFamily.Serif,fontSize=23.sp,lineHeight=37.sp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=6.dp)) {
        val limit=if(expanded) Dp.Infinity else with(androidx.compose.ui.platform.LocalDensity.current){ 111.sp.toDp() }
        Column {
            FlowRow(Modifier.fillMaxWidth().heightIn(max=limit).clipToBoundsCompat(),maxLines=if(expanded) Int.MAX_VALUE else 3) {
                items.forEachIndexed { i,t ->
                    val prefix=when {
                        i==0 && t.must -> if(past) "那天别忘了" else "今天别忘了"
                        i==0 -> if(past) "那天想" else "今天想"
                        items[i-1].must==t.must -> "、"
                        t.must -> "，别忘了"
                        else -> "，还想"
                    }
                    Text(prefix,style=font)
                    Text((t.due?.whenText()?.plus(" ") ?: "")+t.title,
                        Modifier.combinedClickable(enabled=enabled,onClickLabel=if(t.done) "撤销完成" else "标为完成",onLongClickLabel="编辑事项",onLongClick={edit(t)},onClick={toggle(t)}),
                        style=font,fontWeight=FontWeight.SemiBold,textDecoration=if(t.done) TextDecoration.LineThrough else TextDecoration.None,
                        color=if (t.done) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary)
                }
                Text("。",style=font)
            }
            val length = items.sumOf { it.title.length + if(it.due!=null) 5 else 1 } + 6
            val clipped = length*23f*androidx.compose.ui.platform.LocalDensity.current.fontScale > maxWidth.value*1.6f || items.size>3
            if (clipped || expanded) TextButton(if(expanded) "收起" else "展开全部事项",{expanded=!expanded})
        }
    }
}

private fun Modifier.clipToBoundsCompat() = clip(androidx.compose.ui.graphics.RectangleShape)

@Composable
fun EntryLine(e: Entry, showDate: Boolean=false, click: ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=click).padding(horizontal=22.dp,vertical=13.dp),horizontalArrangement=Arrangement.spacedBy(13.dp)) {
        Text(e.time.whenText(if(showDate) "MM/dd" else "HH:mm"),style=MiuixTheme.textStyles.body2,color=MiuixTheme.colorScheme.onSurfaceVariantSummary,modifier=Modifier.padding(top=3.dp))
        Column(Modifier.weight(1f)) {
            if(e.hidden) Text(if(e.expires!=null) "临时私密记录" else "私密记录",color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            else {
                Text(e.text.ifBlank { e.files.firstOrNull()?.name.orEmpty() },maxLines=4,overflow=TextOverflow.Ellipsis,fontSize=17.sp,lineHeight=26.sp)
                val meta=listOfNotNull(e.tag.takeIf { it.isNotBlank() },if(e.files.isNotEmpty()) "${e.files.size} 个附件" else null,if(e.parent!=null) "有原文" else null).joinToString(" · ")
                if(meta.isNotBlank()) Text(meta,style=MiuixTheme.textStyles.footnote1,color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun Composer(vm:BookModel) {
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { result -> vm.attachments=(vm.attachments+result).distinct() }
    var menu by remember {mutableStateOf(false)}
    val requester=remember {FocusRequester()}
    Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp)) {
        if(vm.asNote || vm.attachments.isNotEmpty() || vm.parent!=null) Row(verticalAlignment=Alignment.CenterVertically) {
            val label=when {
                vm.parent!=null -> "关联原文"
                vm.attachments.isNotEmpty() -> "已选 ${vm.attachments.size} 个附件"
                else -> "本次保留原文"
            }
            Text(label,Modifier.weight(1f).padding(start=12.dp),color=MiuixTheme.colorScheme.primary)
            TextButton("取消",enabled=!vm.sending,onClick={vm.attachments=emptyList();vm.asNote=false;vm.parent=null})
        }
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Box {
                IconButton(enabled=!vm.sending,onClick={menu=true},modifier=Modifier.size(46.dp)) {Icon(MiuixIcons.Regular.Add,"更多输入方式",Modifier.size(28.dp))}
                WindowBottomSheet(show=menu,onDismissRequest={menu=false}) {
                    Column {
                        BasicComponent(title="图片或文件",onClick={ menu=false;launcher.launch(arrayOf("*/*")) })
                        BasicComponent(title="本次保留原文",onClick={menu=false; vm.asNote=true; requester.requestFocus()})
                        BasicComponent(title="添加事项或提醒",onClick={menu=false;vm.go(Page.Edit())})
                        BasicComponent(title="新建日程",onClick={menu=false;vm.go(Page.Calendar(title=""))})
                    }
                }
            }
            TextField(value=vm.input,onValueChange={vm.input=it},modifier=Modifier.weight(1f).focusRequester(requester).testTag("composer"),
                label=if(vm.asNote) "写下原文" else "写点什么…",useLabelAsPlaceholder=true,cornerRadius=22.dp,maxLines=4,readOnly=vm.sending)
            val active=!vm.sending && (vm.input.isNotBlank() || vm.attachments.isNotEmpty())
            IconButton(onClick={vm.send()},enabled=active,modifier=Modifier.size(48.dp),cornerRadius=23.dp,
                backgroundColor=if(active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer) {
                if(vm.sending) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp) else Icon(MiuixIcons.Regular.Send,"发送",Modifier.size(24.dp),tint=if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.disabledOnSurface)
            }
        }
    }
    WindowDialog(show=vm.sensitive,onDismissRequest={vm.sensitive=false},title="内容可能含有凭证",
        summary="建议先移除密码或密钥。私密记录会隐藏预览，保存在应用本地，不发送给模型。") {
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton("返回修改",{vm.sensitive=false},Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColorsPrimary())
            if(vm.attachments.isEmpty()) TextButton("临时保存 30 分钟",{vm.send(true,true)},Modifier.fillMaxWidth())
            TextButton("仅在本机私密保存",{vm.send(true,false)},Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun WordQuestions(vm: BookModel,rows: List<Pending>) {
    val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    Column(Modifier.fillMaxWidth().heightIn(max=(height*.40f).dp).padding(horizontal=16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("这些词以后这样记吗？",Modifier.weight(1f),style=MiuixTheme.textStyles.headline1)
            if(vm.thinking>0) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
            TextButton("稍后",{vm.asking=false},colors=ButtonDefaults.textButtonColors(color=Color.Transparent))
        }
        LazyColumn(Modifier.weight(1f,fill=false),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            items(rows,key={it.token}) {p ->
                val current=vm.meaning(p)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    TextField(value=current.title,onValueChange={vm.change(p,current.copy(title=it.take(90)))},
                        label=p.token+if(p.amount>1) " × ${p.amount}" else "",enabled=!current.onlyCount,
                        singleLine=true,modifier=Modifier.weight(1f).testTag("meaning-${p.token}"))
                    Row(Modifier.clickable{vm.change(p,current.copy(onlyCount=!current.onlyCount))}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(ToggleableState(current.onlyCount),onClick=null);Text("只计次",style=MiuixTheme.textStyles.body2)
                    }
                    IconButton(onClick={ vm.execute {keepAsNote(p.token);vm.meanings.remove(p.token)} }) {Icon(MiuixIcons.Regular.Notes,"将${p.token}保留为原文",Modifier.size(23.dp))}
                }
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton("模型设置",{vm.go(Page.Models)},colors=ButtonDefaults.textButtonColors(color=Color.Transparent))
            TextButton("确认并记住",{vm.resolve(rows)},colors=ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun WeatherDialog(sky: Weather,close: ()->Unit,save:(Weather)->Unit) {
    var morning by remember { mutableStateOf(sky.morning) }; var evening by remember { mutableStateOf(sky.evening) }
    var last by remember {mutableStateOf(sky.last)}
    WindowDialog(show=true,onDismissRequest=close,title="今天的心情") {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            for ((time,selected) in listOf("早上" to morning,"晚上" to evening)) {
                Text(time,style=MiuixTheme.textStyles.headline1)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    weatherColors.keys.forEach { name -> TextButton(name,{
                        val next=if(selected==name) null else name
                        if(time=="早上") morning=next else evening=next
                    },minWidth=48.dp,insideMargin=PaddingValues(8.dp),colors=if(selected==name) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()) }
                }
            }
            TextField(last,{last=it},label="睡前留一句",maxLines=5)
            TextButton("保存",{save(Weather(morning,evening,last))},Modifier.fillMaxWidth(),enabled=!Rules.sensitive(last),colors=ButtonDefaults.textButtonColorsPrimary())
        }
    }
}
