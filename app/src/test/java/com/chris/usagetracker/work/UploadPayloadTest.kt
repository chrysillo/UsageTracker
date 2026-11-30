package com.chris.usagetracker.work

import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.data.AppBattery
import com.chris.usagetracker.data.AppUsage
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.ScreenSession
import com.chris.usagetracker.data.Unlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Pins the field names the Worker reads (worker/src/index.ts, `Payload`). */
class UploadPayloadTest {
    private val day = LocalDate.of(2026, 11, 30)

    @Test
    fun bodyHasEveryTable() {
        val b = UploadPayload.body("id", day, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(
            setOf("device_id", "from_day", "app_usage", "screen_sessions", "unlocks", "battery_samples", "app_battery"),
            b.keys,
        )
        assertEquals("2026-11-30", b["from_day"])
    }

    @Test
    fun rowFieldsMatchTheWorker() {
        assertEquals(
            mapOf("day" to "2026-11-30", "pkg" to "p", "label" to "P", "fg_ms" to 60_000L, "launches" to 2, "last_used" to 5L),
            UploadPayload.appUsage(AppUsage(day, "p", "P", 60_000, 2, 5)),
        )
        assertEquals(mapOf("day" to "2026-11-30", "start" to 1L, "end" to 2L), UploadPayload.session(ScreenSession(day, 1, 2)))
        assertEquals(mapOf("day" to "2026-11-30", "count" to 3), UploadPayload.unlocks(Unlocks(day, 3)))
        assertEquals(
            setOf("ts", "level", "charging", "plug", "temp_c", "voltage_mv", "current_ua", "charge_uah"),
            UploadPayload.sample(BatterySample(1, 50f, false, 0, 30f, 4000, null, null)).keys,
        )
    }

    @Test
    fun missingCurrentReadingsStayNull() {
        val s = UploadPayload.sample(BatterySample(1, 50f, false, 0, 30f, 4000, null, null))
        assertTrue(s.containsKey("current_ua"))
        assertNull(s["current_ua"])
        assertNull(s["charge_uah"])
    }

    @Test
    fun batteryRowsCarryKeyAndMatchingUnit() {
        assertEquals(
            mapOf("day" to "2026-11-30", "pkg" to "~screen_off", "source" to "estimate", "amount" to 1.5, "unit" to "pct"),
            UploadPayload.appBattery(AppBattery(day, Consumer.ScreenOff, BatterySource.ESTIMATE, 1.5)),
        )
        assertEquals("mah", UploadPayload.appBattery(AppBattery(day, Consumer.App("p"), BatterySource.SYSTEM, 9.0))["unit"])
    }
}
