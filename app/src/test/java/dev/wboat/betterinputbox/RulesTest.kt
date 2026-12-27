package dev.wboat.betterinputbox

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class RulesTest {
    @Test fun standaloneWordsOnly() {
        val known = setOf("洗", "快递")
        assertEquals(listOf("洗"), Rules.split("洗", known))
        assertEquals(listOf("快递", "电话", "洗"), Rules.split("快递 电话、洗", known))
        assertEquals(listOf("洗", "洗"), Rules.split("洗 洗", known))
        for (full in listOf("今天洗了衣服", "我洗完了", "他说，洗", "洗衣机", "洗.jpg", "‘洗’", "洗\n洗", "我 洗 了", "x = '洗'", "https://example.org/洗", "洗，")) {
            assertNull(full, Rules.split(full, known))
        }
    }
    @Test fun protectsEmbeddedSecrets() {
        for (s in listOf("通知中附有取件码 0000", "课程资料的密码是123456", "foo@example.test", "000000", "key sk-" + "a".repeat(24))) assertTrue(s, Rules.sensitive(s))
        assertFalse(Rules.sensitive("周五交报告"))
    }
    @Test fun midnightIsNotTheEndOfToday() {
        val early = ZonedDateTime.parse("2026-12-28T03:59:00+08:00[Asia/Shanghai]")
        val now = early.toInstant().toEpochMilli()
        assertEquals(LocalDate.parse("2026-12-27"), diaryDate(now, 4, early.zone))
        assertEquals(now + 60_000L, nextBoundary(now, 4, early.zone))
        assertEquals(LocalDate.parse("2026-12-28"), diaryDate(now + 60_000L, 4, early.zone))
        assertEquals(LocalDate.parse("2026-12-28"), diaryDate(now, 0, early.zone))
    }
    @Test fun wholeMessageClassification() {
        assertEquals(Topic.STUDY, Rules.classify("社会学期末复习范围"))
        assertEquals(Topic.DIARY, Rules.classify("今天心情很好"))
        assertEquals(Topic.LINK, Rules.classify("github.com/example/app"))
        assertEquals(Topic.QUESTION, Rules.classify("这是为什么？"))
    }
}
