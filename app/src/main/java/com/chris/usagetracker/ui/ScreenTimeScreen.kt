package com.chris.usagetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
    val hourly: List<Float>, // minutes per hour of the last day
    val unlocks: List<Int>,
    val prevUnlocks: Int,
)

private fun loadScreen(db: Db, range: Range): ScreenData {
    val zone = ZoneId.systemDefault()
    val dates = range.dates()
    val from = dates.first()
    val to = dates.last()
    val usage = db.appUsage(from, to)
    val sessions = db.sessions(from, to)
    val unlocks = db.unlocks(from, to).associate { it.day to it.count }
    val prevFrom = from.minusDays(range.days.toLong())
    val prevTo = from.minusDays(1)
    val prevUnlocks = db.unlocks(prevFrom, prevTo).sumOf { it.count }
    val prevScreen = db.sessions(prevFrom, prevTo).sumOf { it.end - it.start }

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

    val hourly = minutesByHour(sessions.filter { it.day == to }, zone)
    return ScreenData(
        dates, dates.map { screenByDay[it] ?: 0L }, prevScreen, top.map { labels[it] ?: it }, top.map { totals.getValue(it) },
        totals.filterKeys { it !in top }.values.sum(), stacks, hourly, dates.map { unlocks[it] ?: 0 }, prevUnlocks,
    )
}

@Composable
fun ScreenTimeScreen(db: Db, range: Range, refresh: Int) {
    val data by load(range, refresh) { loadScreen(db, range) }
    val d = data ?: return Loading()
    val p = LocalPalette.current
    val total = d.screenMsPerDay.sum()
    val period = range.label.lowercase()
    Column {
        Text(formatDuration(total), style = Type.display, color = p.ink, modifier = Modifier.padding(top = 22.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // Average over days that have data, so a fresh install or a gap doesn't drag it down.
            val recorded = d.screenMsPerDay.count { it > 0 }
            Cap(
                when {
                    range.days == 1 -> "Screen on today"
                    recorded in 1 until range.days -> "Avg ${formatDuration(total / recorded)} / day · $recorded days"
                    else -> "Avg ${formatDuration(total / range.days)} / day"
                },
                color = p.ink,
            )
            percentChange(total, d.prevScreenMs)?.let { Chip("${if (it >= 0) "+" else ""}$it% vs previous $period") }
        }

        Section(1, "Top apps per day", "minutes") {
            if (d.stacks.all { it.sum() == 0f }) {
                Empty("No app usage recorded for this period yet.")
            } else {
                val colors = p.series.take(d.topLabels.size) + p.other
                val days = d.dates.map { it.axis(range) }
                StackedBars(d.stacks, colors, { minutes(it) }, description = "Time in apps per day: " + describeDays(days, d.stacks.map { it.sum() }, ::minutes))
                AxisLabels(days)
                LegendGrid(
                    d.topLabels.mapIndexed { i, l -> Triple(p.series[i], l, formatDuration(d.topTotals[i])) } +
                        Triple(p.other, "Other apps", formatDuration(d.otherTotal)),
                )
            }
        }

        val peak = d.hourly.indices.maxByOrNull { d.hourly[it] }?.takeIf { d.hourly[it] > 0 }
        Section(2, "By hour, ${d.dates.last().short().lowercase()}", peak?.let { "peak %02d:00 · %s".format(it, minutes(d.hourly[it])) } ?: "") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                HourClock(d.hourly, minutes(d.hourly.sum()), "screen on")
            }
        }

        val unlocks = d.unlocks.sum()
        Section(3, "Unlocks", percentChange(unlocks.toLong(), d.prevUnlocks.toLong())?.let { "${if (it >= 0) "+" else ""}$it% vs previous $period" } ?: "per day") {
            Text("$unlocks", style = Type.figure.copy(fontSize = 40.sp), color = p.ink)
            val prevAvg = if (d.prevUnlocks > 0) d.prevUnlocks.toFloat() / range.days else null
            TrendLine(d.unlocks.map { it.toFloat() }, p.ink, p.ink, p.screenOn, Modifier.padding(top = 6.dp), reference = prevAvg,
                description = "Unlocks per day: " + describeDays(d.dates.map { it.axis(range) }, d.unlocks.map { it.toFloat() }) { "${it.toInt()}" })
            if (d.unlocks.size <= 7) ValueLabelsBelow(d.unlocks.map { "$it" }) else AxisLabels(d.dates.map { it.axis(range) })
            prevAvg?.let { Cap("- - - previous $period, %.0f a day".format(it), Modifier.padding(top = 8.dp), color = p.ink3) }
        }
    }
}

/** Per-day values under a trend line, in the same columns as the points. */
@Composable
fun ValueLabelsBelow(labels: List<String>) {
    Column(Modifier.padding(top = 2.dp)) { ValueLabels(labels) }
}
