package com.chris.usagetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chris.usagetracker.collect.minutesByHour
import com.chris.usagetracker.data.Db
import java.time.LocalDate
import java.time.ZoneId

private class ScreenData(
    val dates: List<LocalDate>,
    val screenMsPerDay: List<Long>,
    val prevScreenMs: Long,
    val topLabels: List<String>,
    val topTotals: List<Long>,
    val otherTotal: Long,
    val stacks: List<List<Float>>, // minutes per day: top apps then "Other"
    val hourly: List<Float>, // average minutes per hour of a recorded day
    val unlocks: List<Int>,
    val prevUnlocks: Int,
)

private fun loadScreen(db: Db, range: Range, end: LocalDate): ScreenData {
    val zone = ZoneId.systemDefault()
    val dates = range.dates(end, db.firstDay())
    val from = dates.first()
    val to = dates.last()
    val usage = db.appUsage(from, to)
    val sessions = db.sessions(from, to)
    val unlocks = db.unlocks(from, to).associate { it.day to it.count }
    val prev = range.previous(dates)
    val prevUnlocks = prev?.let { (a, b) -> db.unlocks(a, b).sumOf { it.count } } ?: 0
    val prevScreen = prev?.let { (a, b) -> db.sessions(a, b).sumOf { it.end - it.start } } ?: 0L

    val labels = usage.associate { it.pkg to it.label }
    val totals = usage.groupBy { it.pkg }.mapValues { (_, v) -> v.sumOf { it.fgMs } }
    val top = totals.entries.sortedByDescending { it.value }.take(5).map { it.key }
    val byDay = usage.groupBy { it.day }
    val stacks = dates.map { d ->
        val rows = byDay[d].orEmpty()
        val parts = top.map { p -> rows.filter { it.pkg == p }.sumOf { it.fgMs } / 60_000f }
        parts + rows.filter { it.pkg !in top }.sumOf { it.fgMs } / 60_000f
    }
    val screenByDay = sessions.groupBy { it.day }.mapValues { (_, v) -> v.sumOf { it.end - it.start } }

    val recorded = screenByDay.count { it.value > 0 }.coerceAtLeast(1)
    val hourly = minutesByHour(sessions, zone).map { it / recorded }
    return ScreenData(
        dates, dates.map { screenByDay[it] ?: 0L }, prevScreen, top.map { labels[it] ?: it }, top.map { totals.getValue(it) },
        totals.filterKeys { it !in top }.values.sum(), stacks, hourly, dates.map { unlocks[it] ?: 0 }, prevUnlocks,
    )
}

@Composable
fun ScreenTimeScreen(db: Db, range: Range, end: LocalDate, refresh: Int, filter: @Composable () -> Unit) {
    val data by load(range, end, refresh) { loadScreen(db, range, end) }
    filter()
    val d = data ?: return Loading()
    val p = LocalPalette.current
    val total = d.screenMsPerDay.sum()
    val period = range.noun
    Column {
        val peak = d.hourly.indices.maxByOrNull { d.hourly[it] }?.takeIf { d.hourly[it] > 0 }
        Section(1, if (range == Range.DAY) "By hour, ${end.short().lowercase()}" else "By hour, average day", peak?.let { "peak %02d:00 · %s".format(it, minutes(d.hourly[it])) } ?: "minutes") {
            if (d.hourly.all { it == 0f }) {
                Empty("No screen time recorded for this period yet.")
            } else {
                StackedBars(d.hourly.map { listOf(it) }, listOf(p.screenOn), { minutes(it) },
                    description = "Minutes on screen by hour: " + d.hourly.mapIndexed { h, m -> "%02d:00 %s".format(h, minutes(m)) }.joinToString(", "))
                AxisLabels((0 until 24).map { "%02d:00".format(it) }, emphasiseLast = false)
            }
        }

        // Average over days that have data, so a fresh install or a gap doesn't drag it down.
        val recorded = d.screenMsPerDay.count { it > 0 }
        val avg = if (recorded > 0) total / recorded else 0L
        Row(Modifier.padding(top = 22.dp), verticalAlignment = Alignment.Bottom) {
            Text(formatDuration(if (range == Range.DAY) total else avg), style = Type.display, color = p.ink)
            if (range != Range.DAY) Cap("/ day", Modifier.padding(start = 8.dp, bottom = 10.dp))
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cap(
                when {
                    range == Range.DAY -> if (end == LocalDate.now()) "Screen on today" else "Screen on ${end.short()}"
                    recorded in 1 until d.dates.size -> "Total ${formatDuration(total)} · $recorded days"
                    else -> "Total ${formatDuration(total)}"
                },
                color = p.ink,
            )
            percentChange(total, d.prevScreenMs)?.let { Chip("${if (it >= 0) "+" else ""}$it% vs previous $period") }
        }

        Section(2, "Top apps per day", "minutes") {
            if (d.stacks.all { it.sum() == 0f }) {
                Empty("No app usage recorded for this period yet.")
            } else {
                val colors = p.series.take(d.topLabels.size) + p.other
                val days = d.dates.map { it.axis(d.dates.size) }
                StackedBars(d.stacks, colors, { minutes(it) }, description = "Time in apps per day: " + describeDays(days, d.stacks.map { it.sum() }, ::minutes))
                AxisLabels(days)
                LegendGrid(
                    d.topLabels.mapIndexed { i, l -> Triple(p.series[i], l, formatDuration(d.topTotals[i])) } +
                        Triple(p.other, "Other apps", formatDuration(d.otherTotal)),
                )
            }
        }

        val unlocks = d.unlocks.sum()
        Section(3, "Unlocks", percentChange(unlocks.toLong(), d.prevUnlocks.toLong())?.let { "${if (it >= 0) "+" else ""}$it% vs previous $period" } ?: "per day") {
            Text("$unlocks", style = Type.figure.copy(fontSize = 40.sp), color = p.ink)
            val prevAvg = if (d.prevUnlocks > 0) d.prevUnlocks.toFloat() / d.dates.size else null
            TrendLine(d.unlocks.map { it.toFloat() }, p.ink, p.ink, p.screenOn, Modifier.padding(top = 6.dp), reference = prevAvg,
                description = "Unlocks per day: " + describeDays(d.dates.map { it.axis(d.dates.size) }, d.unlocks.map { it.toFloat() }) { "${it.toInt()}" })
            if (d.unlocks.size <= 7) ValueLabelsBelow(d.unlocks.map { "$it" }) else AxisLabels(d.dates.map { it.axis(d.dates.size) })
            prevAvg?.let { Cap("- - - previous $period, %.0f a day".format(it), Modifier.padding(top = 8.dp), color = p.ink3) }
        }

    }
}

/** Per-day values under a trend line, in the same columns as the points. */
@Composable
fun ValueLabelsBelow(labels: List<String>) {
    Column(Modifier.padding(top = 2.dp)) { ValueLabels(labels) }
}
