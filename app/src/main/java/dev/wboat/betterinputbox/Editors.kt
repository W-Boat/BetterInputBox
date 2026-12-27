@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.wboat.betterinputbox

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.wboat.betterinputbox.notify.alertAccess
import dev.wboat.betterinputbox.notify.alertPreferences
import dev.wboat.betterinputbox.notify.options
import dev.wboat.betterinputbox.ai.ModelApi
import dev.wboat.betterinputbox.media.AttachmentList
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
fun TaskEditor(vm: BookModel, s: Snapshot, page: Page.Edit) {
    val context=LocalContext.current
    val t=page.task
    val source=page.source ?: s.entries.find { it.id==t?.source }
    var title by page::title
    var must by page::must
    var due by page::due
    val canRemind = remember(context,due) { context.alertAccess().let { it.enabled && !it.dueBlocked } && context.alertPreferences().options().reminders }
    var erase by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    val valid=title.isNotBlank() && !Rules.sensitive(title) && !busy
    Column(Modifier.fillMaxSize()) {
        Header(if(t==null) "添加事项" else "编辑事项",vm::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            TextField(title,{title=it.take(180)},label="事项",modifier=Modifier.fillMaxWidth(),maxLines=4)
            if(Rules.sensitive(title)) Text("事项可能出现在通知里，请移除敏感内容。",color=MiuixTheme.colorScheme.error)
            TabRow(listOf("想做","别忘"),if(must)1 else 0,{must=it==1})
            BasicComponent(title="提醒时间",summary=due?.whenText("yyyy 年 M 月 d 日  HH:mm") ?: "不提醒",onClick={
                val init=due?.let {Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())} ?: ZonedDateTime.now().plusHours(1)
                DatePickerDialog(context,{_,y,m,d ->
                    TimePickerDialog(context,{_,h,min ->
                        val time=LocalDate.of(y,m+1,d).atTime(h,min).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        if(time>System.currentTimeMillis()) due=time else vm.info("请选择将来的时间")
                    },init.hour,init.minute,true).show()
                },init.year,init.monthValue-1,init.dayOfMonth).show()
            },endActions={if(due!=null) TextButton("清除",{due=null})})
            if(due!=null && !canRemind) {
                BasicComponent(title="开启到时提醒",summary="当前设置无法送达这条提醒",onClick={vm.go(Page.Alerts)})
            }
            if(source!=null) BasicComponent(title="查看来源",summary=if(source.hidden) "私密记录" else source.heading,onClick={vm.go(Page.Detail(source.id))})
            if(t?.word!=null) Text("来自简写「${t.word}」",color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if(t!=null) {
                TextButton(if(t.done) "撤销完成" else "标记完成",{vm.execute{ done(t.id,!t.done);vm.back() }},Modifier.fillMaxWidth())
                TextButton("删除事项",{erase=true},Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColors(textColor=MiuixTheme.colorScheme.error))
            }
            TextButton("另存到系统日历",{
                val date=due?.let {Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()} ?: LocalDate.now()
                vm.go(Page.Calendar(date,title.trim(),due))
            },Modifier.fillMaxWidth(),enabled=valid)
        }
        TextButton("保存事项",{
            busy=true
            vm.execute {
                try {
                    saveTodo(t?.id,title,must,due,source?.id,t?.word)
                    if(vm.pages.last()===page) vm.back()
                    if(due!=null && !canRemind) vm.info("事项已保存，提醒尚未开启","去设置"){vm.go(Page.Alerts)}
                } finally {busy=false}
            }
        },Modifier.fillMaxWidth().padding(20.dp),enabled=valid,colors=ButtonDefaults.textButtonColorsPrimary())
    }
    WindowDialog(show=erase,title="删除这件事？",summary="关联的原文和已单独保存的日程仍会保留。",onDismissRequest={erase=false}) {
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            TextButton("取消",{erase=false},Modifier.weight(1f))
            TextButton("删除",{vm.execute {deleteTask(t!!.id);vm.back()}},Modifier.weight(1f),colors=ButtonDefaults.textButtonColors(textColor=MiuixTheme.colorScheme.error))
        }
    }
}

@Composable
fun Detail(vm:BookModel,s:Snapshot,id:Long) {
    val e=s.entries.find {it.id==id}
    if(e==null) {Column { Header("记录",vm::back); Text("已删除或过期",Modifier.padding(22.dp)) };return}
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var editing by remember {mutableStateOf(false)}
    var body by remember(e.text) {mutableStateOf(e.text)}
    var topic by remember(e.topic) {mutableStateOf(e.topic)}
    var choose by remember {mutableStateOf(false)}
    var tag by remember(e.tag) {mutableStateOf(e.tag)}
    var hidden by remember(e.hidden) {mutableStateOf(e.hidden)}
    var erase by remember {mutableStateOf(false)}
    var ask by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    val linked=s.entries.filter {it.parent==id || it.id==e.parent}
    val url=remember(e.text) { Regex("https?://[^\\s<>\"，。]+",RegexOption.IGNORE_CASE).find(e.text)?.value
        ?: e.text.trim().takeIf {it.matches(Regex("[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(/\\S*)?"))}?.let {"https://$it"} }
    Column(Modifier.fillMaxSize()) {
        Header(if(editing) "编辑记录" else e.topic.label,vm::back) {
            if(!editing) TextButton("编辑",{editing=true})
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(15.dp)) {
            Text(e.time.whenText("yyyy 年 M 月 d 日  HH:mm")+(e.expires?.let{"  ·  ${it.whenText()} 后清除"} ?: ""),style=MiuixTheme.textStyles.body2,color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if(editing) {
                TextField(body,{body=it},label="正文",modifier=Modifier.fillMaxWidth(),minLines=3,maxLines=12)
                TextField(tag,{tag=it.take(120)},label="课程、项目或出处",modifier=Modifier.fillMaxWidth())
                BasicComponent(title="主题",summary=topic.label,onClick={choose=true})
                BasicComponent(title="私密记录",summary="隐藏预览，不进入普通搜索和模型请求",endActions={Switch(hidden,{hidden=it})})
                TextButton("保存",{vm.execute{updateEntry(e.copy(text=body,tag=tag.trim(),topic=topic,hidden=hidden));editing=false}},Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColorsPrimary())
                TextButton("删除记录",{erase=true},Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColors(textColor=MiuixTheme.colorScheme.error))
            } else {
                if(e.tag.isNotEmpty()) Text(e.tag,color=MiuixTheme.colorScheme.primary)
                if(e.text.isNotEmpty()) SelectionContainer {
                    Text(e.text,lineHeight=28.sp,fontSize=if(e.topic==Topic.TECH)16.sp else 18.sp,fontFamily=if(e.topic==Topic.TECH) FontFamily.Monospace else FontFamily.Default)
                }
                if(e.files.isNotEmpty()) AttachmentList(e.files)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(e.text.isNotEmpty()) TextButton("复制",{
                        val clip=ClipData.newPlainText("记录",e.text)
                        if(e.hidden) clip.description.extras=android.os.PersistableBundle().apply {putBoolean("android.content.extra.IS_SENSITIVE",true)}
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                        vm.info("已复制")
                    })
                    if(url!=null && !e.hidden) TextButton("打开链接",{
                        runCatching {context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))}.onFailure{vm.info("没有可打开此链接的应用")}
                    })
                    if(!e.hidden) {
                        TextButton("转为事项",{vm.go(Page.Edit(source=e))})
                        TextButton("存入日历",{vm.go(Page.Calendar(title=e.heading))})
                        TextButton("追加",{vm.write(e,false)})
                        if(e.text.isNotEmpty()) {
                            TextButton("改写副本",{vm.write(e,true)})
                            if(e.day==s.today && e.text.length<=300) TextButton("用作收尾",{vm.execute {
                                val previous=s.skies[e.day] ?: Weather(null,null,"")
                                sky(e.day,previous.copy(last=e.text));vm.info("已放到今天结尾")
                            }})
                            if(!Rules.sensitive(e.text)) TextButton(if(busy) "正在询问…" else "问模型",{ask=true},enabled=!busy)
                        }
                    }
                }
                error?.let {Text(it,color=MiuixTheme.colorScheme.error)}
                linked.forEach {other -> BasicComponent(title=if(other.id==e.parent) "原文" else "后续记录",summary=if(other.hidden) "私密记录" else other.heading,onClick={vm.go(Page.Detail(other.id))})}
                s.todos.filter{it.source==id}.forEach { t -> BasicComponent(title=t.title,summary=if(t.done) "已完成" else "事项",onClick={vm.go(Page.Edit(t))}) }
            }
        }
    }
    WindowBottomSheet(show=choose,title="主题",onDismissRequest={choose=false}) {
        Column(Modifier.heightIn(max=430.dp).verticalScroll(rememberScrollState())) {
            Topic.entries.filter{it!=Topic.WORDS}.forEach { value ->
                BasicComponent(title=value.label,onClick={topic=value; if(value in listOf(Topic.PRIVATE,Topic.DIARY,Topic.CHAT)) hidden=true;choose=false})
            }
        }
    }
    WindowDialog(show=ask,title="把这段正文发给模型？",summary="使用已启用的服务，不发送附件、其他记录或日程。回答会作为后续记录保存。",onDismissRequest={ask=false}) {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton("模型设置",{ask=false;vm.go(Page.Models)},Modifier.weight(1f))
            TextButton("发送",{
                ask=false;busy=true;error=null
                scope.launch {
                    try {
                        val answer=ModelApi.ask(context,e.text)
                        if(Rules.sensitive(answer)) error="返回内容可能包含敏感信息，未保存。"
                        else vm.db.capture(answer,plain=true,parent=id)
                    } catch(t:CancellationException) {throw t}
                    catch(t:Exception) {error=if(t is dev.wboat.betterinputbox.ai.ModelError) t.message else "请求或保存失败，请检查设置后重试"}
                    finally {busy=false}
                }
            },Modifier.weight(1f),colors=ButtonDefaults.textButtonColorsPrimary())
        }
    }
    WindowDialog(show=erase,title="删除这条记录和附件？",summary="已创建的事项和后续记录仍会保留。",onDismissRequest={erase=false}) {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton("取消",{erase=false},Modifier.weight(1f))
            TextButton("删除",{vm.execute {remove(e);vm.back()}},Modifier.weight(1f),colors=ButtonDefaults.textButtonColors(textColor=MiuixTheme.colorScheme.error))
        }
    }
}
