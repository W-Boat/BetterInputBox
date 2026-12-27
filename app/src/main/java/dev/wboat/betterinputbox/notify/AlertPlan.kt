package dev.wboat.betterinputbox.notify

import dev.wboat.betterinputbox.Rules

data class AlertItem(val id: Long, val title: String, val due: Long?, val today: Boolean)

// The same task can be rescheduled. A change of title alone must not ring again.
internal val AlertItem.reminderKey: String get() = "$id:$due"

internal data class ReminderPlan(
    val next: Long?,
    val handled: Set<String>,
    val visible: List<AlertItem>,
    val ring: Boolean,
)

/** Only one alarm is needed. When it fires, use the latest database snapshot, never an
 * alarm's copy of a task. A late alarm can therefore cover several missed deadlines. */
internal fun planReminders(
    items: List<AlertItem>,
    now: Long,
    enabled: Boolean,
    handled: Set<String>,
    displayed: Set<String>,
    enabledSince: Long = Long.MIN_VALUE,
): ReminderPlan {
    val keep = mutableSetOf<String>()
    val visible = mutableListOf<AlertItem>()
    var next: Long? = null
    var ring = false
    for (item in items) {
        val due = item.due ?: continue
        val key = item.reminderKey
        when {
            key in handled -> {
                // Retain the receipt across a clock rollback, even after dismissal.
                keep += key
                if (enabled && key in displayed && due <= now) visible += item
            }
            due <= now -> {
                keep += key
                if (enabled && due >= enabledSince) {
                    ring = true
                    visible += item
                }
            }
            enabled && (next == null || due < next) -> next = due
        }
    }
    return ReminderPlan(next, keep, visible.sortedByDescending { it.due }, ring)
}

internal fun captureText(raw: CharSequence?): String? = raw
    ?.takeIf { it.length <= 4096 }
    ?.toString()?.trim()?.takeIf { it.isNotEmpty() }

private val spaces = Regex("\\s+")

internal fun AlertItem.notificationTitle(): String {
    if (Rules.sensitive(title)) return "私密事项"
    val end = title.length.coerceAtMost(160)
    val clipped = if (end == title.length) title else {
        val boundary = if (title[end - 1].isHighSurrogate()) end - 1 else end
        title.substring(0, boundary) + "…"
    }
    return clipped.replace(spaces, " ").trim().ifBlank { "未命名事项" }
}
