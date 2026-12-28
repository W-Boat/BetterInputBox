package dev.wboat.betterinputbox.media

import dev.wboat.betterinputbox.Entry
import dev.wboat.betterinputbox.Topic
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBridgeTest {
    private val photo = Attachment("a".repeat(32) + ".jpg", "样例.jpg", "image/jpeg", 42)
    private val document = Attachment("b".repeat(32) + ".pdf", "文档.pdf", "application/pdf", 55)
    private val entry = Entry(
        id = 17L, day = LocalDate.of(2026, 1, 1), time = 10L, text = "示例内容", topic = Topic.OTHER,
        files = listOf(photo, document), hidden = false, expires = null, parent = null, tag = "",
    )
    private fun params() = JSONObject().put("id", entry.id).put("index", 0)

    @Test fun onlyTheRequestedEntryAndIndexCanSelectAFile() {
        val args = params().put("index", 1).put("key", photo.key).put("path", "../outside")
        val entries = listOf(entry.copy(id = 3L, files = listOf(photo)), entry)
        assertEquals(document, MediaRef(args).resolve(entries, false, 30L))
        assertThrows(IllegalArgumentException::class.java) { MediaRef(params()).resolve(null, false, 30L) }
        assertThrows(IllegalArgumentException::class.java) {
            MediaRef(params().put("index", 2)).resolve(entries, false, 30L)
        }
    }

    @Test fun malformedNumbersNeverCoerceToAValidSlot() {
        for (args in listOf(
            JSONObject().put("key", photo.key), JSONObject().put("id", entry.id),
            params().put("id", "../17"), params().put("id", 17.5), params().put("index", 0.2),
            params().put("index", -1), params().put("index", 4_294_967_296L),
        )) {
            assertThrows(IllegalArgumentException::class.java) { MediaRef(args) }
        }
    }

    @Test fun aRevokedGuardDeletionOrExpiryRevokesAnExistingReference() {
        val ref = MediaRef(params())
        val hidden = listOf(entry.copy(hidden = true, expires = 50L))
        assertEquals(photo, ref.resolve(hidden, true, 49L))
        val missing = assertThrows(IllegalArgumentException::class.java) { ref.resolve(emptyList(), true, 49L) }
        val unguarded = assertThrows(IllegalArgumentException::class.java) { ref.resolve(hidden, false, 49L) }
        val expired = assertThrows(IllegalArgumentException::class.java) { ref.resolve(hidden, true, 50L) }
        assertEquals(missing.message, unguarded.message)
        assertEquals(missing.message, expired.message)
        assertFalse(unguarded.message.orEmpty().contains(photo.name))
    }

    @Test fun linksRequireAnAbsoluteWebAddressWithoutCredentials() {
        assertEquals("https://example.org/page?q=1", webAddress(" HTTPS://EXAMPLE.ORG/page?q=1 "))
        assertEquals("http://example.org/", webAddress("http://example.org"))
        for (value in listOf(
            null, "", "//example.org", "file:///tmp/test", "javascript:alert(1)", "content://example/file",
            "data:text/html,abc", "intent://example.org/", "https:///missing-host", "http://bad\\host",
            "http://user@example.org/", "https://example.org\n.invalid/", "https://example.org:99999/",
        )) {
            assertThrows(IllegalArgumentException::class.java) { webAddress(value) }
        }
    }

    @Test fun previewSamplingCapsBothDimensionsWithoutUpscaling() {
        assertEquals(1, previewSample(24, 18, false))
        assertEquals(1, previewSample(1280, 960, true))
        for (edge in listOf(384, 385, 1281, 4032, 16_384, 32_768)) {
            for (large in listOf(false, true)) {
                val sample = previewSample(96, edge, large)
                assertEquals(sample, previewSample(edge, 96, large))
                assertEquals(0, sample and (sample - 1))
                val limit = if (large) 1280 else 384
                assertTrue((edge + sample - 1) / sample <= limit)
            }
        }
    }

    @Test fun rejectInvalidOrHugeImageHeadersBeforeAllocatingPixels() {
        for ((width, height) in listOf(-1 to -1, 10 to 0, Int.MAX_VALUE to 2, 32_769 to 1, 20_000 to 20_000)) {
            assertThrows(IllegalArgumentException::class.java) { previewSample(width, height, true) }
        }
    }

    @Test fun cancelledPreviewStopsBeforeOpeningTheFile() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                cancel()
                previewJpeg(File("never-opened.jpg"), large = false)
            }
        }
    }
}
