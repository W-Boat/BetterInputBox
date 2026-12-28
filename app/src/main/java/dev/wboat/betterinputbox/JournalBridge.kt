package dev.wboat.betterinputbox

import android.app.Activity
import android.net.Uri
import dev.wboat.betterinputbox.media.Incoming
import dev.wboat.betterinputbox.media.MediaFiles
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

private fun obj(vararg fields: Pair<String, Any?>) = JSONObject().apply {
    for ((k,v) in fields) put(k,v ?: JSONObject.NULL)
}
private fun <T> Iterable<T>.json(convert: (T) -> Any): JSONArray = JSONArray().also { a -> forEach { a.put(convert(it)) } }
private fun JSONObject.longOrNull(k: String) = if (isNull(k)) null else getLong(k)
private fun JSONObject.stringOrNull(k: String) = if (isNull(k)) null else getString(k)
private fun JSONObject.meaning() = Meaning(optString("title").take(120),optBoolean("onlyCount"))
private val webLink = Regex("https?://",RegexOption.IGNORE_CASE)

private fun Entry.toJson(full: Boolean): JSONObject {
    val reveal = full || !hidden
    val body = if (!reveal) "" else if (full) text else text.take(300)
    return obj("id" to id, "day" to day.toString(), "time" to time, "text" to body,
        "topic" to topic.name, "tag" to if (reveal) tag else "", "hidden" to hidden,
        "expires" to expires, "parent" to parent, "hasLink" to (reveal && webLink.containsMatchIn(text)),
        "sensitive" to (full && Rules.sensitive(text)), "truncated" to (reveal && body.length < text.length),
        "files" to if (!reveal) JSONArray() else files.json { obj("name" to it.name,"mime" to it.mime,"size" to it.size) })
}

private fun Snapshot.toJson() = obj(
    "today" to today.toString(), "hour" to hour,
    "entries" to entries.json { it.toJson(false) },
    "todos" to todos.json { obj("id" to it.id,"day" to it.day.toString(),"title" to it.title,"must" to it.must,
        "done" to it.done,"word" to it.word,"source" to it.source,"due" to it.due,"archived" to it.archived) },
    "topics" to Topic.entries.json { obj("name" to it.name,"label" to it.label) },
    "words" to words.values.json { obj("token" to it.token,"title" to it.title,"count" to it.count) },
    "pending" to pending.json { obj("token" to it.token,"amount" to it.amount,"draft" to it.draft,"onlyCount" to it.onlyCount) },
    "skies" to JSONObject().apply { for ((date,v) in skies) put(date.toString(),obj("morning" to v.morning,"evening" to v.evening,"last" to v.last)) }
)

/** Only opaque handles ever cross the page boundary. A shared URI is opened after explicit save. */
internal class JournalBridge(private val activity: Activity, private val db: Journal) {
    private val incoming = ArrayDeque<Incoming>()
    private val handles = mutableMapOf<String, Uri>()
    private val writes = Mutex()
    private var composer: JSONObject? = null
    fun receive(item: Incoming) { incoming.addLast(item) }
    fun stage(uris: List<Uri>): JSONArray = uris.take(32).json { uri ->
        val id = UUID.randomUUID().toString()
        handles[id] = uri
        obj("id" to id,"name" to (uri.lastPathSegment?.substringAfterLast('/')?.take(65)?.ifBlank { null } ?: "待导入文件"))
    }
    private fun snapshot() = db.state.value ?: throw IllegalArgumentException("正在读取记录，请稍后重试")
    private fun entry(id: Long) = snapshot().entries.firstOrNull { it.id == id && (it.expires ?: Long.MAX_VALUE) > System.currentTimeMillis() }
        ?: throw IllegalArgumentException("记录已删除或到期")
    private fun todo(id: Long) = snapshot().todos.firstOrNull { it.id == id } ?: throw IllegalArgumentException("事项已删除")

    suspend fun run(method: String, p: JSONObject): Any? {
        when (method) {
            "draftInput" -> { composer = p; return true } // in memory only, never Web Storage
            "resumeInput" -> return composer
            "share" -> {
                val item = incoming.removeFirstOrNull() ?: return null
                return obj("text" to item.text,"files" to stage(item.uris),"excess" to (item.uris.size>32),"more" to incoming.isNotEmpty())
            }
            "unpick" -> { handles.remove(p.getString("id")); return true }
            "refresh" -> {
                if (db.state.value == null || p.optBoolean("force")) db.refresh()
                return withContext(Dispatchers.Default) { snapshot().toJson() }
            }
            "entry" -> return withContext(Dispatchers.Default) { entry(p.getLong("id")).toJson(true) }
            "search" -> return withContext(Dispatchers.Default) {
                val query = p.getString("query").trim()
                require(query.isNotEmpty()) { "请输入关键词" }
                snapshot().entries.mapNotNull { e ->
                    if (e.hidden) return@mapNotNull null
                    val i = e.text.indexOf(query,ignoreCase=true)
                    if (i<0) return@mapNotNull null
                    val start = maxOf(0,i-28)
                    obj("id" to e.id,"snippet" to (if (start>0) "…" else "") + e.text.substring(start,minOf(start+100,e.text.length)))
                }.json { it }
            }
        }
        return writes.withLock {
            val id = p.longOrNull("id")
            when (method) {
                "capture" -> return@withLock capture(p)
                "saveTodo" -> {
                    val source = p.longOrNull("source")
                    if (source != null) entry(source)
                    if (id!=null) todo(id)
                    val title = p.getString("title")
                    require(title.length<=500) { "事项请控制在 500 字以内" }
                    db.saveTodo(id,title,p.getBoolean("must"),p.longOrNull("due"),source,p.stringOrNull("word"))
                }
                "done" -> db.done(todo(requireNotNull(id)).id,p.getBoolean("done"))
                "carry" -> db.carry(todo(requireNotNull(id)),p.getBoolean("forward"))
                "deleteTask" -> db.deleteTask(requireNotNull(id))
                "changeWord" -> db.changeWord(p.getString("token"),if(p.optBoolean("forget")) null else p.meaning())
                "draft" -> db.draft(p.getString("token"),p.meaning())
                "keep" -> db.keepAsNote(p.getString("token"))
                "resolve" -> {
                    val values = p.getJSONArray("values")
                    db.resolve((0 until values.length()).associate { n -> values.getJSONObject(n).let { it.getString("token") to it.meaning() } })
                }
                "sky" -> db.sky(LocalDate.parse(p.getString("day")),Weather(p.stringOrNull("morning"),p.stringOrNull("evening"),p.optString("last")))
                "hour" -> db.setHour(p.getInt("hour"))
                "reflection" -> db.appendReflection(LocalDate.parse(p.getString("day")),p.getString("text"))
                "updateEntry" -> {
                    val e = entry(requireNotNull(id))
                    db.updateEntry(e.copy(text=p.getString("text"),topic=Topic.valueOf(p.getString("topic")),tag=p.optString("tag"),hidden=p.getBoolean("hidden")))
                }
                "removeEntry" -> db.remove(entry(requireNotNull(id)))
                else -> throw IllegalArgumentException("不支持此操作")
            }
            true
        }
    }

    private suspend fun capture(p: JSONObject): JSONObject {
        val text = p.getString("text")
        val parent = p.longOrNull("parent")
        val hidden = p.optBoolean("privateEntry") || (parent != null && entry(parent).hidden)
        if (!hidden && withContext(Dispatchers.Default) { Rules.sensitive(text) }) return obj("sensitive" to true)
        val keys = p.getJSONArray("files").let { a -> (0 until a.length()).map { a.getString(it) } }
        val uris = keys.map { handles[it] ?: throw IllegalArgumentException("附件授权已失效，请重新选择") }
        val receipt = withContext(NonCancellable + Dispatchers.IO) {
            val files = MediaFiles.importAll(activity,uris)
            if (!hidden && files.any { Rules.sensitive(it.name) }) {
                MediaFiles.delete(activity,files)
                return@withContext null
            }
            try { db.capture(text,files,p.optBoolean("plain"),hidden,p.optBoolean("temporary"),parent,p.getString("op")) }
            catch (e: Exception) { MediaFiles.delete(activity,files); throw e }
        } ?: return obj("sensitive" to true)
        keys.forEach { handles.remove(it) }
        if (composer?.optString("op") == p.optString("op")) composer = null
        return obj("ask" to JSONArray(receipt.ask), "original" to receipt.original,"counted" to receipt.counted,"reused" to receipt.reused)
    }
}
