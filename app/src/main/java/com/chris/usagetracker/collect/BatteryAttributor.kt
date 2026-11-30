package com.chris.usagetracker.collect

import java.time.ZoneId

data class Sample(val ts: Long, val level: Float, val charging: Boolean)

/** Pseudo-packages for drain that isn't tied to a foreground app. */
const val SCREEN_OFF = "~screen_off"
const val SCREEN_OTHER = "~screen_other"

/** How much a minute with the screen off drains compared with a minute with it on. */
const val SCREEN_OFF_WEIGHT = 0.25

/** Gaps longer than this between samples (phone off, sampling skipped) are not attributed. */
const val MAX_GAP_MS = 6 * 60 * 60 * 1000L

/**
 * Estimates battery use per app per day, in percentage points of battery.
 *
 * For each pair of consecutive samples while discharging, the level drop is split between the
 * screen-on and screen-off time in the interval (screen-off minutes weighted by [SCREEN_OFF_WEIGHT]).
 * The screen-on part is shared among apps by their foreground time; any rest goes to [SCREEN_OTHER],
 * and the screen-off part goes to [SCREEN_OFF]. The interval counts towards the day of its midpoint.
 */
fun attributeBattery(
    samples: List<Sample>,
    foreground: List<Interval>,
    screenOn: List<Interval>,
    zone: ZoneId,
): Map<Pair<String, String>, Double> {
    val out = HashMap<Pair<String, String>, Double>()
    for ((a, b) in dischargePairs(samples)) {
        val drop = (a.level - b.level).toDouble()
        if (drop <= 0) continue
        val length = b.ts - a.ts

        val on = screenOn.sumOf { overlap(a.ts, b.ts, it) }.coerceAtMost(length)
        val off = length - on
        val onPart = drop * on / (on + SCREEN_OFF_WEIGHT * off)
        val day = midpointDay(a, b, zone)
        fun put(key: String, v: Double) { if (v > 0) out.merge(day to key, v, Double::plus) }

        put(SCREEN_OFF, drop - onPart)
        if (on > 0) {
            val perApp = HashMap<String, Long>()
            for (i in foreground) {
                val o = overlap(a.ts, b.ts, i)
                if (o > 0) perApp.merge(i.key, o, Long::plus)
            }
            val appTotal = perApp.values.sum().coerceAtMost(on)
            val scale = if (perApp.values.sum() > on) on.toDouble() / perApp.values.sum() else 1.0
            perApp.forEach { (pkg, ms) -> put(pkg, onPart * ms * scale / on) }
            put(SCREEN_OTHER, onPart * (on - appTotal) / on)
        }
    }
    return out
}

/** Consecutive readings taken while unplugged and close enough together to compare. */
fun dischargePairs(samples: List<Sample>): List<Pair<Sample, Sample>> =
    samples.sortedBy { it.ts }.zipWithNext().filter { (a, b) ->
        !a.charging && !b.charging && b.ts - a.ts in 1..MAX_GAP_MS
    }

/** A pair of readings counts towards the day of its midpoint. */
fun midpointDay(a: Sample, b: Sample, zone: ZoneId): String = dayOf(a.ts + (b.ts - a.ts) / 2, zone)

/** Average drain while unplugged, in percentage points per hour, by day. */
fun drainPerHourByDay(samples: List<Sample>, zone: ZoneId): Map<String, Double> {
    val drop = HashMap<String, Double>()
    val ms = HashMap<String, Long>()
    for ((a, b) in dischargePairs(samples)) {
        val day = midpointDay(a, b, zone)
        drop.merge(day, (a.level - b.level).coerceAtLeast(0f).toDouble(), Double::plus)
        ms.merge(day, b.ts - a.ts, Long::plus)
    }
    return ms.mapValues { (day, t) -> drop.getValue(day) / (t / 3_600_000.0) }
}

/** Spans from a charging reading to the next unplugged one; one still open ends at the last reading. */
fun chargingSpans(samples: List<Sample>): List<Pair<Long, Long>> {
    val out = ArrayList<Pair<Long, Long>>()
    var start: Long? = null
    for (s in samples.sortedBy { it.ts }) {
        if (s.charging && start == null) start = s.ts
        if (!s.charging && start != null) {
            out += start to s.ts
            start = null
        }
    }
    start?.let { out += it to samples.maxOf { s -> s.ts } }
    return out
}
