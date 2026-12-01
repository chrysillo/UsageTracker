package com.chris.usagetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.collect.TimeRange
import com.chris.usagetracker.collect.chargingSpans
import com.chris.usagetracker.collect.drainPerHourByDay
import com.chris.usagetracker.collect.startOfDay
import com.chris.usagetracker.collect.toSample
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.Db
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One consumer's share; [rank] is the app's place in this period's usage ranking, or -1. */
private class Use(val consumer: Consumer, val name: String, val amount: Double, val rank: Int)

private class BatteryData(
    val dates: List<LocalDate>,
    val from: Long,
    val to: Long,
    val samples: List<BatterySample>,
    val charging: List<TimeRange>,
    val screenOn: List<TimeRange>,
    val drainPerHour: List<Float>,
    val estimate: List<Use>, // percentage points
    val system: List<Use>, // mAh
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

    val usage = db.appUsage(fromDay, toDay)
    val labels = usage.associate { it.pkg to it.label }
    val ranking = usage.groupBy { it.pkg }.mapValues { (_, v) -> v.sumOf { it.fgMs } }
        .entries.sortedByDescending { it.value }.map { it.key }
    fun rank(c: Consumer) = (c as? Consumer.App)?.let { ranking.indexOf(it.pkg) } ?: -1
    val battery = db.appBattery(fromDay, toDay)
    val estimate = battery.filter { it.source == BatterySource.ESTIMATE }.groupBy { it.consumer }
        .map { (c, v) -> Use(c, displayName(c, labels), v.sumOf { it.amount }, rank(c)) }.sortedByDescending { it.amount }
    val latestSystemDay = battery.filter { it.source == BatterySource.SYSTEM }.maxOfOrNull { it.day }
    val system = battery.filter { it.source == BatterySource.SYSTEM && it.day == latestSystemDay }
        .map { Use(it.consumer, displayName(it.consumer, labels), it.amount, rank(it.consumer)) }.sortedByDescending { it.amount }

    return BatteryData(dates, from, to, samples, charging, db.sessions(fromDay, toDay), drainPerHour, estimate, system)
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayHourFmt = DateTimeFormatter.ofPattern("MMM d, HH:mm")

private fun plugName(plug: Int) = when (plug) {
    1 -> "AC"
    2 -> "USB"
    4 -> "wireless"
    else -> ""
}

@Composable
fun BatteryScreen(db: Db, range: Range, refresh: Int) {
    val data by load(range, refresh) { loadBattery(db, range) }
    val d = data ?: return Loading()
    val p = LocalPalette.current
    val zone = ZoneId.systemDefault()
    val xLabels = if (range == Range.DAY) {
        listOf(d.from, (d.from + d.to) / 2, d.to).map { Instant.ofEpochMilli(it).atZone(zone).format(hourFmt) }
    } else d.dates.map { it.axis(range) }
    fun x(t: Long) = (t - d.from).toFloat()
    val xMax = x(d.to)
    val current = d.samples.lastOrNull()

    Column {
        if (current == null) {
            Section(1, "Level") { Empty("No battery readings yet. One is taken about every 30 minutes.") }
        } else {
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Gauge(current.level / 100f, p.battery, "${current.level.toInt()}%")
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    KeyValue("Status", if (current.charging) "Charging" else "Unplugged", if (current.charging) p.battery else p.ink)
                    KeyValue("Temperature", "%.1f°C".format(current.tempC))
                    val lastCharge = d.charging.lastOrNull()
                    KeyValue(
                        "Last charged",
                        when {
                            current.charging -> "now"
                            lastCharge == null -> "–"
                            else -> Instant.ofEpochMilli(lastCharge.end).atZone(zone).let {
                                if (it.toLocalDate() == LocalDate.now()) it.format(hourFmt) else it.format(dayHourFmt)
                            }
                        },
                        last = true,
                    )
                }
            }

            Section(1, "Level", "%") {
                LevelChart(
                    d.samples.map { x(it.ts) to it.level }, xMax,
                    d.charging.map { x(it.start) to x(it.end) }, d.screenOn.map { x(it.start) to x(it.end) },
                    description = "Battery level from ${d.samples.first().level.toInt()}% to ${current.level.toInt()}%, ${d.charging.size} charging periods",
                )
                AxisLabels(xLabels)
                val plug = d.samples.lastOrNull { it.charging }?.let { plugName(it.plug) }.orEmpty()
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(p.batteryTint).border(1.dp, p.battery))
                    Cap(if (plug.isEmpty()) "Charging" else "Charging · $plug", Modifier.padding(start = 0.dp), upper = false)
                    Box(Modifier.width(12.dp).height(4.dp).background(p.screenOn))
                    Cap("Screen on", upper = false)
                }
            }
        }

        Section(2, "Drain while unplugged", "% per hour") {
            if (d.drainPerHour.all { it == 0f }) {
                Empty("Not enough readings off the charger yet.")
            } else {
                Lollipops(d.drainPerHour, p.batteryMid, p.battery, description = "Drain per hour: " + describeDays(xLabels, d.drainPerHour) { "%.1f%%".format(it) })
                if (d.drainPerHour.size <= 7) ValueLabelsBelow(d.drainPerHour.map { "%.1f".format(it) }) else AxisLabels(xLabels)
            }
        }

        BatteryUsers(d)

        Section(4, "Temperature", if (d.samples.isEmpty()) "" else "%.1f – %.1f°C".format(d.samples.minOf { it.tempC }, d.samples.maxOf { it.tempC })) {
            if (d.samples.size < 2) Empty("No readings yet.")
            else ThinLine(d.samples.map { x(it.ts) to it.tempC }, xMax, p.temperature, description = "Temperature between %.1f and %.1f°C".format(d.samples.minOf { it.tempC }, d.samples.maxOf { it.tempC }))
        }
    }
}

@Composable
private fun BatteryUsers(d: BatteryData) {
    val p = LocalPalette.current
    var useSystem by rememberSaveable { mutableStateOf(false) }
    val showSystem = useSystem && d.system.isNotEmpty()
    val rows = if (showSystem) d.system else d.estimate
    val total = rows.sumOf { it.amount }
    Section(3, "What used the battery") {
        if (d.system.isNotEmpty()) {
            Segmented(listOf("Estimate", "System"), if (useSystem) 1 else 0, { useSystem = it == 1 })
            Spacer(Modifier.height(14.dp))
        }
        if (rows.isEmpty() || total <= 0) {
            Empty("Not enough data yet. Estimates need a few readings while unplugged.")
            return@Section
        }
        fun colorOf(u: Use): Color = when {
            u.consumer == Consumer.ScreenOff -> p.screenOff
            u.rank in 0..4 -> p.series[u.rank]
            else -> p.other
        }
        val top = rows.take(5)
        val other = rows.drop(5).sumOf { it.amount }
        val values = top.map { it.amount.toFloat() } + listOfNotNull(other.takeIf { it > 0 }?.toFloat())
        val colors = top.map { colorOf(it) } + p.other
        fun amount(v: Double) = if (showSystem) "%.0f mAh".format(v) else "%.0f%%".format(v * 100 / total)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Donut(values, colors, "%.0f".format(total), if (showSystem) "mAh" else "points")
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                top.forEach { LegendRow(colorOf(it), it.name, amount(it.amount)) }
                if (other > 0) LegendRow(p.other, "Other", amount(other))
            }
        }
        Text(
            if (showSystem) "System figures since the last full charge" else "Estimated from screen time and battery readings",
            style = Type.axis, color = p.ink3, modifier = Modifier.padding(top = 8.dp),
        )
    }
}
