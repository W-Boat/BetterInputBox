package dev.wboat.betterinputbox

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.content.contentValuesOf
import dev.wboat.betterinputbox.media.Attachment
import dev.wboat.betterinputbox.media.MediaFiles
import dev.wboat.betterinputbox.notify.AlertItem
import dev.wboat.betterinputbox.notify.Alerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

data class Entry(
    val id: Long, val day: LocalDate, val time: Long, val text: String, val topic: Topic,
    val files: List<Attachment>, val hidden: Boolean, val expires: Long?, val parent: Long?, val tag: String
) {
    val heading get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: files.firstOrNull()?.name ?: "记录"
}
data class Todo(
    val id: Long, val day: LocalDate, val title: String, val must: Boolean, val done: Boolean,
    val word: String?, val source: Long?, val due: Long?, val archived: Boolean, val position: Long
)
data class Word(val token: String, val title: String?, val count: Int)
data class Pending(val token: String, val amount: Int, val draft: String, val onlyCount: Boolean)
data class Meaning(val title: String, val onlyCount: Boolean)
data class Weather(val morning: String?, val evening: String?, val last: String)
data class Snapshot(
    val today: LocalDate, val hour: Int, val entries: List<Entry>, val todos: List<Todo>,
    val words: Map<String, Word>, val pending: List<Pending>, val skies: Map<LocalDate, Weather>
)
data class Receipt(val ask: List<String> = emptyList(), val counted: Int = 0, val reused: Long? = null, val original: Boolean = false)

private fun encode(items: List<Attachment>) = JSONArray().apply {
    items.forEach { put(JSONObject().put("key", it.key).put("name", it.name).put("type", it.mime).put("size", it.size)) }
}.toString()

private fun decode(raw: String): List<Attachment> {
    val a = JSONArray(raw)
    return List(a.length()) { i -> a.getJSONObject(i).let { Attachment(it.getString("key"), it.getString("name"), it.getString("type"), it.getLong("size")) } }
}

private fun Cursor.number(column: Int): Long? = if (isNull(column)) null else getLong(column)
private fun Cursor.date(column: Int) = LocalDate.parse(getString(column))
private fun <T> SQLiteDatabase.rows(sql: String, vararg args: String, read: Cursor.() -> T): List<T> =
    rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(c.read()) } }

/** One transaction for all words of a send. A count-only occurrence has no entry or timestamp. */
class Journal private constructor(private val app: Context) : SQLiteOpenHelper(app, "journal.db", null, 1) {
    companion object {
        @Volatile private var instance: Journal? = null
        fun of(context: Context) = instance ?: synchronized(this) {
            instance ?: Journal(context.applicationContext).also { instance = it }
        }
    }
    private val lock = Mutex()
    private val mutable = MutableStateFlow<Snapshot?>(null)
    val state = mutable.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) = with(db) {
        execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT,day TEXT,stamp INTEGER,body TEXT,topic TEXT,files TEXT,hidden INTEGER,expires INTEGER,parent INTEGER,tag TEXT NOT NULL DEFAULT '')")
        execSQL("CREATE TABLE todos(id INTEGER PRIMARY KEY AUTOINCREMENT,day TEXT,title TEXT,must INTEGER,done INTEGER DEFAULT 0,word TEXT,source INTEGER,due INTEGER,archived INTEGER DEFAULT 0,position INTEGER)")
        execSQL("CREATE TABLE words(token TEXT PRIMARY KEY,title TEXT,hits INTEGER NOT NULL DEFAULT 0)")
        execSQL("CREATE TABLE pending(token TEXT PRIMARY KEY,amount INTEGER,draft TEXT,countOnly INTEGER DEFAULT 0)")
        execSQL("CREATE TABLE skies(day TEXT PRIMARY KEY,morning TEXT,evening TEXT,last TEXT)")
        execSQL("CREATE TABLE config(hour INTEGER)")
        execSQL("INSERT INTO config VALUES(4)")
        execSQL("CREATE TABLE processed(op TEXT UNIQUE)")
        execSQL("CREATE INDEX todo_word ON todos(word,done,archived)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("需要迁移本机记录")
    private fun SQLiteDatabase.hour() = rows("SELECT hour FROM config") { getInt(0) }.single()
    private fun SQLiteDatabase.readAll(now: Long): Snapshot {
        val h = hour()
        return Snapshot(diaryDate(now, h), h,
            rows("SELECT id,day,stamp,body,topic,files,hidden,expires,parent,tag FROM entries ORDER BY stamp,id") {
                Entry(getLong(0),date(1),getLong(2),getString(3),Topic.valueOf(getString(4)),decode(getString(5)),getInt(6)!=0,number(7),number(8),getString(9))
            },
            rows("SELECT id,day,title,must,done,word,source,due,archived,position FROM todos ORDER BY position,id") {
                Todo(getLong(0),date(1),getString(2),getInt(3)!=0,getInt(4)!=0,getString(5),number(6),number(7),getInt(8)!=0,getLong(9))
            },
            rows("SELECT token,title,hits FROM words ORDER BY token") { Word(getString(0),getString(1),getInt(2)) }.associateBy { it.token },
            rows("SELECT token,amount,draft,countOnly FROM pending ORDER BY rowid") { Pending(getString(0),getInt(1),getString(2),getInt(3)!=0) },
            rows("SELECT day,morning,evening,last FROM skies") { date(0) to Weather(getString(1),getString(2),getString(3)) }.toMap()
        )
    }
    private suspend fun <T> edit(sync: Boolean = true, block: SQLiteDatabase.(LocalDate,Long) -> T): T =
        withContext(Dispatchers.IO + NonCancellable) {
            lock.withLock {
                val db = writableDatabase
                val now = System.currentTimeMillis()
                val value: T
                val snap: Snapshot
                db.beginTransaction()
                try {
                    db.execSQL("DELETE FROM entries WHERE expires IS NOT NULL AND expires<=?", arrayOf(now))
                    value = db.block(diaryDate(now, db.hour()), now)
                    snap = db.readAll(now)
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                val changed = mutable.value?.today != snap.today
                mutable.value = snap
                // Notification delivery is independent of local persistence and must never undo a save.
                if (sync || changed) runCatching {
                    val items = snap.todos.filter { !it.done && !it.archived }.map { AlertItem(it.id,it.title,it.due,it.day == snap.today) }
                    Alerts.sync(app, items, nextBoundary(now, snap.hour))
                }
                value
            }
        }
    suspend fun refresh() = edit { _,_ -> Unit }
    suspend fun setHour(hour: Int) = edit { _,_ -> require(hour in 0..23); execSQL("UPDATE config SET hour=?", arrayOf(hour)) }
    suspend fun sky(day: LocalDate, value: Weather) = edit(false) { _,_ ->
        require(!Rules.sensitive(value.last)) { "请勿在收尾句中放入凭证" }
        execSQL("INSERT OR REPLACE INTO skies VALUES(?,?,?,?)", arrayOf(day.toString(),value.morning,value.evening,value.last))
    }
    private fun SQLiteDatabase.makeTodo(day: LocalDate, title: String, must: Boolean, word: String? = null,
        source: Long? = null, due: Long? = null, position: Long = System.currentTimeMillis()): Long {
        require(title.isNotBlank() && !Rules.sensitive(title)) { "事项标题不能为空或含有敏感信息" }
        return insertOrThrow("todos", null, contentValuesOf("day" to day.toString(), "title" to title.trim(), "must" to must,
            "word" to word,"source" to source,"due" to due,"position" to position))
    }
    private fun SQLiteDatabase.fromWord(day: LocalDate, token: String, title: String, now: Long): Long? {
        val previous = rows("SELECT id,day,due FROM todos WHERE word=? AND done=0 AND archived=0 ORDER BY position DESC LIMIT 1",token) {
            Triple(getLong(0),date(1),number(2))
        }.firstOrNull()
        if (previous != null && (previous.second == day || previous.third != null)) {
            execSQL("UPDATE todos SET position=? WHERE id=?", arrayOf(-now,previous.first))
            return previous.first
        }
        if (previous != null) execSQL("UPDATE todos SET archived=1 WHERE id=?", arrayOf(previous.first))
        makeTodo(day,title,token != "洗" && token != "睡",token,position=now)
        return null
    }

    suspend fun capture(text: String, files: List<Attachment> = emptyList(), plain: Boolean = false,
        privateEntry: Boolean = false, temporary: Boolean = false, parent: Long? = null, op: String = UUID.randomUUID().toString()) = edit { day, now ->
        require(text.isNotBlank() || files.isNotEmpty()) { "还没有输入内容" }
        require(text.length <= 300_000) { "文字过长，请分段或作为附件保存" }
        val searchable = (listOf(text) + files.map { it.name }).joinToString("\n").trim()
        val sensitive = Rules.sensitive(searchable)
        require(!sensitive || privateEntry) { "检测到疑似凭证，请在应用内确认" }
        require(!temporary || (privateEntry && files.isEmpty()))
        val fresh = insertWithOnConflict("processed",null,contentValuesOf("op" to op),SQLiteDatabase.CONFLICT_IGNORE)
        if (fresh == -1L) return@edit Receipt()
        execSQL("DELETE FROM processed WHERE rowid <= (SELECT max(rowid) FROM processed)-2048")
        val known = rows("SELECT token,title,hits FROM words") { Word(getString(0),getString(1),getInt(2)) }.associateBy { it.token }
        val words = if (!plain && !privateEntry && files.isEmpty() && parent == null) Rules.split(text, known.keys) else null
        if (words == null) {
            val topic = Rules.classify(searchable)
            insertOrThrow("entries",null,contentValuesOf("day" to day.toString(),"stamp" to now,"body" to text,
                "topic" to topic.name,"files" to encode(files),"hidden" to (privateEntry || topic == Topic.DIARY || topic == Topic.CHAT),
                "expires" to if (temporary) now + 30*60_000L else null,"parent" to parent))
            return@edit Receipt(original = true)
        }
        val ask = mutableListOf<String>()
        var count = 0
        var reused: Long? = null
        for ((word,n) in words.groupingBy { it }.eachCount()) {
            val saved = known[word]
            when {
                saved == null -> {
                    val id = insertWithOnConflict("pending",null,contentValuesOf("token" to word,"amount" to 0,"draft" to (Rules.hints[word] ?: "")),SQLiteDatabase.CONFLICT_IGNORE)
                    if (id != -1L) ask.add(word)
                    execSQL("UPDATE pending SET amount=amount+? WHERE token=?",arrayOf<Any>(n,word))
                }
                saved.title == null -> { execSQL("UPDATE words SET hits=hits+? WHERE token=?",arrayOf<Any>(n,word)); count += n }
                else -> reused = fromWord(day,word,saved.title,now) ?: reused
            }
        }
        Receipt(ask,count,reused)
    }

    suspend fun draft(word: String, value: Meaning) = edit(false) { _,_ ->
        if (!Rules.sensitive(value.title)) execSQL("UPDATE pending SET draft=?, countOnly=? WHERE token=?",arrayOf<Any>(value.title,if (value.onlyCount) 1 else 0,word))
    }
    suspend fun resolve(values: Map<String,Meaning>) = edit { day,now ->
        for ((key,v) in values) {
            val amount = rows("SELECT amount FROM pending WHERE token=?",key){ getInt(0) }.singleOrNull() ?: continue
            if (!v.onlyCount && v.title.isBlank()) continue
            val title = if (v.onlyCount) null else v.title.trim()
            execSQL("INSERT OR REPLACE INTO words(token,title,hits) VALUES(?,?,?)",arrayOf<Any?>(key,title,if (title == null) amount else 0))
            if (title != null) fromWord(day,key,title,now)
            execSQL("DELETE FROM pending WHERE token=?",arrayOf(key))
        }
    }
    suspend fun keepAsNote(token: String) = edit(false) { day,now ->
        val amount = rows("SELECT amount FROM pending WHERE token=?",token){getInt(0)}.singleOrNull() ?: return@edit
        insertOrThrow("entries",null,contentValuesOf("day" to day.toString(),"stamp" to now,"body" to if (amount>1) "$token × $amount" else token,
            "topic" to Topic.OTHER.name,"files" to "[]","hidden" to false))
        execSQL("DELETE FROM pending WHERE token=?",arrayOf(token))
    }
    suspend fun changeWord(token: String, meaning: Meaning?) = edit(false) { _,_ ->
        if (meaning == null) execSQL("DELETE FROM words WHERE token=?", arrayOf(token))
        else {
            require(meaning.onlyCount || (meaning.title.isNotBlank() && !Rules.sensitive(meaning.title))) { "请填写不含凭证的事项" }
            execSQL("UPDATE words SET title=? WHERE token=?",arrayOf(if (meaning.onlyCount) null else meaning.title.trim(),token))
        }
    }
    suspend fun done(id: Long, checked: Boolean, onlyActive: Boolean = false) = edit { _,_ ->
        val filter = if (onlyActive) " AND archived=0" else ""
        execSQL("UPDATE todos SET done=? WHERE id=?$filter",arrayOf(if (checked) 1 else 0,id))
    }
    suspend fun saveTodo(id: Long?, title: String, must: Boolean, due: Long?, source: Long? = null, word: String? = null) = edit { today,now ->
        require(title.isNotBlank() && !Rules.sensitive(title)) { "请填写不含凭证的事项" }
        val date = if (due == null) today else diaryDate(due,hour())
        if (id == null) makeTodo(date,title,must,word,source,due,now)
        else execSQL("UPDATE todos SET title=?, must=?, due=?, day=CASE WHEN due IS ? THEN day ELSE ? END WHERE id=?",
            arrayOf<Any?>(title.trim(),if (must) 1 else 0,due,due,date.toString(),id))
        Unit
    }
    suspend fun carry(t: Todo, forward: Boolean) = edit { today,now ->
        val moved = update("todos",contentValuesOf("archived" to true),"id=? AND done=0 AND archived=0",arrayOf(t.id.toString()))
        if (forward && moved == 1) makeTodo(today,t.title,t.must,t.word,t.source,position=now)
    }
    suspend fun deleteTask(id: Long) = edit { _,_ -> execSQL("DELETE FROM todos WHERE id=?",arrayOf(id)) }
    suspend fun appendReflection(day: LocalDate,text: String) = edit(false) { today,now ->
        require(text.isNotBlank() && text.length<=300_000) { "请检查回顾的字数" }
        require(!Rules.sensitive(text)) { "请先移除其中的凭证" }
        insertOrThrow("entries",null,contentValuesOf("day" to day.toString(),"stamp" to now,"body" to text,
            "topic" to Topic.DIARY.name,"files" to "[]","hidden" to true,"tag" to "$today 的回顾"))
        Unit
    }
    suspend fun updateEntry(e: Entry) = edit(false) { _,_ ->
        require(e.text.length <= 300_000 && (e.text.isNotBlank() || e.files.isNotEmpty())) { "请检查记录长度" }
        require(e.hidden || (!Rules.sensitive(e.text) && !Rules.sensitive(e.tag) && e.files.none { Rules.sensitive(it.name) } && e.topic != Topic.PRIVATE)) { "疑似敏感记录只能私密保存" }
        execSQL("UPDATE entries SET body=?,topic=?,hidden=?,tag=? WHERE id=?",arrayOf<Any>(e.text,e.topic.name,if (e.hidden) 1 else 0,e.tag,e.id))
    }
    suspend fun remove(e: Entry) {
        edit(false) { _,_ ->
            execSQL("UPDATE entries SET parent=NULL WHERE parent=?",arrayOf(e.id))
            execSQL("UPDATE todos SET source=NULL WHERE source=?",arrayOf(e.id))
            execSQL("DELETE FROM entries WHERE id=?",arrayOf(e.id))
        }
        withContext(Dispatchers.IO) { MediaFiles.delete(app,e.files) }
    }
}

object AppBridge {
    suspend fun complete(context: Context,id: Long) = Journal.of(context).done(id,true,onlyActive=true)
    suspend fun capture(context: Context,text: String): Boolean {
        if (text.isBlank() || text.length > 4096 || Rules.sensitive(text)) return false
        return runCatching { Journal.of(context).capture(text); true }.getOrDefault(false)
    }
    suspend fun refresh(context: Context) = Journal.of(context).refresh()
}
