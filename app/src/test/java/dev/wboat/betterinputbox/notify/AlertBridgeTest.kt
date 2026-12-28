package dev.wboat.betterinputbox.notify

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertBridgeTest {
    private val options = AlertOptions(ongoing = false, reminders = true, onLockScreen = false)

    @Test fun statusExposesOnlyBooleansAndDistinguishesPermissionFromBlockedChannels() {
        val access = AlertAccess(true, true, false, true, false)
        val status = options.status(access)
        val expected = mapOf(
            "permission" to true, "enabled" to true, "ongoing" to false, "reminders" to true,
            "todayBlocked" to false, "dueBlocked" to true, "exact" to false, "onLockScreen" to false,
        )
        assertEquals(expected.keys, status.keys().asSequence().toSet())
        expected.forEach { (key, value) -> assertEquals(value, status.get(key)) }
        val blocked = options.status(access.copy(enabled = false, dueBlocked = false))
        assertTrue(blocked.getBoolean("permission"))
        assertFalse(blocked.getBoolean("enabled"))
    }

    @Test fun changingOneOptionPreservesTheOthers() {
        val starting = options.copy(reminders = false, onLockScreen = true)
        val first = JSONObject().put("ongoing", true)
        validateSetting(first)
        val ongoing = starting.changed(first)
        assertEquals(starting.copy(ongoing = true), ongoing)
        val privacy = JSONObject().put("onLockScreen", false)
        validateSetting(privacy)
        assertEquals(ongoing.copy(onLockScreen = false), ongoing.changed(privacy))
        val reminder = JSONObject().put("reminders", true)
        validateSetting(reminder)
        assertEquals(ongoing.copy(reminders = true), ongoing.changed(reminder))
    }

    @Test fun invalidOrAmbiguousValuesCannotEnableAnOption() {
        listOf(
            JSONObject(),
            JSONObject().put("exact", true),
            JSONObject().put("ongoing", 1),
            JSONObject().put("onLockScreen", "true"),
            JSONObject().put("reminders", JSONObject.NULL),
            JSONObject().put("ongoing", true).put("onLockScreen", true),
        ).forEach { args -> assertThrows(IllegalArgumentException::class.java) { validateSetting(args) } }
    }
}
