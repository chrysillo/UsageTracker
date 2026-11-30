package com.chris.usagetracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.chris.usagetracker.collect.Interval
import com.chris.usagetracker.collect.minutesByHour
import com.chris.usagetracker.data.Db
import java.time.LocalDate
import java.time.ZoneId

private class ScreenData(
    val dates: List<LocalDate>,
    val screenMsPerDay: List<Long>,
    val topLabels: List<String>,
    val stacks: List<List<Float>>, // minutes per day: top apps then "Other"
    val hourly: List<Float>, // minutes per hour of the last day
    val unlocks: List<Int>,
    val prevUnlocks: Int,
)

private fun loadScreen(db: Db, range: Range): ScreenData {
    val zone = ZoneId.systemDefault()
    val dates = range.dates()
    val from = dates.first().toString()
    val to = dates.last().toString()
    val usage = db.appUsage(from, to)
    val sessions = db.sessions(from, to)
    val unlocks = db.unlocks(from, to).associate { it.day to it.count }
    val prevFrom = dates.first().minusDays(range.days.toLong()).toString()
    val prevTo = dates.first().minusDays(1).toString()
    val prevUnlocks = db.unlocks(prevFrom, prevTo).sumOf { it.count }

    val labels = usage.associate { it.pkg to it.label }
    val top = usage.groupBy { it.pkg }.mapValues { (_, v) -> v.sumOf { it.fgMs } }
        .entries.sortedByDescending { it.value }.take(5).map { it.key }
    val byDay = usage.groupBy { it.day }
    val stacks = dates.map { d ->
        val rows = byDay[d.toString()].orEmpty()
        val parts = top.map { p -> rows.filter { it.pkg == p }.sumOf { it.fgMs } / 60_000f }
        parts + rows.filter { it.pkg !in top }.sumOf { it.fgMs } / 60_000f
    }
    val screenByDay = sessions.groupBy { it.day }.mapValues { (_, v) -> v.sumOf { it.end - it.start } }

    val hourly = minutesByHour(sessions.filter { it.day == to }.map { Interval("screen", it.start, it.end) }, zone)
    return ScreenData(
        dates, dates.map { screenByDay[it.toString()] ?: 0L }, top.map { labels[it] ?: it }, stacks,
        hourly, dates.map { unlocks[it.toString()] ?: 0 }, prevUnlocks,
    )
}

@Composable
fun ScreenTimeScreen(db: Db, range: Range, refresh: Int) {
    val data by load(range, refresh) { loadScreen(db, range) }
    val d = data ?: return
    val total = d.screenMsPerDay.sum()
    Column {
        Section(
            "Screen time ${formatDuration(total)}",
            if (range.days > 1) "Average ${formatDuration(total / range.days)} per day" else "Time with the screen on today",
        ) {
            if (d.stacks.all { it.sum() == 0f }) {
                Empty("No app usage recorded for this period yet.")
            } else {
                StackedBarChart(
                    d.stacks, SeriesColors.take(d.topLabels.size) + OtherColor,
                    d.dates.map { it.short() }, { formatDuration((it * 60_000).toLong()) },
                )
                d.topLabels.forEachIndexed { i, l -> LegendItem(SeriesColors[i], l) }
                LegendItem(OtherColor, "Other apps")
            }
        }
        Section("By hour", "Minutes with the screen on, ${d.dates.last().short().lowercase()}") {
            HourHeatmap(d.hourly, SeriesColors[0])
        }
        val unlocks = d.unlocks.sum()
        val trend = if (d.prevUnlocks > 0) {
            val pct = (unlocks - d.prevUnlocks) * 100 / d.prevUnlocks
            " · ${if (pct >= 0) "+" else ""}$pct% vs previous ${range.label.lowercase()}"
        } else ""
        Section("Unlocks $unlocks", "Per day$trend") {
            LineChart(
                d.unlocks.mapIndexed { i, v -> i.toFloat() to v.toFloat() },
                0f, (d.unlocks.size - 1).coerceAtLeast(1).toFloat(), 0f,
                (d.unlocks.maxOrNull() ?: 0).coerceAtLeast(1).toFloat(), SeriesColors[2],
                d.dates.map { it.short() }, { it.toInt().toString() }, dots = true,
            )
        }
    }
}
