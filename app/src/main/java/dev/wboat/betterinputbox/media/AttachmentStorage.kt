package dev.wboat.betterinputbox.media

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class Attachment(val key: String, val name: String, val mime: String, val size: Long)

internal class AttachmentException(message: String, cause: Throwable? = null) : IOException(message, cause)

private val extensionPattern = Regex("[a-z0-9]{1,16}")
private val keyPattern = Regex("[a-f0-9]{32}(?:\\.[a-z0-9]{1,16})?")
private val unsafeDisplayChars = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")
private val mimePattern = Regex("[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*")

internal fun displayName(raw: String?): String = raw.orEmpty()
    .substringAfterLast('/').substringAfterLast('\\')
    .replace(unsafeDisplayChars, "").trim().trimEnd('.')
    .takeLast(180).ifBlank { "附件" }

internal fun fileExtension(name: String): String = name.substringAfterLast('.', "")
    .lowercase().takeIf(extensionPattern::matches).orEmpty()

internal fun normalizedMime(raw: String?): String? = raw?.substringBefore(';')
    ?.trim()?.lowercase()?.takeIf(mimePattern::matches)

private fun directory(filesDir: File): File {
    val dir = File(filesDir.canonicalFile, "attachments")
    if (dir.canonicalFile != dir) throw AttachmentException("附件目录异常，无法访问。")
    return dir
}

// Persisted records may contain stale or malformed keys. Never resolve a display name as a path.
internal fun storedFile(filesDir: File, key: String): File? {
    if (!keyPattern.matches(key)) return null
    return try {
        File(directory(filesDir), key).takeIf { it.canonicalFile == it && it.isFile }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

internal class AttachmentBatch(private val filesDir: File) {
    private val created = mutableListOf<File>()

    suspend fun copy(name: String, mime: String, input: InputStream, length: Long = -1): Attachment {
        val dir = directory(filesDir)
        if (!dir.isDirectory && !dir.mkdir() && !dir.isDirectory) {
            throw AttachmentException("无法创建附件目录，请检查可用存储空间。")
        }
        val suffix = fileExtension(name).let { if (it.isEmpty()) "" else ".$it" }
        val file = File(dir, UUID.randomUUID().toString().replace("-", "") + suffix)
        // Leave space for the database even if a provider reports an incorrect or unknown size.
        val available = dir.usableSpace - 16L * 1024 * 1024
        if (length >= 0 && length > available) throw AttachmentException("存储空间不足，请清理后重试。")
        val jobContext = currentCoroutineContext()
        var bytes = 0L
        Files.newOutputStream(file.toPath(), CREATE_NEW, WRITE).use { output ->
            created += file
            val buffer = ByteArray(64 * 1024)
            while (true) {
                jobContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) throw AttachmentException("附件读取中断，请重新选择。")
                if (bytes + count > available) throw AttachmentException("存储空间不足，请清理后重试。")
                output.write(buffer, 0, count)
                bytes += count
            }
            if (length >= 0 && length != bytes) throw AttachmentException("附件读取不完整，请重新选择。")
        }
        return Attachment(file.name, name, mime, bytes)
    }

    fun rollback(): Boolean = deleteFiles(created)
}

internal fun deleteFiles(files: List<File>): Boolean {
    var complete = true
    for (file in files) {
        try {
            Files.deleteIfExists(file.toPath())
        } catch (_: IOException) {
            complete = false
        } catch (_: SecurityException) {
            complete = false
        }
    }
    return complete
}

internal suspend fun <T> importBatch(filesDir: File, block: suspend AttachmentBatch.() -> T): T {
    val batch = AttachmentBatch(filesDir)
    // Cancellation can occur while dispatching a successful IO result back to the caller.
    try {
        return withContext(Dispatchers.IO) {
            val result = batch.block()
            currentCoroutineContext().ensureActive()
            result
        }
    } catch (error: Throwable) {
        val cleaned = withContext(NonCancellable + Dispatchers.IO) { batch.rollback() }
        if (!cleaned && error is Exception && error !is CancellationException) {
            throw AttachmentException("导入失败，部分附件未能清理，请检查本机存储。", error)
        }
        throw error
    }
}
