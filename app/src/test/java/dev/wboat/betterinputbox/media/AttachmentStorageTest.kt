package dev.wboat.betterinputbox.media

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentStorageTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rejectUnexpectedAuthoritiesAndPaths() {
        val app = "dev.wboat.betterinputbox"
        val provider = "com.android.providers.downloads.documents"
        assertTrue(validSource("content", provider, "/document/primary:Download/报告.pdf", app))
        assertFalse(validSource("file", provider, "/file", app))
        assertFalse(validSource("https", provider, "/file", app))
        for (authority in listOf("", "$app.files", "0@$app.files", "$app%2efiles", "0%40$app.files")) {
            assertFalse(authority, validSource("content", authority, "/media/abc", app))
        }
        for (path in listOf(
            "/raw/../file", "/raw\\..\\file", "/a/%2e%2e%2fetc", "/file\u0000.txt", "/file/..",
            "/data/user/0/$app/files/db", "/document/raw:/data/data/$app/sqlite", "/proc/self/fd/7",
        )) {
            assertFalse(path, validSource("content", provider, path, app))
        }
    }

    @Test fun untrustedMetadataIsOnlyForDisplay() {
        assertEquals("报告.TXT", displayName("../../folder\\报\u202E告.TXT\n"))
        assertEquals("附件", displayName(".."))
        assertEquals("附件", displayName(null))
        assertEquals("txt", fileExtension("报告.TXT"))
        assertEquals("", fileExtension("报告.sh/xx"))
        assertEquals("text/plain", normalizedMime("Text/Plain; charset=UTF-8"))
        assertNull(normalizedMime("*/*"))
        assertNull(normalizedMime("image/jpeg\ntext/plain"))
    }

    @Test fun sameDisplayNameStoresSeparateFilesAndCountsBytes() = runBlocking {
        val files = temporary.root
        val entries = importBatch(files) {
            listOf("甲", "另一个文件", "").map { text ->
                copy("相同名称.TXT", "text/plain", text.byteInputStream())
            }
        }
        assertNotEquals(entries[0].key, entries[1].key)
        assertTrue(entries.all { it.name == "相同名称.TXT" && it.key.endsWith(".txt") })
        assertEquals(listOf(3L, 15L, 0L), entries.map { it.size })
        assertEquals(listOf("甲", "另一个文件", ""), entries.map { storedFile(files, it.key)?.readText() })
        assertNull(storedFile(files, "../${entries[0].key}"))
        assertNull(storedFile(files, File(files, entries[0].key).absolutePath))
    }

    @Test fun midStreamFailureRemovesPartialAndEarlierCopiesButKeepsOtherBatches() {
        val files = temporary.root
        val saved = runBlocking {
            importBatch(files) { copy("okay.bin", "application/octet-stream", "keep".byteInputStream()) }
        }
        val interrupted = object : InputStream() {
            var first = true
            override fun read(): Int = throw IOException("read failed")
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                if (!first) throw IOException("read failed")
                first = false
                buffer[off] = 1
                return 1
            }
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                importBatch(files) {
                    copy("okay.bin", "application/octet-stream", "new".byteInputStream())
                    copy("broken.bin", "application/octet-stream", interrupted)
                }
            }
        }
        assertEquals(listOf(saved.key), File(files, "attachments").list()?.toList())
        assertEquals("keep", storedFile(files, saved.key)?.readText())
    }

    @Test fun declaredLengthMismatchDoesNotLeaveATruncatedFile() {
        val files = temporary.root
        assertThrows(IOException::class.java) {
            runBlocking {
                importBatch(files) { copy("partial", "text/plain", "abc".byteInputStream(), 4) }
            }
        }
        assertTrue(File(files, "attachments").list().isNullOrEmpty())
    }

    @Test fun cancellationIsPropagatedAfterCleanup() {
        val files = temporary.root
        assertThrows(CancellationException::class.java) {
            runBlocking {
                importBatch<Unit>(files) {
                    copy("a", "text/plain", "abc".byteInputStream())
                    throw CancellationException("cancel")
                }
            }
        }
        assertTrue(File(files, "attachments").list().isNullOrEmpty())
    }

    @Test fun cleanupReportsFailureAndStillAttemptsTheRemainingFiles() {
        val nonEmpty = temporary.newFolder("busy")
        File(nonEmpty, "child").writeText("keep")
        val next = temporary.newFile("next")
        assertFalse(deleteFiles(listOf(nonEmpty, next)))
        assertFalse(next.exists())
        assertTrue(deleteFiles(listOf(next)))
    }

    @Test fun rejectSymlinksEvenForPlausibleKeys() {
        val files = temporary.root
        val privateFile = temporary.newFile("private")
        val directory = temporary.newFolder("attachments")
        val key = "a".repeat(32) + ".txt"
        try {
            Files.createSymbolicLink(File(directory, key).toPath(), privateFile.toPath())
        } catch (error: IOException) {
            assumeNoException(error)
        } catch (error: UnsupportedOperationException) {
            assumeNoException(error)
        }
        assertNull(storedFile(files, key))
    }
}
