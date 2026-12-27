package dev.wboat.betterinputbox.media

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class Incoming(val text: String, val uris: List<Uri>)

object MediaFiles {
    /** Parse the draft only. Never resolve, preview or persist the sender's URIs here. */
    fun incoming(intent: Intent): Incoming? {
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        return try {
            val streams = linkedSetOf<Uri>()
            if (action == Intent.ACTION_SEND_MULTIPLE) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { streams.add(it) }
            } else {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let { streams.add(it) }
            }
            val clipText = mutableListOf<String>()
            intent.clipData?.let { clip ->
                repeat(clip.itemCount) { index ->
                    val item = clip.getItemAt(index)
                    item.uri?.let { streams.add(it) }
                    item.text?.toString()?.let { clipText.add(it) }
                }
            }
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n")
                ?: clipText.joinToString("\n")
            Incoming(text, streams.toList()).takeIf { text.isNotBlank() || streams.isNotEmpty() }
        } catch (_: RuntimeException) {
            // A malformed parcel from another app must not crash the receiving activity.
            null
        }
    }

    /** Called only once the user confirms the draft. All reads use the current URI grant. */
    suspend fun importAll(context: Context, uris: List<Uri>): List<Attachment> {
        if (uris.isEmpty()) return emptyList()
        val requested = uris.toList()
        try {
            return importBatch(context.filesDir) {
                val resolver = context.contentResolver
                val sources = requested.map { checkedSource(context, it) }.distinct()
                sources.map { uri ->
                    currentCoroutineContext().ensureActive()
                    val name = resolver.attachmentName(uri)
                    val mime = normalizedMime(resolver.getType(uri))
                        ?.takeUnless { it == "application/octet-stream" }
                        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileExtension(name))
                        ?: "application/octet-stream"
                    val asset = resolver.openAssetFileDescriptor(uri, "r")
                        ?: throw AttachmentException("无法读取附件，请重新选择。")
                    asset.use { descriptor ->
                        val stat = Os.fstat(descriptor.fileDescriptor)
                        if (OsConstants.S_ISREG(stat.st_mode)) {
                            if (stat.st_uid == Process.myUid()) {
                                throw AttachmentException("无法导入应用自身的私有文件。")
                            }
                        } else if (!OsConstants.S_ISFIFO(stat.st_mode) && !OsConstants.S_ISSOCK(stat.st_mode)) {
                            throw AttachmentException("不支持此类附件，请重新选择。")
                        }
                        descriptor.createInputStream().use { input ->
                            copy(name, mime, input, descriptor.declaredLength)
                        }
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: AttachmentException) {
            throw error
        } catch (error: SecurityException) {
            throw AttachmentException("附件读取权限已失效，请重新选择或分享。", error)
        } catch (error: FileNotFoundException) {
            throw AttachmentException("找不到附件，请重新选择或分享。", error)
        } catch (error: Exception) {
            throw AttachmentException("导入失败，请确认附件可读且存储空间充足。", error)
        }
    }

    fun delete(context: Context, items: List<Attachment>) {
        val files = items.mapNotNull { storedFile(context.filesDir, it.key) }
        if (!deleteFiles(files)) throw AttachmentException("部分附件未能删除，请检查本机存储。")
    }

    private fun checkedSource(context: Context, incoming: Uri): Uri {
        val uri = Uri.parse(incoming.toString())
        val authority = uri.encodedAuthority.orEmpty()
        if (!validSource(uri.scheme, authority, uri.path.orEmpty(), context.packageName)) {
            throw AttachmentException("附件来源不安全，请从系统文件选择器重新选择。")
        }
        val uid = Process.myUid()
        val granted = context.checkUriPermission(
            uri, Process.myPid(), uid, Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        if (granted != PackageManager.PERMISSION_GRANTED) {
            throw AttachmentException("没有附件读取权限，请重新选择或分享。")
        }
        @Suppress("DEPRECATION")
        val provider = context.packageManager.resolveContentProvider(authority, 0)
        if (provider?.applicationInfo?.uid == uid) {
            throw AttachmentException("无法导入应用自身的私有文件。")
        }
        return uri
    }

    private fun ContentResolver.attachmentName(uri: Uri): String {
        val column = OpenableColumns.DISPLAY_NAME
        val value = query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(column)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
        return displayName(value)
    }
}

private val authorityPattern = Regex("[a-zA-Z0-9._-]+")
private val nestedEscapes = Regex("%(?:2e|2f|5c|00|25|3a)", RegexOption.IGNORE_CASE)
private val privatePaths = listOf("/data/data/", "/data/user/", "/data/user_de/", "/proc/", "/sys/")

internal fun validSource(scheme: String?, authority: String, decodedPath: String, app: String): Boolean {
    if (scheme != "content" || !authorityPattern.matches(authority) ||
        authority.equals("$app.files", ignoreCase = true)
    ) return false
    // Uri.path is already decoded once. Do not let another decoding pass introduce separators.
    val path = "/" + decodedPath.replace('\\', '/').replace(':', '/') + "/"
    return '\u0000' !in path && "/../" !in path && !nestedEscapes.containsMatchIn(path) &&
        privatePaths.none { path.contains(it, ignoreCase = true) }
}
