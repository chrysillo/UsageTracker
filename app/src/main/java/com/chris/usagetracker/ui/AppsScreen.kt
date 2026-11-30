package com.chris.usagetracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.Db
import java.time.LocalDate

private class AppRow(val pkg: String, val label: String, val totalMs: Long, val launches: Int, val perDayMin: List<Float>)

private fun loadApps(db: Db, range: Range): Pair<List<LocalDate>, List<AppRow>> {
    val dates = range.dates()
    val usage = db.appUsage(dates.first(), dates.last())
    val rows = usage.groupBy { it.pkg }.map { (pkg, rows) ->
        val byDay = rows.associateBy { it.day }
        AppRow(
            pkg, rows.first().label, rows.sumOf { it.fgMs }, rows.sumOf { it.launches },
            dates.map { (byDay[it]?.fgMs ?: 0L) / 60_000f },
        )
    }.filter { it.totalMs > 0 }.sortedByDescending { it.totalMs }
    return dates to rows
}

@Composable
fun AppsScreen(db: Db, range: Range, refresh: Int) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    selected?.let { pkg ->
        BackHandler { selected = null }
        AppDetail(db, pkg, range, refresh) { selected = null }
        return
    }
    val data by load(range, refresh) { loadApps(db, range) }
    val (_, rows) = data ?: return
    Section("Apps", "Ranked by time in the foreground") {
        if (rows.isEmpty()) Empty("No app usage recorded for this period yet.")
        rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable { selected = r.pkg }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(r.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    Text(
                        "${formatDuration(r.totalMs)} · ${r.launches} opens",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (range.days > 1) Sparkline(r.perDayMin, SeriesColors[0])
            }
        }
    }
}

private class AppDetailData(
    val label: String,
    val dates: List<LocalDate>,
    val fgMin: List<Float>,
    val launches: List<Int>,
    val estimatePct: Double,
    val estimateShare: Double,
    val systemMah: Double?,
)

private fun loadDetail(db: Db, pkg: String, range: Range): AppDetailData {
    val dates = range.dates()
    val from = dates.first()
    val to = dates.last()
    val rows = db.appUsage(from, to).filter { it.pkg == pkg }.associateBy { it.day }
    val battery = db.appBattery(from, to)
    val app = Consumer.App(pkg)
    val est = battery.filter { it.source == BatterySource.ESTIMATE }
    val mine = est.filter { it.consumer == app }.sumOf { it.amount }
    val all = est.sumOf { it.amount }
    val sys = battery.filter { it.source == BatterySource.SYSTEM && it.consumer == app }.maxByOrNull { it.day }?.amount
    return AppDetailData(
        rows.values.firstOrNull()?.label ?: pkg, dates,
        dates.map { (rows[it]?.fgMs ?: 0L) / 60_000f },
        dates.map { rows[it]?.launches ?: 0 },
        mine, if (all > 0) mine / all else 0.0, sys,
    )
}

@Composable
private fun AppDetail(db: Db, pkg: String, range: Range, refresh: Int, onBack: () -> Unit) {
    val data by load(pkg, range, refresh) { loadDetail(db, pkg, range) }
    val d = data ?: return
    Column {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp)) { Text("← All apps") }
        Text(d.label, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 16.dp))
        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        val labels = d.dates.map { it.short() }
        Section("Foreground time ${formatDuration((d.fgMin.sum() * 60_000).toLong())}") {
            StackedBarChart(d.fgMin.map { listOf(it) }, listOf(SeriesColors[0]), labels, { formatDuration((it * 60_000).toLong()) })
        }
        Section("Opens ${d.launches.sum()}") {
            LineChart(
                d.launches.mapIndexed { i, v -> i.toFloat() to v.toFloat() }, 0f,
                (d.launches.size - 1).coerceAtLeast(1).toFloat(), 0f,
                (d.launches.maxOrNull() ?: 0).coerceAtLeast(1).toFloat(), SeriesColors[1], labels,
                { it.toInt().toString() }, dots = true,
            )
        }
        Section("Battery") {
            Text("Estimated: %.1f%% of battery, %.0f%% of all drain in this period".format(d.estimatePct, d.estimateShare * 100))
            Text(
                d.systemMah?.let { "System figure: %.0f mAh since the last full charge".format(it) }
                    ?: "System figures aren't available (grant BATTERY_STATS over adb, see Settings).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
