package dev.wboat.betterinputbox.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertPlanTest {
    private val tea = AlertItem(1L, "买茶", 100L, true)
    private val train = AlertItem(2L, "买车票", 200L, false)

    private fun plan(
        items: List<AlertItem>,
        now: Long,
        handled: Set<String> = emptySet(),
        displayed: Set<String> = emptySet(),
        enabled: Boolean = true,
        since: Long = Long.MIN_VALUE,
    ) = planReminders(items, now, enabled, handled, displayed, since)

    @Test fun onlyEarliestDeadlineIsScheduledEvenAcrossJournalDays() {
        val pending = plan(listOf(train, tea, tea.copy(id = 3L, due = null)), 99L)
        assertEquals(100L, pending.next)
        assertFalse(pending.ring)
        val due = plan(listOf(tea, train), 100L)
        assertEquals(listOf(tea), due.visible)
        assertEquals(200L, due.next)
        assertTrue(due.ring)
    }

    @Test fun lateDeliveryCoalescesAndRestartDoesNotReplayDismissedItems() {
        val items = listOf(tea, train, tea.copy(id = Long.MAX_VALUE))
        val afterBoot = plan(items, 300L)
        assertTrue(afterBoot.ring)
        assertEquals(3, afterBoot.handled.size)
        assertEquals(train, afterBoot.visible.first())
        assertNull(afterBoot.next)
        val afterSwipe = plan(items, 301L, afterBoot.handled)
        assertFalse(afterSwipe.ring)
        assertTrue(afterSwipe.visible.isEmpty())
    }

    @Test fun repeatedSyncKeepsLatestTitleButDoesNotRingAgain() {
        val first = plan(listOf(tea), 100L)
        val renamed = tea.copy(title = "买绿茶")
        val repeat = plan(listOf(renamed), 100L, first.handled, first.handled)
        assertFalse(repeat.ring)
        assertEquals(listOf(renamed), repeat.visible)
    }

    @Test fun backupAfterExactAlarmDoesNotRingTwiceOrLoseTheNextDeadline() {
        val simultaneous = tea.copy(id = 3L, title = "取书")
        val items = listOf(tea, simultaneous, train)
        val exact = plan(items, 100L)
        assertTrue(exact.ring)
        assertEquals(listOf(tea, simultaneous), exact.visible)
        val backup = plan(items, 160L, exact.handled, exact.handled)
        assertFalse(backup.ring)
        assertEquals(exact.visible, backup.visible)
        assertEquals(200L, backup.next)
        val newDue = plan(listOf(simultaneous, train), 200L, backup.handled, backup.handled)
        assertTrue(newDue.ring)
        assertEquals(listOf(train, simultaneous), newDue.visible)
        assertNull(newDue.next)
    }

    @Test fun completionOrCancellationRemovesStaleRowsAndReschedulingCanRingAgain() {
        val delivered = plan(listOf(tea, train), 210L)
        val cancelled = plan(listOf(train.copy(due = null)), 210L, delivered.handled, delivered.handled)
        assertTrue(cancelled.visible.isEmpty())
        assertTrue(cancelled.handled.isEmpty())
        assertNull(cancelled.next)
        val moved = tea.copy(due = 400L)
        val pending = plan(listOf(moved), 220L, delivered.handled, delivered.handled)
        assertTrue(pending.visible.isEmpty())
        assertEquals(400L, pending.next)
        assertTrue(plan(listOf(moved), 400L, pending.handled).ring)
    }

    @Test fun rollbackDoesNotRescheduleAnAlreadyHandledInstant() {
        val delivered = plan(listOf(tea), 100L)
        val rewound = plan(listOf(tea, train), 50L, delivered.handled, delivered.handled)
        assertEquals(200L, rewound.next)
        assertTrue(rewound.visible.isEmpty())
        assertFalse(plan(listOf(tea, train), 101L, rewound.handled).ring)
    }

    @Test fun switchedOffRemindersDoNotAccumulateAnAlertBacklog() {
        val off = plan(listOf(tea, train), 110L, enabled = false)
        assertNull(off.next)
        assertTrue(off.visible.isEmpty())
        assertFalse(plan(listOf(tea, train), 220L, off.handled, since = 219L).ring)
        val enabledBeforeTrain = plan(listOf(tea, train), 220L, off.handled, since = 190L)
        assertEquals(listOf(train), enabledBeforeTrain.visible)
    }

    @Test fun remoteInputRejectsBlankAndOversizedTextWithoutTruncation() {
        assertNull(captureText(null))
        assertNull(captureText(" \t\n "))
        assertEquals("取快递", captureText(" \n取快递 "))
        val maximum = "字".repeat(4096)
        assertEquals(maximum, captureText(maximum))
        assertNull(captureText(maximum + "字"))
    }

    @Test fun titlesAreSingleLineRedactedAndDoNotSplitSurrogatePairs() {
        assertEquals("私密事项", tea.copy(title = "验证码 9876").notificationTitle())
        assertEquals("明天 开会", tea.copy(title = "明天\n\t开会").notificationTitle())
        val longTitle = "字".repeat(159)
        assertEquals(longTitle + "…", tea.copy(title = longTitle + "\uD840\uDC00尾").notificationTitle())
    }
}
