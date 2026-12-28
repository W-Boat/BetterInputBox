package dev.wboat.betterinputbox.ai

import dev.wboat.betterinputbox.Entry
import dev.wboat.betterinputbox.Pending
import dev.wboat.betterinputbox.Topic
import java.time.LocalDate
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelBridgeTest {
    private val example = Entry(
        id = 1, day = LocalDate.of(2026, 1, 1), time = 0, text = "如何养花？", topic = Topic.QUESTION,
        files = emptyList(), hidden = false, expires = null, parent = null, tag = "示例",
    )

    @Test fun statusContainsOnlyPublicConfiguration() {
        val config = SavedModel("https://example.com/v1", "sample", enabled = false)
        val status = modelStatus(config)
        assertEquals(setOf("configured", "enabled", "address", "model"), status.keys().asSequence().toSet())
        assertEquals(config.address, status.getString("address"))
        assertFalse(status.getBoolean("enabled"))
        assertFalse(modelStatus(null).getBoolean("configured"))
    }

    @Test fun allowsOnlyTheConfirmedCurrentBody() {
        assertEquals(example.text, checkedQuestion(example, example.text))
        listOf(
            null,
            example.copy(hidden = true),
            example.copy(topic = Topic.PRIVATE),
            example.copy(expires = 1),
            example.copy(text = "验证码 123456"),
            example.copy(text = "   "),
        ).forEach { entry ->
            assertThrows(ModelError::class.java) { checkedQuestion(entry, entry?.text.orEmpty()) }
        }
        assertThrows(ModelError::class.java) { checkedQuestion(example, "已改动的正文") }
    }

    @Test fun sendsOnlyUnresolvedTermsWithoutAUserDraft() {
        val terms = JSONArray(listOf("花", "花", "水", "奶", "牛奶", "药", "学号", "取", "abc"))
        val pending = listOf(
            Pending("花", 2, "", false), Pending("水", 1, "喝水", false),
            Pending("奶", 1, "", true), Pending("牛奶", 1, "", false),
            Pending("药", 1, "", false), Pending("学号", 1, "", false),
        )
        assertEquals(listOf("花", "牛奶"), pendingTerms(terms, pending, setOf("药")))
        assertEquals(emptyList<String>(), pendingTerms(terms, emptyList(), emptySet()))
    }

    @Test fun rejectsCredentialsEchoedByServiceIncludingJsonEscapes() {
        val key = "sample-key"
        listOf(
            """{"choices":[{"message":{"content":"Bearer sample-key"}}]}""",
            """{"data":[{"id":"sample\u002dkey"}]}""",
        ).forEach { body ->
            val error = assertThrows(ModelError::class.java) { checkedReply(body, key) }
            assertFalse(error.message.orEmpty().contains(key))
        }
        assertThrows(ModelError::class.java) { Service.resolve("https://example.com/$key", key, null) { "" } }
        assertThrows(ModelError::class.java) { requireNoCredential(key, key) }
        assertEquals(listOf("ok"), modelIds(checkedReply("""{"data":[{"id":"ok"}]}""", key)))
    }
}
