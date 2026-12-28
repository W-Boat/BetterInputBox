package dev.wboat.betterinputbox.ai

import android.app.Activity
import dev.wboat.betterinputbox.Entry
import dev.wboat.betterinputbox.Journal
import dev.wboat.betterinputbox.Pending
import dev.wboat.betterinputbox.Rules
import dev.wboat.betterinputbox.Topic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class ModelBridge(activity: Activity) {
    private val app = activity.applicationContext
    private val journal by lazy { Journal.of(app) }
    // All access to this registry happens on the activity's main dispatcher.
    private val operations = mutableMapOf<String, Deferred<*>>()
    private val cancelled = linkedSetOf<String>()

    suspend fun run(method: String, p: JSONObject): Any? = try {
        when (method) {
            "model.cancel" -> {
                val request = p.optString("request")
                val operation = operations[request]
                if (operation == null && request.length in 1..80) {
                    // A small cancellation message can finish parsing before a large question.
                    cancelled.add(request)
                    if (cancelled.size > 32) cancelled.remove(cancelled.first())
                }
                if (operation != null && operation.isActive) {
                    operation.cancel()
                    true
                } else false
            }
            "model.list" -> cancellable(p) {
                JSONArray(ModelApi.models(app, p.optString("address"), p.keyInput()))
            }
            "model.test" -> cancellable(p) {
                ModelApi.test(app, p.optString("address"), p.keyInput(), p.optString("model"))
                true
            }
            "model.ask" -> ask(p)
            "model.suggest" -> withContext(Dispatchers.IO) { suggest(p) }
            "model.status", "model.save", "model.disable", "model.delete" -> withContext(Dispatchers.IO) {
                when (method) {
                    "model.save" -> ModelApi.changeSettings {
                        ModelStore.enable(app, p.optString("address"), p.keyInput(), p.optString("model"))
                    }
                    "model.disable" -> ModelApi.changeSettings { ModelStore.disable(app) }
                    "model.delete" -> ModelApi.changeSettings { ModelStore.delete(app) }
                }
                modelStatus(ModelStore.saved(app))
            }
            else -> throw ModelError("未知的模型操作。")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ModelError) {
        throw IllegalArgumentException(e.message)
    } catch (_: Exception) {
        throw IllegalArgumentException("模型操作失败，请检查设置后重试。")
    }

    private suspend fun <T> cancellable(p: JSONObject, block: suspend () -> T): T = supervisorScope {
        val request = p.optString("request")
        if (request.isBlank() || request.length > 80 || request in operations) {
            throw ModelError("请求编号无效，请重试。")
        }
        if (cancelled.remove(request)) throw ModelError("已取消请求。")
        val task = async(Dispatchers.IO, start = CoroutineStart.LAZY) { block() }
        operations[request] = task
        try {
            task.await()
        } catch (e: CancellationException) {
            // A user can stop just this request. Activity cancellation must still propagate.
            currentCoroutineContext().ensureActive()
            throw ModelError("已取消请求。")
        } finally {
            operations.remove(request)
        }
    }

    private suspend fun suggest(p: JSONObject): JSONObject {
        if (!ModelApi.enabled(app)) return JSONObject()
        val state = journal.state.value ?: return JSONObject()
        val requested = p.optJSONArray("tokens") ?: return JSONObject()
        val words = pendingTerms(requested, state.pending, state.words.keys)
        if (words.isEmpty()) return JSONObject()
        val suggestions = try {
            ModelApi.suggest(app, words)
        } catch (e: ModelError) {
            if (!ModelApi.enabled(app)) return JSONObject()
            throw e
        }
        return JSONObject().apply {
            suggestions.forEach { (word, title) -> if (!Rules.sensitive(title)) put(word, title) }
        }
    }

    private suspend fun ask(p: JSONObject): Boolean {
        if (p.opt("confirmed") != true) throw ModelError("请先确认发送这条记录。")
        val id = p.optLong("id", -1)
        val expected = SavedModel(p.optString("address"), p.optString("model"), true)
        val text = p.optString("text")
        fun selectedBody() = checkedQuestion(journal.state.value?.entries?.find { it.id == id }, text)
        val answer = cancellable(p) {
            val reply = ModelApi.ask(app, selectedBody(), expected)
            if (Rules.sensitive(reply)) throw ModelError("回答可能含有敏感信息，未保存。")
            if (reply.length > 300_000) throw ModelError("回答过长，未保存。请缩短问题后重试。")
            selectedBody()
            reply
        }
        // Once the journal transaction begins the reply is no longer cancellable.
        currentCoroutineContext().ensureActive()
        try {
            journal.capture(answer, plain = true, parent = id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ModelError("已收到回答，保存失败。请检查设备存储空间。")
        }
        return true
    }
}

private fun JSONObject.keyInput() = opt("key") as? String ?: ""

internal fun modelStatus(config: SavedModel?): JSONObject = JSONObject()
    .put("configured", config != null)
    .put("enabled", config?.enabled == true)
    .put("address", config?.address.orEmpty())
    .put("model", config?.model.orEmpty())

internal fun pendingTerms(tokens: JSONArray, pending: List<Pending>, known: Set<String>): List<String> {
    val eligible = pending.filter { !it.onlyCount && it.draft.isBlank() && it.token !in known }
        .mapTo(hashSetOf()) { it.token }
    val words = List(minOf(tokens.length(), 32)) { tokens.opt(it) as? String ?: "" }
    return shortWords(words).filter { it in eligible && !Rules.sensitive(it) }
}

internal fun checkedQuestion(entry: Entry?, expected: String): String {
    if (entry == null || (entry.expires ?: Long.MAX_VALUE) <= System.currentTimeMillis()) {
        throw ModelError("记录已删除或已过期。")
    }
    if (entry.hidden || entry.topic == Topic.PRIVATE || Rules.sensitive(entry.text)) {
        throw ModelError("私密或含敏感信息的记录不能发送给模型。")
    }
    if (entry.text.isBlank() || entry.text != expected) {
        throw ModelError("记录正文为空或已更改，请重新打开记录。")
    }
    return entry.text
}
