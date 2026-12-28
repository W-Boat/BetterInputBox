package dev.wboat.betterinputbox.ai

import android.content.Context
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject

object ModelApi {
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun enabled(context: Context): Boolean = ModelStore.saved(context)?.enabled == true

    suspend fun suggest(context: Context, words: List<String>): Map<String, String> = modelIo {
        val terms = shortWords(words)
        if (terms.isEmpty()) return@modelIo emptyMap()
        val reply = request {
            val (service, id) = ModelStore.active(context)
            service.chat(suggestionBody(id, terms))
        }
        suggestionTitles(terms, chatText(reply))
    }

    suspend fun ask(context: Context, question: String): String = ask(context, question, null)

    internal suspend fun ask(context: Context, question: String, expected: SavedModel?): String = modelIo {
        if (question.isBlank()) throw ModelError("请输入问题。")
        chatText(request {
            if (expected != null && expected != ModelStore.saved(context)) {
                throw ModelError("模型设置已更改，请重新确认。")
            }
            val (service, id) = ModelStore.active(context)
            service.chat(chatBody(id, question.trim()))
        })
    }

    internal suspend fun models(context: Context, address: String, key: String): List<String> = modelIo {
        modelIds(request {
            ModelStore.resolve(context, address, key).requestBuilder("models").get().build()
        })
    }

    internal suspend fun test(context: Context, address: String, key: String, model: String) = modelIo {
        // Require a non-empty completion even when the server reports HTTP 200.
        chatText(request {
            ModelStore.resolve(context, address, key).chat(chatBody(model, "请只回复：你好"))
        })
        Unit
    }

    internal suspend fun changeSettings(change: () -> Unit) = modelIo {
        synchronized(ModelStore) {
            client.dispatcher.cancelAll()
            change()
        }
    }

    private suspend fun request(create: () -> Request): JSONObject =
        suspendCancellableCoroutine { continuation ->
            // Check the active configuration and register the call under the same lock as disable.
            synchronized(ModelStore) {
                if (!continuation.isActive) return@synchronized
                val call = client.newCall(create())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        continuation.resumeWith(runCatching {
                            val raw = response.use { it.readReply() }
                            val key = requireNotNull(call.request().header("Authorization")).removePrefix("Bearer ")
                            checkedReply(raw, key)
                        })
                    }
                })
            }
        }
}

internal fun Service.requestBuilder(path: String) = Request.Builder()
    .url("$address/$path")
    .header("Authorization", "Bearer $key")
    .header("Accept", "application/json")

internal fun Service.chat(body: JSONObject) = requestBuilder("chat/completions")
    .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
    .build()

internal fun Response.readReply(): String {
    // Neither error bodies nor transport exception messages are safe to display.
    if (!isSuccessful) throw ModelError(
        when (code) {
            in 300..399 -> "服务地址发生重定向，请直接填写最终 HTTPS 地址。"
            400, 422 -> "服务拒绝了请求，请检查模型 ID 和接口兼容性。"
            401, 403 -> "密钥无效或无访问权限，请检查密钥和服务地址。"
            402 -> "服务余额不足，请检查账户额度。"
            404 -> "未找到接口或模型，请检查服务地址和模型 ID。"
            429 -> "请求过于频繁或额度不足，请稍后重试。"
            in 500..599 -> "模型服务暂时不可用，请稍后重试。"
            else -> "请求失败（HTTP $code），请检查服务设置。"
        },
    )
    val source = body?.source() ?: throw ModelError("模型服务未返回内容。")
    if (source.request(2 * 1024 * 1024L + 1)) throw ModelError("模型返回内容过长。")
    return source.readUtf8()
}

private suspend fun <T> modelIo(action: suspend () -> T): T = withContext(Dispatchers.IO) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ModelError) {
        throw e
    } catch (_: InterruptedIOException) {
        throw ModelError("请求超时，请稍后重试。")
    } catch (_: SSLException) {
        throw ModelError("无法建立安全连接，请检查服务地址和证书。")
    } catch (_: UnknownHostException) {
        throw ModelError("找不到模型服务，请检查网络和服务地址。")
    } catch (_: IOException) {
        throw ModelError("连接中断，请检查网络或模型设置。")
    } catch (_: JSONException) {
        throw ModelError("服务返回格式不正确，请检查接口兼容性。")
    } catch (_: Exception) {
        throw ModelError("无法使用模型服务，请检查设置后重试。")
    }
}
