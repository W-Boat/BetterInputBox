package dev.wboat.betterinputbox.ai

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelProtocolTest {
    private val base = "https://model.example/v1"

    @Test fun acceptsOnlyCleanHttpsApiRoots() {
        assertEquals(base, serviceAddress(" HTTPS://MODEL.example:443/v1/ "))
        listOf(
            "http://model.example/v1", "https:///model.example/v1", "file:///local", "",
            "https://user:password@model.example", "https://@model.example", "$base?key=secret",
            "$base#fragment", "$base\\other", "$base/chat/completions/", "$base\n/new",
        ).forEach { input -> assertThrows(ModelError::class.java) { serviceAddress(input) } }
    }

    @Test fun neverReadsStoredKeyForAnotherOriginPortOrPath() {
        var reads = 0
        val read = {
            reads++
            "old-token"
        }
        listOf("$base/other", "https://model.example:8443/v1", "https://model.example.fake/v1")
            .forEach { address ->
                assertThrows(ModelError::class.java) { Service.resolve(address, "", base, read) }
                assertEquals("new-token", Service.resolve(address, "new-token", base, read).key)
            }
        assertEquals(0, reads)
        assertEquals("old-token", Service.resolve("$base/", "", base, read).key)
        assertEquals(1, reads)
    }

    @Test fun buildsBoundBearerRequestsAndRefusesHeaderInjection() {
        assertThrows(ModelError::class.java) { Service.resolve(base, "a\nb", null) { error("no key") } }
        val service = Service.resolve(base, "test-key", null) { error("no key") }
        val list = service.requestBuilder("models").get().build()
        assertEquals("$base/models", list.url.toString())
        assertEquals("GET", list.method)
        val chat = service.chat(chatBody("sample", "你好"))
        assertEquals("$base/chat/completions", chat.url.toString())
        assertEquals("POST", chat.method)
        assertEquals("Bearer test-key", chat.header("Authorization"))
        assertFalse(chat.url.toString().contains("test-key"))
    }

    @Test fun questionHasExactlyOneMessageAndNoHistory() {
        val chat = chatBody(" sample ", "今天天气怎样？")
        assertEquals("sample", chat.getString("model"))
        assertFalse(chat.getBoolean("stream"))
        val messages = chat.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        assertEquals("今天天气怎样？", messages.getJSONObject(0).getString("content"))
        assertThrows(ModelError::class.java) { chatBody("   ", "question") }
    }

    @Test fun onlyUniqueShortChineseTermsReachTheRequest() {
        val terms = shortWords(listOf("取", "密码", "取", "牛奶", "学号", "1234", "a", "牛奶 ", "今天去买菜", "", "卡密"))
        assertEquals(listOf("取", "牛奶"), terms)
        val messages = suggestionBody("sample", terms).getJSONArray("messages")
        assertEquals(2, messages.length())
        val payload = JSONObject(messages.getJSONObject(1).getString("content"))
        assertEquals(2, payload.length())
        assertEquals("取", payload.getString("0"))
        assertEquals("牛奶", payload.getString("1"))
    }

    @Test fun ignoresExtraIdsUncertainAndMalformedSuggestions() {
        val words = listOf("牛奶", "洗", "报", "还", "早", "寄", "拿", "信")
        val raw = """{"0":"购买牛奶","1":"不确定","2":true,"3":"a","4":null,"5":"寄\n包裹","6":"${"拿".repeat(21)}","7":"密码","8":"无关"}"""
        assertEquals(mapOf("牛奶" to "购买牛奶"), suggestionTitles(words, "```json\n$raw\n```"))
        assertTrue(suggestionTitles(words, "{}").isEmpty())
        assertThrows(ModelError::class.java) { suggestionTitles(words, "invalid response") }
    }

    @Test fun filtersDuplicateAndInvalidModels() {
        val data = JSONObject("""{"data":[{"id":"z"},{"id":"a/b"},{"id":"z"},{"id":null},{"id":" "}]}""")
        assertEquals(listOf("a/b", "z"), modelIds(data))
        assertThrows(ModelError::class.java) { modelIds(JSONObject("""{"data":[]}""")) }
    }

    @Test fun nonTextResponseCannotPassConnectionTest() {
        val ok = JSONObject("""{"choices":[{"message":{"content":" 你好 "}}]}""")
        assertEquals("你好", chatText(ok))
        listOf("{}", """{"choices":[{"message":{"content":null}}]}""", """{"error":"secret"}""")
            .forEach { json -> assertThrows(ModelError::class.java) { chatText(JSONObject(json)) } }
    }

    @Test fun suppressesHttpErrorsAndLimitsDecodedReplySize() {
        fun response(code: Int, text: String) = Response.Builder()
            .request(Request.Builder().url(base).build())
            .protocol(Protocol.HTTP_1_1).code(code).message("private message")
            .body(text.toResponseBody()).build()
        listOf(301, 401, 403, 404, 429, 503).forEach { status ->
            val failure = assertThrows(ModelError::class.java) {
                response(status, "private error").use { it.readReply() }
            }
            assertFalse(failure.message.orEmpty().contains("private"))
        }
        assertThrows(ModelError::class.java) {
            response(200, "a".repeat(2 * 1024 * 1024 + 1)).use { it.readReply() }
        }
        assertEquals("{}", response(200, "{}").use { it.readReply() })
    }
}
