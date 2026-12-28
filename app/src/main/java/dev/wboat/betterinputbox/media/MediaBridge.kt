package dev.wboat.betterinputbox.media

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.core.content.FileProvider
import dev.wboat.betterinputbox.Entry
import dev.wboat.betterinputbox.Journal
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal class MediaBridge(private val activity: Activity) {
    private val protectedWindow: Boolean
        get() = ((activity.window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0

    suspend fun run(method: String, p: JSONObject): Any? {
        try {
            currentCoroutineContext().ensureActive()
            if (activity.isFinishing || activity.isDestroyed) throw MediaFailure("当前页面已关闭。")
            when (method) {
                "file" -> open(MediaRef(p), p.optBoolean("share"))
                "thumb" -> return previewLock.withLock {
                    val large = p.optBoolean("large")
                    withAttachment(MediaRef(p)) { item, file ->
                        if (normalizedMime(item.mime)?.startsWith("image/") != true) {
                            throw MediaFailure("此附件不支持图片预览。")
                        }
                        previewJpeg(file, large)
                    }
                }
                "copy" -> copy(p.opt("text") as? String, p.optBoolean("hidden"))
                "link" -> {
                    val uri = withContext(Dispatchers.Default) { Uri.parse(webAddress(p.opt("url") as? String)) }
                    if (activity.isFinishing || activity.isDestroyed) throw MediaFailure("当前页面已关闭。")
                    activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                }
                else -> throw MediaFailure("不支持此操作。")
            }
            return null
        } catch (error: CancellationException) {
            throw error
        } catch (error: MediaFailure) {
            throw error
        } catch (_: ActivityNotFoundException) {
            throw IllegalArgumentException(if (method == "link") "没有可以打开链接的应用。" else "没有可用的附件处理应用。")
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            throw IllegalArgumentException(when (method) {
                "thumb" -> "图片无法预览，请检查文件是否完整。"
                "copy" -> "复制失败，请重试。"
                "link" -> "无法打开此链接。"
                "file" -> if (p.optBoolean("share")) "无法分享附件。" else "无法打开附件。"
                else -> "不支持此操作。"
            })
        }
    }

    private suspend fun <T> withAttachment(ref: MediaRef, read: suspend (Attachment, File) -> T): T {
        val state = Journal.of(activity).state
        fun current(): Attachment {
            if (activity.isFinishing || activity.isDestroyed) throw MediaFailure("当前页面已关闭。")
            return ref.resolve(state.value?.entries, protectedWindow, System.currentTimeMillis())
        }
        val item = current()
        val result = withContext(Dispatchers.IO) {
            val file = storedFile(activity.filesDir, item.key)
                ?: throw MediaFailure("找不到本地附件。")
            if (file.length() != item.size) throw MediaFailure("附件不完整，请重新导入。")
            read(item, file)
        }
        // A record may expire, change or be deleted while a preview is being decoded.
        currentCoroutineContext().ensureActive()
        if (item != current()) throw MediaFailure("附件已变更，请刷新后重试。")
        return result
    }

    private suspend fun open(ref: MediaRef, share: Boolean) {
        val request = withAttachment(ref) { item, file ->
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file, displayName(item.name))
            val mime = normalizedMime(item.mime) ?: "application/octet-stream"
            val intent = if (share) {
                Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            } else {
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            }
            intent.clipData = ClipData.newRawUri("附件", uri)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val target = if (share) {
            Intent.createChooser(request, "分享附件")
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(activity.componentName))
        } else request
        activity.startActivity(target)
    }

    private fun copy(text: String?, hidden: Boolean) {
        if (text.isNullOrEmpty()) throw MediaFailure("没有可复制的内容。")
        if (text.length > 300_000) throw MediaFailure("内容过长，请分段复制。")
        val clipboard = activity.getSystemService(ClipboardManager::class.java)
            ?: throw MediaFailure("剪贴板暂不可用。")
        val clip = ClipData.newPlainText("记录", text)
        if (hidden || protectedWindow) {
            clip.description.extras = PersistableBundle().apply {
                // Use the literal key for compatibility with Android versions before API 33.
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
    }
}

private val previewLock = Mutex()

/** Only this exception's message is safe to pass through unchanged to the WebView. */
internal class MediaFailure(message: String) : IllegalArgumentException(message)

/** The page can identify a slot, never a file path, storage key or provider URI. */
internal class MediaRef(params: JSONObject) {
    private val id = params.opt("id")?.toString()?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw MediaFailure("记录编号无效。")
    private val index = params.opt("index")?.toString()?.toIntOrNull()?.takeIf { it >= 0 }
        ?: throw MediaFailure("附件编号无效。")

    fun resolve(entries: List<Entry>?, protectedWindow: Boolean, now: Long): Attachment {
        val entry = entries?.firstOrNull { it.id == id }
        if (entry == null || (entry.hidden && !protectedWindow) || entry.expires?.let { it <= now } == true) {
            throw MediaFailure("记录不可用或已过期。")
        }
        return entry.files.getOrNull(index) ?: throw MediaFailure("找不到此附件。")
    }
}

internal fun webAddress(raw: String?): String {
    val address = raw?.trim().orEmpty()
    val scheme = address.substringBefore("://", "").lowercase()
    val authority = address.substringAfter("://", "").takeWhile { it != '/' && it != '?' && it != '#' }
    if ((scheme != "http" && scheme != "https") || authority.isBlank() || '@' in authority ||
        address.any { it == '\\' || it.isISOControl() }
    ) {
        throw MediaFailure("请使用有效的 HTTP 或 HTTPS 链接。")
    }
    // HttpUrl only parses and normalizes HTTP(S) URLs. The system handles navigation.
    return address.toHttpUrlOrNull()?.toString() ?: throw MediaFailure("请使用有效的 HTTP 或 HTTPS 链接。")
}
