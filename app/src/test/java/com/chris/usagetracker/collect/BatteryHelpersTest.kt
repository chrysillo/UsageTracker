package com.chris.usagetracker.collect

import org.junit.Assert.assertEquals
import org.junit.Test
import com.chris.usagetracker.data.BatterySource
import java.time.LocalDate
import java.time.ZoneOffset

class BatteryHelpersTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val utc = ZoneOffset.UTC

    @Test
    fun dischargePairsSkipChargingAndLongGaps() {
        val s = listOf(
            Sample(0, 80f, false), Sample(hour, 78f, false), Sample(2 * hour, 79f, true),
            Sample(3 * hour, 90f, false), Sample(3 * hour + MAX_GAP_MS + 1, 70f, false),
        )
        assertEquals(listOf(0L to hour), dischargePairs(s).map { (a, b) -> a.ts to b.ts })
    }

    @Test
    fun dischargePairsKeepADropWithOneReadingOnTheCharger() {
        val s = listOf(
            Sample(0, 80f, true), Sample(hour, 79f, true), Sample(2 * hour, 60f, false),
            Sample(3 * hour, 50f, true), Sample(4 * hour, 70f, false), Sample(5 * hour, 75f, true),
        )
        assertEquals(listOf(hour to 2 * hour, 2 * hour to 3 * hour), dischargePairs(s).map { (a, b) -> a.ts to b.ts })
    }

    @Test
    fun screenOffDrainCountsOnlyIncludedPairs() {
        val s = listOf(Sample(0, 80f, false), Sample(hour, 78f, false), Sample(2 * hour, 73f, false))
        val d = screenOffDrain(s, emptyList()) { a, _ -> a.ts >= hour }
        assertEquals(OffDrain(5.0, hour), d)
    }

    @Test
    fun drainPerHourCountsTowardsMidpointDay() {
        val day = 24 * hour
        val s = listOf(Sample(day - hour, 50f, false), Sample(day + 3 * hour, 42f, false))
        // 8 points over 4 hours; midpoint is 01:00 on the second day.
        assertEquals(mapOf(LocalDate.of(1970, 1, 2) to 2.0), drainPerHourByDay(s, utc))
    }

    @Test
    fun chargingSpansCloseOnUnplugOrLastReading() {
        val s = listOf(
            Sample(0, 20f, false), Sample(hour, 30f, true), Sample(2 * hour, 60f, true),
            Sample(3 * hour, 59f, false), Sample(4 * hour, 50f, true), Sample(5 * hour, 70f, true),
        )
        assertEquals(listOf(Span(hour, 3 * hour), Span(4 * hour, 5 * hour)), chargingSpans(s))
    }

    @Test
    fun minutesByHourSplitsAtHourBoundaries() {
        val m = minutesByHour(listOf(Span(10 * hour + 50 * min, 12 * hour + 5 * min)), utc)
        assertEquals(10f, m[10], 1e-4f)
        assertEquals(60f, m[11], 1e-4f)
        assertEquals(5f, m[12], 1e-4f)
        assertEquals(75f, m.sum(), 1e-4f)
    }

    @Test
    fun consumerKeysRoundTrip() {
        for (c in listOf(Consumer.ScreenOff, Consumer.ScreenOther, Consumer.App("com.example"))) {
            assertEquals(c, Consumer.of(c.key))
        }
        assertEquals("~screen_off", Consumer.ScreenOff.key)
        assertEquals("~screen_other", Consumer.ScreenOther.key)
    }

    @Test
    fun batterySourceKeysAndUnitsMatchTheWorker() {
        assertEquals("estimate" to "pct", BatterySource.ESTIMATE.key to BatterySource.ESTIMATE.unit)
        assertEquals("system" to "mah", BatterySource.SYSTEM.key to BatterySource.SYSTEM.unit)
        for (s in BatterySource.entries) assertEquals(s, BatterySource.of(s.key))
    }

    @Test
    fun screenOffDrainCountsOnlyTheScreenOffShare() {
        val s = listOf(Sample(0, 80f, false), Sample(2 * hour, 70f, false))
        // One hour on, one off: off share is 0.25 / 1.25 of the 10-point drop.
        val d = screenOffDrain(s, listOf(Span(0, hour)))
        assertEquals(hour, d.ms)
        assertEquals(2.0, d.points, 1e-9)
        assertEquals(2.0, d.perHour, 1e-9)
    }

    @Test
    fun screenOffDrainCountsAnIdleStretchInFull() {
        val s = listOf(Sample(0, 80f, false), Sample(8 * hour, 60f, false))
        // Five minutes on in eight hours: the whole 20-point drop is idle drain.
        val d = screenOffDrain(s, listOf(Span(0, 5 * 60_000L)))
        assertEquals(20.0, d.points, 1e-9)
        assertEquals(20.0 / (8 * hour - 5 * 60_000L) * 3_600_000.0, d.perHour, 1e-9)
    }
}
