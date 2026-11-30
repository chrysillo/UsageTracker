package com.chris.usagetracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.TimeRange
import com.chris.usagetracker.collect.chargingSpans
import com.chris.usagetracker.collect.drainPerHourByDay
import com.chris.usagetracker.collect.startOfDay
import com.chris.usagetracker.collect.toSample
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.Db
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private class BatteryData(
    val dates: List<LocalDate>,
    val from: Long,
    val to: Long,
    val samples: List<BatterySample>,
    val charging: List<TimeRange>,
    val screenOn: List<TimeRange>,
    val drainPerHour: List<Float>,
    val estimate: List<Pair<String, Double>>, // name, percentage points
    val system: List<Pair<String, Double>>, // name, mAh
)

private fun loadBattery(db: Db, range: Range): BatteryData {
    val zone = ZoneId.systemDefault()
    val dates = range.dates()
    val from = startOfDay(dates.first(), zone)
    val to = System.currentTimeMillis()
    val samples = db.samples(from, to)
    val fromDay = dates.first()
    val toDay = dates.last()

    val readings = samples.map { it.toSample() }
    val charging = chargingSpans(readings)
    val drain = drainPerHourByDay(readings, zone)
    val drainPerHour = dates.map { (drain[it] ?: 0.0).toFloat() }

    val labels = db.appUsage(fromDay, toDay).associate { it.pkg to it.label }
    val battery = db.appBattery(fromDay, toDay)
    val estimate = battery.filter { it.source == BatterySource.ESTIMATE }.groupBy { it.consumer }
        .map { (c, v) -> displayName(c, labels) to v.sumOf { it.amount } }.sortedByDescending { it.second }
    val latestSystemDay = battery.filter { it.source == BatterySource.SYSTEM }.maxOfOrNull { it.day }
    val system = battery.filter { it.source == BatterySource.SYSTEM && it.day == latestSystemDay }
        .map { displayName(it.consumer, labels) to it.amount }.sortedByDescending { it.second }

    return BatteryData(
        dates, from, to, samples, charging,
        db.sessions(fromDay, toDay), drainPerHour, estimate, system,
    )
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun BatteryScreen(db: Db, range: Range, refresh: Int) {
    val data by load(range, refresh) { loadBattery(db, range) }
    val d = data ?: return
    val zone = ZoneId.systemDefault()
    val xLabels = if (range == Range.DAY) {
        listOf(d.from, (d.from + d.to) / 2, d.to).map { Instant.ofEpochMilli(it).atZone(zone).format(hourFmt) }
    } else d.dates.map { it.short() }
    fun x(t: Long) = (t - d.from).toFloat()
    val xMax = x(d.to)

    Column {
        val current = d.samples.lastOrNull()
        Section(
            "Battery level" + (current?.let { " ${it.level.toInt()}%" } ?: ""),
            "Green: charging · orange strip: screen on",
        ) {
            if (d.samples.isEmpty()) {
                Empty("No battery readings yet. One is taken about every 30 minutes.")
            } else {
                LineChart(
                    d.samples.map { x(it.ts) to it.level }, 0f, xMax, 0f, 100f, SeriesColors[0], xLabels,
                    { "${it.toInt()}%" },
                    bands = d.charging.map { x(it.start) to x(it.end) },
                    marks = d.screenOn.map { x(it.start) to x(it.end) },
                )
            }
        }
        Section("Drain while unplugged", "Average % per hour, by day") {
            if (d.drainPerHour.all { it == 0f }) Empty("Not enough readings off the charger yet.")
            else StackedBarChart(d.drainPerHour.map { listOf(it) }, listOf(SeriesColors[3]), d.dates.map { it.short() }, { "%.1f%%/h".format(it) })
        }
        BatteryUsers(d)
        Section("Temperature") {
            if (d.samples.isEmpty()) Empty("No readings yet.") else {
                val temps = d.samples.map { it.tempC }
                LineChart(
                    d.samples.map { x(it.ts) to it.tempC }, 0f, xMax,
                    (temps.min() - 2).coerceAtLeast(0f), temps.max() + 2, SeriesColors[1], xLabels,
                    { "%.0f°C".format(it) },
                )
            }
        }
    }
}

@Composable
private fun BatteryUsers(d: BatteryData) {
    var useSystem by rememberSaveable { mutableStateOf(false) }
    val showSystem = useSystem && d.system.isNotEmpty()
    val rows = if (showSystem) d.system else d.estimate
    val total = rows.sumOf { it.second }
    Section(
        "What used the battery",
        if (showSystem) "System figures since the last full charge" else "Estimated from screen time and battery readings",
    ) {
        if (d.system.isNotEmpty()) {
            Row {
                FilterChip(!useSystem, { useSystem = false }, { Text("Estimate") })
                Spacer(Modifier.width(8.dp))
                FilterChip(useSystem, { useSystem = true }, { Text("System") })
            }
        }
        if (rows.isEmpty() || total <= 0) {
            Empty("Not enough data yet. Estimates need a few readings while unplugged.")
            return@Section
        }
        val top = rows.take(5)
        val other = rows.drop(5).sumOf { it.second }
        val values = top.map { it.second.toFloat() } + listOfNotNull(other.takeIf { it > 0 }?.toFloat())
        val colors = SeriesColors.take(top.size) + OtherColor
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(values, colors)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                fun amount(v: Double) = if (showSystem) "%.0f mAh".format(v) else "%.0f%%".format(v * 100 / total)
                top.forEachIndexed { i, (name, v) -> LegendItem(SeriesColors[i], name, amount(v)) }
                if (other > 0) LegendItem(OtherColor, "Other", amount(other))
            }
        }
        if (!showSystem) {
            Text(
                "%.0f battery points used in this period.".format(total),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
