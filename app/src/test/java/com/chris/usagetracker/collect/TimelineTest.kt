package com.chris.usagetracker.collect

import com.chris.usagetracker.collect.EventType.ACTIVITY_PAUSED
import com.chris.usagetracker.collect.EventType.ACTIVITY_RESUMED
import com.chris.usagetracker.collect.EventType.KEYGUARD_HIDDEN
import com.chris.usagetracker.collect.EventType.SCREEN_INTERACTIVE
import com.chris.usagetracker.collect.EventType.SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class TimelineTest {
    private val min = 60_000L

    @Test
    fun foregroundScreenLaunchesAndUnlocks() {
        val ev = listOf(
            Ev(0, SCREEN_INTERACTIVE, "android"),
            Ev(1 * min, KEYGUARD_HIDDEN, "android"),
            Ev(2 * min, ACTIVITY_RESUMED, "a", "A1"),
            Ev(5 * min, ACTIVITY_RESUMED, "a", "A2"),
            Ev(6 * min, ACTIVITY_PAUSED, "a", "A1"),
            Ev(8 * min, ACTIVITY_PAUSED, "a", "A2"),
            Ev(8 * min, ACTIVITY_RESUMED, "b", "B"),
            Ev(10 * min, SCREEN_NON_INTERACTIVE, "android"),
        )
        val t = buildTimeline(ev, 0, 60 * min)
        assertEquals(listOf(Interval("a", 2 * min, 8 * min), Interval("b", 8 * min, 10 * min)), t.foreground)
        assertEquals(listOf(Interval("screen", 0, 10 * min)), t.screenOn)
        assertEquals(listOf("a", "b"), t.launches.map { it.first })
        assertEquals(1, t.unlocks.size)
    }

    @Test
    fun appOpenBeforeWindowIsClipped() {
        val ev = listOf(
            Ev(-5 * min, SCREEN_INTERACTIVE, "android"),
            Ev(-4 * min, ACTIVITY_RESUMED, "a"),
            Ev(3 * min, ACTIVITY_PAUSED, "a"),
        )
        val t = buildTimeline(ev, 0, 10 * min)
        assertEquals(listOf(Interval("a", 0, 3 * min)), t.foreground)
        assertEquals(listOf(Interval("screen", 0, 10 * min)), t.screenOn)
        assertEquals(0, t.launches.size)
    }

    @Test
    fun splitsAtMidnight() {
        val day = 24 * 60 * min
        val parts = splitByDay(Interval("a", day - 10 * min, day + 5 * min), ZoneOffset.UTC)
        assertEquals(listOf("1970-01-01", "1970-01-02"), parts.map { it.first })
        assertEquals(listOf(10 * min, 5 * min), parts.map { it.second.length })
    }

    @Test
    fun batteryDropSharedByScreenAndApps() {
        val samples = listOf(Sample(0, 100f, false), Sample(60 * min, 90f, false))
        val screen = listOf(Interval("screen", 0, 30 * min))
        val fg = listOf(Interval("a", 0, 20 * min), Interval("b", 20 * min, 30 * min))
        val r = attributeBattery(samples, fg, screen, ZoneOffset.UTC)
        val d = "1970-01-01"
        // on = 30, off = 30 weighted 0.25 -> on share = 30 / 37.5 = 0.8 of a 10 point drop
        assertEquals(2.0, r.getValue(d to SCREEN_OFF), 1e-9)
        assertEquals(8.0 * 2 / 3, r.getValue(d to "a"), 1e-9)
        assertEquals(8.0 / 3, r.getValue(d to "b"), 1e-9)
        assertEquals(10.0, r.values.sum(), 1e-9)
    }

    @Test
    fun chargingAndLongGapsAreIgnored() {
        val samples = listOf(
            Sample(0, 50f, true), Sample(30 * min, 60f, false),
            Sample(30 * min + MAX_GAP_MS + 1, 40f, false),
        )
        assertEquals(emptyMap<Any, Any>(), attributeBattery(samples, emptyList(), emptyList(), ZoneOffset.UTC))
    }
}
