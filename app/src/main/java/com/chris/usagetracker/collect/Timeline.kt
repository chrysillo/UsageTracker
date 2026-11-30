package com.chris.usagetracker.collect

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** One usage event, copied out of UsageEvents so the logic below can run in plain unit tests. */
data class Ev(val ts: Long, val type: Int, val pkg: String, val cls: String = "")

/** A span of time belonging to [key]: a package name for foreground spans, "screen" for screen-on spans. */
data class Interval(val key: String, val start: Long, val end: Long) {
    val length get() = end - start
}

data class Timeline(
    val foreground: List<Interval>,
    val screenOn: List<Interval>,
    val launches: List<Pair<String, Long>>,
    val unlocks: List<Long>,
)

/** UsageEvents.Event type constants, repeated here so tests don't need the Android framework. */
object EventType {
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val SCREEN_INTERACTIVE = 15
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_HIDDEN = 18
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26
}

/**
 * Turns raw usage events into foreground spans per app, screen-on spans, launches and unlocks,
 * clipped to [from, to). Events before [from] are used only to know what was already open.
 */
fun buildTimeline(events: List<Ev>, from: Long, to: Long): Timeline {
    val fg = ArrayList<Interval>()
    val screen = ArrayList<Interval>()
    val launches = ArrayList<Pair<String, Long>>()
    val unlocks = ArrayList<Long>()

    val openActivities = HashMap<String, MutableSet<String>>()
    val openSince = HashMap<String, Long>()
    var screenSince: Long? = null
    var sawScreenEvent = false
    var lastPkg: String? = null

    fun add(list: MutableList<Interval>, key: String, s: Long, e: Long) {
        val s2 = maxOf(s, from)
        val e2 = minOf(e, to)
        if (e2 > s2) list += Interval(key, s2, e2)
    }
    fun closeApp(pkg: String, t: Long) {
        openActivities.remove(pkg)
        openSince.remove(pkg)?.let { add(fg, pkg, it, t) }
    }
    fun closeAllApps(t: Long) = openSince.keys.toList().forEach { closeApp(it, t) }
    fun closeScreen(t: Long) {
        val since = screenSince ?: if (!sawScreenEvent) from else null
        if (since != null) add(screen, "screen", since, t)
        screenSince = null
    }

    for (e in events.sortedBy { it.ts }) {
        if (e.ts >= to) break
        when (e.type) {
            EventType.ACTIVITY_RESUMED -> {
                val acts = openActivities.getOrPut(e.pkg) { HashSet() }
                if (acts.isEmpty()) openSince[e.pkg] = e.ts
                acts += e.cls
                if (lastPkg != e.pkg && e.ts >= from) launches += e.pkg to e.ts
                lastPkg = e.pkg
            }
            EventType.ACTIVITY_PAUSED, EventType.ACTIVITY_STOPPED -> {
                val acts = openActivities[e.pkg] ?: continue
                acts -= e.cls
                if (acts.isEmpty()) closeApp(e.pkg, e.ts)
            }
            EventType.SCREEN_INTERACTIVE -> {
                if (screenSince == null) screenSince = e.ts
                sawScreenEvent = true
            }
            EventType.SCREEN_NON_INTERACTIVE -> {
                closeScreen(e.ts)
                sawScreenEvent = true
                closeAllApps(e.ts)
                lastPkg = null
            }
            EventType.KEYGUARD_HIDDEN -> if (e.ts >= from) unlocks += e.ts
            EventType.DEVICE_SHUTDOWN -> {
                closeScreen(e.ts)
                sawScreenEvent = true
                closeAllApps(e.ts)
                lastPkg = null
            }
        }
    }
    closeAllApps(to)
    if (screenSince != null || (!sawScreenEvent && fg.isNotEmpty())) closeScreen(to)
    return Timeline(fg, screen, launches, unlocks)
}

fun dayOf(ts: Long, zone: ZoneId): String = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString()

fun startOfDay(day: LocalDate, zone: ZoneId): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

/** Splits an interval at local midnights so each piece belongs to one day. */
fun splitByDay(i: Interval, zone: ZoneId): List<Pair<String, Interval>> {
    val out = ArrayList<Pair<String, Interval>>()
    var s = i.start
    while (s < i.end) {
        val date = Instant.ofEpochMilli(s).atZone(zone).toLocalDate()
        val e = minOf(i.end, startOfDay(date.plusDays(1), zone))
        out += date.toString() to Interval(i.key, s, e)
        s = e
    }
    return out
}

fun overlap(a: Long, b: Long, i: Interval): Long = maxOf(0L, minOf(b, i.end) - maxOf(a, i.start))

/** Minutes of [spans] falling in each local hour of the day (index 0..23). */
fun minutesByHour(spans: List<Interval>, zone: ZoneId): List<Float> {
    val out = FloatArray(24)
    for (s in spans) {
        var t = s.start
        while (t < s.end) {
            val zdt = Instant.ofEpochMilli(t).atZone(zone)
            val e = minOf(s.end, zdt.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli())
            out[zdt.hour] += (e - t) / 60_000f
            t = e
        }
    }
    return out.toList()
}
