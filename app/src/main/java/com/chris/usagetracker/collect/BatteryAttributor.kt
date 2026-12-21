package com.chris.usagetracker.collect

import com.chris.usagetracker.data.BatterySample
import java.time.LocalDate
import java.time.ZoneId

data class Sample(val ts: Long, val level: Float, val charging: Boolean)

fun BatterySample.toSample() = Sample(ts, level, charging)

/** What a share of the battery is charged to: an app, or drain not tied to a foreground app. */
sealed interface Consumer {
    /** Stored and uploaded form: the package name, or a `~` pseudo-package. */
    val key: String

    data class App(val pkg: String) : Consumer {
        override val key get() = pkg
    }

    data object ScreenOff : Consumer {
        override val key = "~screen_off"
    }

    data object ScreenOther : Consumer {
        override val key = "~screen_other"
    }

    companion object {
        fun of(key: String): Consumer = when (key) {
            ScreenOff.key -> ScreenOff
            ScreenOther.key -> ScreenOther
            else -> App(key)
        }
    }
}

/** One day's share for one consumer. */
data class DayConsumer(val day: LocalDate, val consumer: Consumer)

/** How much a minute with the screen off drains compared with a minute with it on. */
const val SCREEN_OFF_WEIGHT = 0.25

/**
 * Gaps longer than this between samples are not attributed. Background sampling is often held
 * back for hours (overnight in particular), so this is generous: a long gap still says how much
 * was lost while the phone sat locked.
 */
const val MAX_GAP_MS = 24 * 60 * 60 * 1000L

/**
 * Estimates battery use per consumer per day, in percentage points of battery.
 *
 * For each pair of consecutive samples while discharging, the level drop is split between the
 * screen-on and screen-off time in the interval (screen-off minutes weighted by [SCREEN_OFF_WEIGHT]).
 * The screen-on part is shared among apps by their foreground time; any rest goes to
 * [Consumer.ScreenOther], and the screen-off part goes to [Consumer.ScreenOff]. The interval
 * counts towards the day of its midpoint.
 */
fun attributeBattery(
    samples: List<Sample>,
    foreground: List<AppSpan>,
    screenOn: List<TimeRange>,
    zone: ZoneId,
): Map<DayConsumer, Double> {
    val out = HashMap<DayConsumer, Double>()
    for ((a, b) in dischargePairs(samples)) {
        val drop = (a.level - b.level).toDouble()
        if (drop <= 0) continue
        val length = b.ts - a.ts

        val on = screenOn.sumOf { overlap(a.ts, b.ts, it) }.coerceAtMost(length)
        val off = length - on
        val onPart = drop * on / (on + SCREEN_OFF_WEIGHT * off)
        val day = midpointDay(a, b, zone)
        fun put(c: Consumer, v: Double) { if (v > 0) out.merge(DayConsumer(day, c), v, Double::plus) }

        put(Consumer.ScreenOff, drop - onPart)
        if (on > 0) {
            val perApp = HashMap<String, Long>()
            for (i in foreground) {
                val o = overlap(a.ts, b.ts, i)
                if (o > 0) perApp.merge(i.pkg, o, Long::plus)
            }
            val appTotal = perApp.values.sum().coerceAtMost(on)
            val scale = if (perApp.values.sum() > on) on.toDouble() / perApp.values.sum() else 1.0
            perApp.forEach { (pkg, ms) -> put(Consumer.App(pkg), onPart * ms * scale / on) }
            put(Consumer.ScreenOther, onPart * (on - appTotal) / on)
        }
    }
    return out
}

/** Battery drained while the screen was off: percentage points and the screen-off time they cover. */
data class OffDrain(val points: Double, val ms: Long) {
    val perHour get() = if (ms > 0) points / (ms / 3_600_000.0) else 0.0
}

/** Readings at least this much screen-off are idle stretches: the whole drop is idle drain. */
const val IDLE_SHARE = 0.9

/**
 * Screen-off drain while unplugged, split the same way as [attributeBattery], except that a
 * stretch the screen was almost entirely off for (overnight, say) counts in full: weighting it
 * would hide a phone that drains fast while locked. Only pairs of readings that pass [include] count.
 */
fun screenOffDrain(
    samples: List<Sample>,
    screenOn: List<TimeRange>,
    include: (Sample, Sample) -> Boolean = { _, _ -> true },
): OffDrain {
    var points = 0.0
    var ms = 0L
    for ((a, b) in dischargePairs(samples)) {
        if (!include(a, b)) continue
        val length = b.ts - a.ts
        val on = screenOn.sumOf { overlap(a.ts, b.ts, it) }.coerceAtMost(length)
        val off = length - on
        if (off <= 0) continue
        ms += off
        val drop = (a.level - b.level).toDouble()
        if (drop <= 0) continue
        points += if (off >= IDLE_SHARE * length) drop else drop * SCREEN_OFF_WEIGHT * off / (on + SCREEN_OFF_WEIGHT * off)
    }
    return OffDrain(points, ms)
}

/**
 * Consecutive readings that show a discharge and are close enough together to compare. When only
 * one of them was on the charger, a lower level still means the phone ran on battery in between;
 * the time on the charger is unknown, so the rate comes out low rather than the drop being lost.
 */
fun dischargePairs(samples: List<Sample>): List<Pair<Sample, Sample>> =
    samples.sortedBy { it.ts }.zipWithNext().filter { (a, b) ->
        val discharged = if (a.charging || b.charging) a.charging != b.charging && b.level < a.level else true
        discharged && b.ts - a.ts in 1..MAX_GAP_MS
    }

/** A pair of readings counts towards the day of its midpoint. */
fun midpointDay(a: Sample, b: Sample, zone: ZoneId): LocalDate = dayOf(a.ts + (b.ts - a.ts) / 2, zone)

/** Average drain while unplugged, in percentage points per hour, by day. */
fun drainPerHourByDay(samples: List<Sample>, zone: ZoneId): Map<LocalDate, Double> {
    val drop = HashMap<LocalDate, Double>()
    val ms = HashMap<LocalDate, Long>()
    for ((a, b) in dischargePairs(samples)) {
        val day = midpointDay(a, b, zone)
        drop.merge(day, (a.level - b.level).coerceAtLeast(0f).toDouble(), Double::plus)
        ms.merge(day, b.ts - a.ts, Long::plus)
    }
    return ms.mapValues { (day, t) -> drop.getValue(day) / (t / 3_600_000.0) }
}

/** Spans from a charging reading to the next unplugged one; one still open ends at the last reading. */
fun chargingSpans(samples: List<Sample>): List<Span> {
    val out = ArrayList<Span>()
    var start: Long? = null
    for (s in samples.sortedBy { it.ts }) {
        if (s.charging && start == null) start = s.ts
        if (!s.charging && start != null) {
            out += Span(start, s.ts)
            start = null
        }
    }
    start?.let { out += Span(it, samples.maxOf { s -> s.ts }) }
    return out
}
