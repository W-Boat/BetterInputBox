@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.wboat.betterinputbox

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
fun History(vm: BookModel,s: Snapshot) {
    val date=vm.selected ?: s.today
    val month=YearMonth.from(date)
    val days=remember(s){ (s.entries.map{it.day} + s.todos.map{it.day} + s.skies.keys).toSet() }
    val tasks=s.todos.filter {it.day==date}
    val entries=s.entries.filter {it.day==date}
    val sky=s.skies[date]
    var addition by remember(date){mutableStateOf<String?>(null)}
    Column {
        Header("以前",vm::back) {
            TextButton("日程",{vm.go(Page.Calendar(date))},insideMargin=PaddingValues(8.dp))
            Spacer(Modifier.width(6.dp))
            TextButton("今天",{vm.home()},insideMargin=PaddingValues(8.dp))
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=40.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    IconButton(onClick={vm.selected=date.minusMonths(1)}){Icon(MiuixIcons.Regular.Back,"上个月",Modifier.size(22.dp))}
                    Text(date.format(DateTimeFormatter.ofPattern("yyyy 年 M 月")),style=MiuixTheme.textStyles.headline1)
                    IconButton(onClick={vm.selected=minOf(s.today,date.plusMonths(1))},enabled=month<YearMonth.from(s.today)){Icon(MiuixIcons.Regular.Back,"下个月",Modifier.size(22.dp).rotate(180f))}
                }
                Column(Modifier.padding(horizontal=14.dp)) {
                    Row { "一二三四五六日".forEach {Text(it.toString(),Modifier.weight(1f).padding(vertical=6.dp),textAlign=TextAlign.Center,color=MiuixTheme.colorScheme.onSurfaceVariantSummary,style=MiuixTheme.textStyles.footnote1)} }
                    val offset=month.atDay(1).dayOfWeek.value-1
                    repeat((offset+month.lengthOfMonth()+6)/7) { week ->
                        Row {
                            repeat(7) { weekDay ->
                                val n=week*7+weekDay+1-offset
                                if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                                else {
                                    val d=month.atDay(n)
                                    val w=s.skies[d]
                                    val palette=MiuixTheme.colorScheme
                                    val base=palette.surface
                                    val am=weatherColors[w?.morning] ?: weatherColors[w?.evening] ?: base
                                    val pm=weatherColors[w?.evening] ?: am
                                    val brush=Brush.verticalGradient(if(d==date) listOf(palette.primary,palette.primary) else listOf(lerp(base,am,.48f),lerp(base,pm,.48f)))
                                    Box(Modifier.weight(1f).padding(2.dp).height(40.dp).clip(RoundedCornerShape(10.dp)).background(brush).clickable(enabled=d<=s.today) {vm.selected=d},contentAlignment=Alignment.Center) {
                                        Text(n.toString(),fontWeight=if(d in days) FontWeight.Bold else FontWeight.Normal,color=when {
                                            d==date -> palette.onPrimary
                                            d in days -> palette.onSurface
                                            d>s.today -> palette.onSurface.copy(alpha=.24f)
                                            else -> palette.onSurface.copy(alpha=.56f)
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                val desc=listOfNotNull(sky?.morning,sky?.evening).joinToString("转")
                Row(Modifier.fillMaxWidth().padding(start=22.dp,top=18.dp,end=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(date.format(DateTimeFormatter.ofPattern("M 月 d 日"))+"  "+desc,Modifier.weight(1f),style=MiuixTheme.textStyles.headline1)
                    if(date<s.today) TextButton("追加回顾",{addition=""})
                }
                if (tasks.isNotEmpty()) Column(Modifier.padding(horizontal=22.dp)) {
                    DaySentence(tasks,date!=s.today,{ t->vm.execute {done(t.id,!t.done)} },{ vm.go(Page.Edit(it)) },date>=s.today.minusDays(1))
                }
                if(entries.isEmpty() && tasks.isEmpty() && sky==null) Text("这一天没有记录",Modifier.padding(22.dp),color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            items(entries,key={it.id}) {e->EntryLine(e){vm.go(Page.Detail(e.id))}}
            if(!sky?.last.isNullOrBlank()) item {Text(sky!!.last,Modifier.padding(22.dp),style=MiuixTheme.textStyles.headline1)}
        }
    }
    WindowDialog(show=addition!=null,onDismissRequest={addition=null},title="为 $date 追加回顾") {
        Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
            TextField(addition.orEmpty(),{addition=it},minLines=3,maxLines=7)
            TextButton("保存",enabled=!addition.isNullOrBlank() && !Rules.sensitive(addition.orEmpty()),onClick={
                val body=addition.orEmpty(); vm.execute { appendReflection(date,body); addition=null }
            },modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
fun SearchScreen(vm: BookModel,s: Snapshot) {
    var topic by remember { mutableStateOf<Topic?>(null) }
    var choose by remember { mutableStateOf(false) }
    var word by remember { mutableStateOf<Word?>(null) }
    val q=vm.query.trim()
    val filter=vm.filter
    val matches=remember(q,filter,topic,s) {
        s.entries.asReversed().filter { e ->
            val allowed=if(filter=="私密") e.hidden && (q.isBlank() || e.day.toString().contains(q))
            else !e.hidden && (e.text.contains(q,true) || e.day.toString().contains(q) || e.tag.contains(q,true) ||
                e.topic.label.contains(q) || e.files.any { it.name.contains(q,true) || it.mime.contains(q,true) || it.size.toString()==q })
            allowed && (topic==null || topic==e.topic) && when(filter) {
                "全部","私密" -> true
                "图片" -> e.files.any {it.mime.startsWith("image/")}
                "附件" -> e.files.isNotEmpty()
                "链接" -> e.topic==Topic.LINK || e.text.contains("https://") || e.text.contains("http://")
                else -> false
            }
        }
    }
    val tasks=s.todos.asReversed().filter { (filter=="全部" || filter=="未完成") && (topic==null || topic==Topic.WORDS) &&
        (filter!="未完成" || (!it.archived && !it.done)) && (it.title.contains(q,true) || it.word?.contains(q)==true || it.day.toString().contains(q)) }
    val words=s.words.values.filter { (filter=="词义" || (filter=="全部" && q.isNotBlank() && topic==null)) && (it.token.contains(q) || it.title?.contains(q)==true) }
    Column(Modifier.fillMaxSize()) {
        Header("查找",vm::back) {
            Box {
                TextButton(topic?.label ?: "全部主题",{choose=true},insideMargin=PaddingValues(9.dp))
                WindowBottomSheet(show=choose,onDismissRequest={choose=false}) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=440.dp)) {
                        items(listOf<Topic?>(null)+Topic.entries) { choice ->
                            BasicComponent(title=choice?.label ?: "全部主题",onClick={topic=choice; choose=false; vm.filter=if(choice==Topic.PRIVATE) "私密" else "全部"})
                        }
                    }
                }
            }
        }
        TextField(vm.query,{vm.query=it},Modifier.fillMaxWidth().padding(horizontal=18.dp),singleLine=true,
            label=if(filter=="私密") "仅按日期查找" else "关键词、课程、文件名或日期",useLabelAsPlaceholder=true,
            trailingIcon={if(q.isNotEmpty()) IconButton(onClick={vm.query=""}){Icon(MiuixIcons.Regular.Close,"清除",Modifier.size(22.dp))}})
        val filters=listOf("全部","未完成","词义","链接","图片","附件","私密")
        TabRow(tabs=filters,selectedTabIndex=filters.indexOf(filter).coerceAtLeast(0),onTabSelected={ index ->
            val f=filters[index];vm.filter=f;if(f in setOf("词义","未完成","私密") || filter=="私密") topic=null
        },modifier=Modifier.padding(vertical=10.dp),minWidth=64.dp)
        key(filter,q,topic) {
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=40.dp)) {
                items(words,key={"w${it.token}"}) { w ->
                    BasicComponent(title=w.token,summary=w.title ?: "只计次",
                        endActions={if (w.count>0 || w.title==null) Text("${w.count} 次")},onClick={word=w})
                }
                items(tasks,key={"t${it.id}"}) { t ->
                    val status=when{t.done->"已完成";t.archived->"已留在过去";else->"未完成"}
                    BasicComponent(title=t.title,summary="${t.day}  $status",
                        endActions={ if (t.day<s.today && !t.archived && !t.done) TextButton("带到今天",{vm.execute{carry(t,true)}}) },
                        onClick={if(t.archived) {vm.selected=t.day;vm.go(Page.History)} else vm.go(Page.Edit(t))})
                }
                items(matches,key={"e${it.id}"}) { e -> EntryLine(e,showDate=true) {vm.go(Page.Detail(e.id))} }
                if(matches.isEmpty() && tasks.isEmpty() && words.isEmpty()) item { Text("没有匹配的记录",Modifier.padding(22.dp)) }
            }
        }
    }
    word?.let { w->
        var title by remember(w) {mutableStateOf(w.title.orEmpty())}; var only by remember(w){mutableStateOf(w.title==null)}
        var forget by remember(w){mutableStateOf(false)}
        WindowDialog(show=true,onDismissRequest={word=null},title=if(forget) "忘记「${w.token}」及其计次？" else "「${w.token}」的含义") {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                if(!forget) {
                    TextField(title,{title=it.take(90)},label="新事项",enabled=!only)
                    BasicComponent(title="只计次",summary="修改后只对新输入生效。",endActions={Switch(only,{only=it})})
                    TextButton("忘记这个词",{forget=true},Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    TextButton("取消",{word=null},Modifier.weight(1f))
                    TextButton(if(forget) "确认忘记" else "保存",enabled=forget || only || (title.isNotBlank() && !Rules.sensitive(title)),onClick={
                        vm.execute {changeWord(w.token,if(forget)null else Meaning(title,only));word=null}
                    },modifier=Modifier.weight(1f),colors=ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}
