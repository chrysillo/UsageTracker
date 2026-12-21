package com.chris.usagetracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.Db
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private class AppRow(val pkg: String, val label: String, val totalMs: Long, val launches: Int, val perDayMin: List<Float>)

private fun loadApps(db: Db, range: Range, end: LocalDate): Pair<List<LocalDate>, List<AppRow>> {
    val dates = range.dates(end, db.firstDay())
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

/** Square tile with the app's initial, in the app's series colour. */
@Composable
private fun AppMark(label: String, rank: Int, size: Int = 30) {
    val p = LocalPalette.current
    val top = rank in 0..4
    Box(
        Modifier.size(size.dp).background(if (top) p.series[rank] else p.raised),
        contentAlignment = Alignment.Center,
    ) {
        Text(label.take(1).uppercase(), style = Type.bodyStrong.copy(fontSize = (size * 0.46f).sp, fontWeight = FontWeight.Bold), color = if (top) p.bg else p.ink2)
    }
}

/** Apps listed before "Show all"; the list is a plain column, so very long lists stay opt-in. */
private const val APPS_SHOWN = 25

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(db: Db, range: Range, end: LocalDate, refresh: Int, filter: @Composable () -> Unit) {
    val p = LocalPalette.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable(range, end) { mutableStateOf(false) }
    val data by load(range, end, refresh) { loadApps(db, range, end) }
    filter()
    val (_, rows) = data ?: return Loading()
    Column {
        if (rows.isEmpty()) {
            Section(1, "Ranked by time in the foreground") { Empty("No app usage recorded for this period yet.") }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = 22.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(formatDuration(rows.sumOf { it.totalMs }), style = Type.display.copy(fontSize = 46.sp, lineHeight = 48.sp), color = p.ink)
                Cap("foreground · ${rows.size} apps", Modifier.padding(top = 6.dp))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${rows.sumOf { it.launches }}", style = Type.figure, color = p.ink)
                Cap("opens", Modifier.padding(top = 6.dp))
            }
        }
        val top = rows.take(5)
        ShareBar(
            top.map { it.totalMs.toFloat() } + rows.drop(5).sumOf { it.totalMs }.toFloat(),
            p.series.take(top.size) + p.other, Modifier.padding(top = 18.dp),
        )

        Section(1, "Ranked by time in the foreground") {
            val max = rows.first().totalMs.toFloat()
            (if (showAll) rows else rows.take(APPS_SHOWN)).forEachIndexed { i, r ->
                val color = appColor(i)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { selected = r.pkg }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppMark(r.label, i)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(r.label, style = Type.bodyStrong, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Num(formatDuration(r.totalMs))
                        }
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(3.dp).background(p.track)) {
                                Box(Modifier.fillMaxWidth(r.totalMs / max).height(3.dp).background(color))
                            }
                            Text("${r.launches} opens", style = Type.axis, color = p.ink2, modifier = Modifier.padding(start = 10.dp))
                        }
                    }
                    if (range != Range.DAY) {
                        Spacer(Modifier.width(12.dp))
                        SparkArea(r.perDayMin, color)
                    }
                }
                Rule()
            }
            if (!showAll && rows.size > APPS_SHOWN) {
                BlockButton("Show all ${rows.size} apps", { showAll = true }, Modifier.padding(top = 14.dp), outlined = true)
            }
        }
    }

    selected?.let { pkg ->
        val rank = rows.indexOfFirst { it.pkg == pkg }
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            containerColor = p.bg,
            scrimColor = p.scrim,
            dragHandle = { Box(Modifier.padding(top = 10.dp).width(40.dp).height(4.dp).background(p.ink3)) },
        ) {
            AppDetail(db, pkg, rank, range, end, refresh) { selected = null }
        }
    }
}

private class AppDetailData(
    val label: String,
    val dates: List<LocalDate>,
    val fgMin: List<Float>,
    val launches: List<Int>,
    val lastUsed: Long,
    val estimatePct: Double,
    val estimateShare: Double,
    val systemMah: Double?,
)

private fun loadDetail(db: Db, pkg: String, range: Range, end: LocalDate): AppDetailData {
    val dates = range.dates(end, db.firstDay())
    val from = dates.first()
    val to = dates.last()
    val all = db.appUsage(from, to).filter { it.pkg == pkg }
    val rows = all.associateBy { it.day }
    val battery = db.appBattery(from, to)
    val app = Consumer.App(pkg)
    val est = battery.filter { it.source == BatterySource.ESTIMATE }
    val mine = est.filter { it.consumer == app }.sumOf { it.amount }
    val total = est.sumOf { it.amount }
    val sys = battery.filter { it.source == BatterySource.SYSTEM && it.consumer == app }.maxByOrNull { it.day }?.amount
    return AppDetailData(
        all.firstOrNull()?.label ?: pkg, dates,
        dates.map { (rows[it]?.fgMs ?: 0L) / 60_000f },
        dates.map { rows[it]?.launches ?: 0 },
        all.maxOfOrNull { it.lastUsed } ?: 0L,
        mine, if (total > 0) mine / total else 0.0, sys,
    )
}

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayTimeFmt = DateTimeFormatter.ofPattern("MMM d")

private fun lastUsedLabel(ts: Long): String {
    if (ts <= 0) return "–"
    val z = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
    return if (z.toLocalDate() == LocalDate.now()) z.format(timeFmt) else z.format(dayTimeFmt)
}

@Composable
private fun AppDetail(db: Db, pkg: String, rank: Int, range: Range, end: LocalDate, refresh: Int, onClose: () -> Unit) {
    val data by load(pkg, range, end, refresh) { loadDetail(db, pkg, range, end) }
    val d = data ?: return Loading()
    val p = LocalPalette.current
    val color = appColor(rank)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            AppMark(d.label, rank, 48)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.label, style = Type.title.copy(fontSize = 30.sp), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pkg, style = Type.axis, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(44.dp).border(1.5.dp, p.ruleStrong).clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = "Close" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(14.dp)) {
                    val w = 2.dp.toPx()
                    drawLine(p.ink, Offset.Zero, Offset(size.width, size.height), w)
                    drawLine(p.ink, Offset(size.width, 0f), Offset(0f, size.height), w)
                }
            }
        }

        // Three figures in ruled columns.
        Box(Modifier.fillMaxWidth().padding(top = 18.dp).height(2.dp).background(p.ruleStrong))
        Row(Modifier.fillMaxWidth()) {
            listOf(
                "Foreground" to minutes(d.fgMin.sum()),
                "Opens" to "${d.launches.sum()}",
                "Last used" to lastUsedLabel(d.lastUsed),
            ).forEachIndexed { i, (k, v) ->
                if (i > 0) Box(Modifier.width(1.dp).height(64.dp).background(p.rule))
                Column(Modifier.weight(1f).padding(start = if (i > 0) 12.dp else 0.dp, top = 12.dp, bottom = 12.dp)) {
                    Cap(k)
                    Text(v, style = Type.figure.copy(fontSize = 24.sp), color = p.ink, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        Rule()

        val labels = d.dates.map { it.axis(d.dates.size) }
        Section(1, "Foreground per day") {
            ValueLabels(d.fgMin.map { minutes(it) })
            StackedBars(
                d.fgMin.mapIndexed { i, v -> if (i == d.fgMin.lastIndex) listOf(0f, v) else listOf(v, 0f) },
                listOf(color.copy(alpha = 0.32f), color), { minutes(it) }, height = 118.dp,
                description = "Foreground per day: " + describeDays(labels, d.fgMin, ::minutes),
            )
            AxisLabels(labels)
        }
        Section(2, "Opens per day", "${d.launches.sum()} total") {
            TrendLine(d.launches.map { it.toFloat() }, p.ink, color, color, area = false, height = 78.dp,
                description = "Opens per day: " + describeDays(labels, d.launches.map { it.toFloat() }) { "${it.toInt()}" })
            if (d.launches.size <= 7) ValueLabelsBelow(d.launches.map { "$it" }) else AxisLabels(labels)
        }
        Section(3, "Battery") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShareRing(d.estimateShare.toFloat(), color, "%.0f%%".format(d.estimateShare * 100))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Cap("of all drain in this period")
                    KeyValue("Estimated", "%.1f%% of battery".format(d.estimatePct))
                    KeyValue("System", d.systemMah?.let { "%.0f mAh".format(it) } ?: "not available", last = true)
                    Text(
                        if (d.systemMah != null) "since the last full charge" else "Grant BATTERY_STATS over adb, see Settings.",
                        style = Type.axis, color = p.ink3,
                    )
                }
            }
        }
    }
}
