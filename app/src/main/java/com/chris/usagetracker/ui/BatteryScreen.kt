package com.chris.usagetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.collect.MAX_GAP_MS
import com.chris.usagetracker.collect.OffDrain
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.collect.TimeRange
import com.chris.usagetracker.collect.Wakelock
import com.chris.usagetracker.collect.WakelockStats
import com.chris.usagetracker.collect.chargingSpans
import com.chris.usagetracker.collect.drainPerHourByDay
import com.chris.usagetracker.collect.midpointDay
import com.chris.usagetracker.collect.screenOffDrain
import com.chris.usagetracker.collect.startOfDay
import com.chris.usagetracker.collect.toSample
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.Db
import android.content.Context
import android.content.pm.PackageManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One consumer's share; [rank] is the app's place in this period's usage ranking, or -1.
 * [screenMs] is its screen time over the same span as [amount]; [background] marks a real
 * (system-measured) drainer that was barely on screen.
 */
private class Use(val consumer: Consumer, val name: String, val amount: Double, val rank: Int, val screenMs: Long = 0, val background: Boolean = false)

/** A system-measured app counts as background drain at this share of the total or more... */
private const val BACKGROUND_SHARE = 0.03

/** ...with less screen time than this over the same span. */
private const val BACKGROUND_MAX_SCREEN_MS = 10 * 60_000L

/** Screen-off drain above this many points per hour means something keeps the phone awake. */
private const val HIGH_OFF_DRAIN = 1.0

/** A day's drain is flagged above this many points per hour and well above the period's median. */
private const val HIGH_DRAIN = 2.0

/** Temperatures above this are worth pointing out. */
private const val HOT_C = 40f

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
    val systemSince: Long?, // when the system figures start: the last full charge, if seen
    val offDrain: OffDrain,
    val wakelocks: List<Pair<String, Wakelock>>?, // with display names; null when not readable
    val statsBlocked: Boolean, // BATTERY_STATS is granted but the system refuses the figures
)

/** An app holding the phone awake this long since the last full charge is worth naming. */
private const val WAKELOCK_MIN_MS = 30 * 60_000L

private fun loadBattery(db: Db, range: Range, end: LocalDate, ctx: Context): BatteryData {
    val pm = ctx.packageManager
    val zone = ZoneId.systemDefault()
    val dates = range.dates(end, db.firstDay())
    val from = startOfDay(dates.first(), zone)
    val to = minOf(System.currentTimeMillis(), startOfDay(dates.last().plusDays(1), zone))
    val samples = db.samples(from, to)
    val fromDay = dates.first()
    val toDay = dates.last()

    val readings = samples.map { it.toSample() }
    val charging = chargingSpans(readings)
    // Pairs of readings that cross midnight count towards one of the days, so look past both ends.
    val around = db.samples(from - MAX_GAP_MS, to + MAX_GAP_MS).map { it.toSample() }
    val drain = drainPerHourByDay(around, zone)
    val offDrain = screenOffDrain(around, db.sessions(fromDay.minusDays(1), toDay.plusDays(1))) { a, b ->
        midpointDay(a, b, zone) in fromDay..toDay
    }
    val drainPerHour = dates.map { (drain[it] ?: 0.0).toFloat() }
    val screenOn = db.sessions(fromDay, toDay)

    val usage = db.appUsage(fromDay, toDay)
    val labels = HashMap(usage.associate { it.pkg to it.label })
    fun name(c: Consumer): String {
        if (c is Consumer.App && c.pkg !in labels) {
            labels[c.pkg] = try {
                pm.getApplicationLabel(pm.getApplicationInfo(c.pkg, 0)).toString()
            } catch (e: PackageManager.NameNotFoundException) {
                c.pkg
            }
        }
        return displayName(c, labels)
    }
    val fgMs = usage.groupBy { it.pkg }.mapValues { (_, v) -> v.sumOf { it.fgMs } }
    val ranking = fgMs.entries.sortedByDescending { it.value }.map { it.key }
    fun rank(c: Consumer) = (c as? Consumer.App)?.let { ranking.indexOf(it.pkg) } ?: -1
    fun screenMs(c: Consumer, map: Map<String, Long>) = (c as? Consumer.App)?.let { map[it.pkg] } ?: 0L

    val battery = db.appBattery(fromDay, toDay)
    val estimate = battery.filter { it.source == BatterySource.ESTIMATE }.groupBy { it.consumer }
        .map { (c, v) -> Use(c, name(c), v.sumOf { it.amount }, rank(c), screenMs(c, fgMs)) }.sortedByDescending { it.amount }

    // System figures run from the last full charge, so compare them with screen time since then.
    val latestSystemDay = battery.filter { it.source == BatterySource.SYSTEM }.maxOfOrNull { it.day }
    val lastCharge = charging.lastOrNull()?.end
    val sinceDay = lastCharge?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: fromDay
    val fgSince = db.appUsage(sinceDay, latestSystemDay ?: toDay).groupBy { it.pkg }.mapValues { (_, v) -> v.sumOf { it.fgMs } }
    val systemRows = battery.filter { it.source == BatterySource.SYSTEM && it.day == latestSystemDay }
    val systemTotal = systemRows.sumOf { it.amount }
    val system = systemRows.map {
        val screen = screenMs(it.consumer, fgSince)
        val bg = systemTotal > 0 && it.amount / systemTotal >= BACKGROUND_SHARE && screen < BACKGROUND_MAX_SCREEN_MS
        Use(it.consumer, name(it.consumer), it.amount, rank(it.consumer), screen, bg)
    }.sortedByDescending { it.amount }

    return BatteryData(
        dates, from, to, samples, charging, screenOn, drainPerHour, estimate, system,
        lastCharge, offDrain,
        WakelockStats.read(ctx)?.filter { it.ms >= WAKELOCK_MIN_MS }?.map { name(Consumer.App(it.pkg)) to it },
        Permissions.hasBatteryStats(ctx) && systemRows.isEmpty(),
    )
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayHourFmt = DateTimeFormatter.ofPattern("MMM d, HH:mm")

@Composable
fun BatteryScreen(db: Db, range: Range, end: LocalDate, refresh: Int, filter: @Composable () -> Unit, onPickDay: (LocalDate) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val data by load(range, end, refresh) { loadBattery(db, range, end, ctx) }
    val d = data ?: return run { filter(); Loading() }
    val p = LocalPalette.current
    val zone = ZoneId.systemDefault()
    val xLabels = if (range == Range.DAY) {
        listOf(d.from, (d.from + d.to) / 2, d.to).map { Instant.ofEpochMilli(it).atZone(zone).format(hourFmt) }
    } else d.dates.map { it.axis(d.dates.size) }
    fun x(t: Long) = (t - d.from).toFloat()
    val xMax = x(d.to)
    val current = d.samples.lastOrNull()

    var no = 0
    fun next() = ++no
    Column {
        // Since the last full charge: the range picker doesn't change these, so they come first.
        if (d.wakelocks != null) Awake(d, next())
        if (d.system.isNotEmpty()) MeasuredUsers(d, next())

        filter()

        IdleDrain(d, next())
        EstimatedUsers(d, next())

        next()
        if (current == null) {
            Section(no, "Level") { Empty("No battery readings yet. One is taken about every 30 minutes.") }
        } else {
            Section(no, "Level", "%") {
                LevelChart(
                    d.samples.map { x(it.ts) to it.level }, xMax,
                    d.charging.map { x(it.start) to x(it.end) }, d.screenOn.map { x(it.start) to x(it.end) },
                    description = "Battery level from ${d.samples.first().level.toInt()}% to ${current.level.toInt()}%, ${d.charging.size} charging periods",
                )
                AxisLabels(xLabels)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(p.batteryTint).border(1.dp, p.battery))
                    Cap("Charging", upper = false)
                    Box(Modifier.width(12.dp).height(4.dp).background(p.screenOn))
                    Cap("Screen on", upper = false)
                }
            }
        }

        Section(next(), "Drain while unplugged", "% per hour") {
            if (d.drainPerHour.all { it == 0f }) {
                Empty("Not enough readings off the charger yet.")
            } else {
                val days = d.drainPerHour.filter { it > 0f }.sorted()
                val median = days[days.size / 2]
                val high = d.drainPerHour.indices.filter { d.drainPerHour[it] > HIGH_DRAIN && d.drainPerHour[it] > median * 1.5f }
                if (high.isNotEmpty()) {
                    Alert("Heavy drain on these days. Tap one to see what ran.")
                    high.forEach { i ->
                        Row(
                            Modifier.fillMaxWidth().background(p.warnBg).clickable(role = Role.Button) { onPickDay(d.dates[i]) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(d.dates[i].short(), style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = p.onWarnBg, modifier = Modifier.weight(1f))
                            Text("%.1f%% / hour  →".format(d.drainPerHour[i]), style = Type.small, color = p.onWarnBg)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Lollipops(d.drainPerHour, p.batteryMid, p.battery, description = "Drain per hour: " + describeDays(xLabels, d.drainPerHour) { "%.1f%%".format(it) })
                if (d.drainPerHour.size <= 7) ValueLabelsBelow(d.drainPerHour.map { "%.1f".format(it) }) else AxisLabels(xLabels)
            }
        }

        Section(next(), "Temperature", if (d.samples.isEmpty()) "" else "%.1f – %.1f°C".format(d.samples.minOf { it.tempC }, d.samples.maxOf { it.tempC })) {
            val hot = d.samples.maxByOrNull { it.tempC }?.takeIf { it.tempC > HOT_C }
            if (hot != null) {
                val at = Instant.ofEpochMilli(hot.ts).atZone(zone).let { if (it.toLocalDate() == LocalDate.now()) it.format(hourFmt) else it.format(dayHourFmt) }
                Alert("Ran hot: %.1f°C at %s. Heat drains the battery faster and wears it out.".format(hot.tempC, at))
                Spacer(Modifier.height(12.dp))
            }
            if (d.samples.size < 2) Empty("No readings yet.")
            else ThinLine(d.samples.map { x(it.ts) to it.tempC }, xMax, p.temperature, description = "Temperature between %.1f and %.1f°C".format(d.samples.minOf { it.tempC }, d.samples.maxOf { it.tempC }))
        }
    }
}

private const val GRANT_COMMAND = "adb shell pm grant com.chris.usagetracker android.permission.BATTERY_STATS"

/** Android's own per-app figures since the last full charge, with apps that drained in the background. */
@Composable
private fun MeasuredUsers(d: BatteryData, no: Int) {
    val p = LocalPalette.current
    Section(no, "What's draining your battery", "since full charge") {
        UseRows(d.system, measured = true)
        Text(
            "Measured by Android since the last full charge" +
                (d.systemSince?.let { " (" + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dayHourFmt) + ")" } ?: "") +
                ". Screen time is over the same span.",
            style = Type.axis, color = p.ink3, modifier = Modifier.padding(top = 10.dp),
        )
        val culprits = d.system.filter { it.background }
        if (culprits.isEmpty()) {
            Text("No app used much battery without being on screen.", style = Type.small, color = p.ok, modifier = Modifier.padding(top = 14.dp))
        } else {
            Cap("Apps using battery you barely opened", Modifier.padding(top = 16.dp, bottom = 4.dp))
            val total = d.system.sumOf { it.amount }
            culprits.forEach { u ->
                KeyValue(
                    u.name + if (u.screenMs > 0) " · ${formatDuration(u.screenMs)} on screen" else " · not opened",
                    "%.0f%% · %.0f mAh".format(u.amount * 100 / total, u.amount), p.warn,
                )
            }
            Text(
                "Restrict these in Settings → Apps → (app) → Battery, or uninstall what you don't need.",
                style = Type.axis, color = p.ink3, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Drain in the selected period split by what was on screen. */
@Composable
private fun EstimatedUsers(d: BatteryData, no: Int) {
    val p = LocalPalette.current
    Section(no, "Drain by app", "estimate") {
        if (d.system.isEmpty() && !d.statsBlocked) {
            Alert(
                "These are estimates from screen time, so apps draining in the background won't show by name. " +
                    "For real per-app figures, connect the phone to a computer and run:",
                command = GRANT_COMMAND,
            )
            Spacer(Modifier.height(14.dp))
        }
        if (d.estimate.isEmpty() || d.estimate.sumOf { it.amount } <= 0) {
            Empty("Not enough data yet. Estimates need a few readings while unplugged.")
            return@Section
        }
        UseRows(d.estimate, measured = false)
        Text("Estimated: each drop in battery is split by what was on screen.", style = Type.axis, color = p.ink3, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun UseRows(rows: List<Use>, measured: Boolean) {
    val total = rows.sumOf { it.amount }
    val top = rows.take(8)
    val max = top.maxOf { it.amount }
    top.forEachIndexed { i, u -> DrainRow(i + 1, u, u.amount / total, u.amount / max, measured) }
    val rest = rows.drop(8).sumOf { it.amount }
    if (rest > 0) DrainRow(0, Use(Consumer.ScreenOther, "${rows.size - 8} others", rest, -1), rest / total, rest / max, measured)
}

/** One ranked consumer: place, name, a bar for its share, and what it was doing. */
@Composable
private fun DrainRow(place: Int, u: Use, share: Double, ofMax: Double, measured: Boolean) {
    val p = LocalPalette.current
    val bar = when {
        u.background -> p.warn
        u.consumer == Consumer.ScreenOff -> p.screenOff
        place == 0 -> p.other
        else -> p.battery
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (place > 0) "%02d".format(place) else "··", style = Type.cap, color = p.ink3, modifier = Modifier.width(26.dp))
            Text(u.name, style = Type.body.copy(fontWeight = if (place == 1) FontWeight.SemiBold else FontWeight.Normal), color = p.ink, modifier = Modifier.weight(1f), maxLines = 1)
            if (u.background) {
                Chip("BACKGROUND", p.warn)
                Spacer(Modifier.width(8.dp))
            }
            Num("%.0f%%".format(share * 100), style = Type.num.copy(fontSize = 14.sp))
        }
        Row(Modifier.padding(start = 26.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(6.dp).background(p.track)) {
                Box(Modifier.fillMaxWidth(ofMax.toFloat().coerceIn(0.01f, 1f)).height(6.dp).background(bar))
            }
        }
        val detail = buildList {
            if (measured) add("%.0f mAh".format(u.amount)) else if (place > 0) add("%.1f points".format(u.amount))
            if (u.consumer is Consumer.App && place > 0) add(if (u.screenMs > 0) "${formatDuration(u.screenMs)} on screen" else "never opened")
            if (u.consumer == Consumer.ScreenOff) add("drain while you weren't using the phone")
        }
        if (detail.isNotEmpty()) Text(detail.joinToString(" · "), style = Type.axis, color = if (u.background) p.warn else p.ink3, modifier = Modifier.padding(start = 26.dp, top = 4.dp))
    }
    Rule()
}

/**
 * Apps holding a wakelock: the phone can't sleep while locked, so it drains as if in use. The
 * system charges this drain to Android itself, so these apps rarely top the measured list.
 */
@Composable
private fun Awake(d: BatteryData, no: Int) {
    val p = LocalPalette.current
    val locks = d.wakelocks ?: return
    Section(no, "Awake while locked", "since full charge") {
        if (locks.isEmpty()) {
            Text("No app is stopping the phone from sleeping.", style = Type.small, color = p.ok)
            return@Section
        }
        val worst = locks.first()
        val span = d.systemSince?.let { d.to - it }
        val share = span?.takeIf { it > 0 }?.let { worst.second.ms.toDouble() / it }
        Alert(
            "${worst.first} has kept the phone awake for ${formatDuration(worst.second.ms)}" +
                (share?.let { " (%.0f%% of the time since the last charge)".format(minOf(it, 1.0) * 100) } ?: "") +
                ". While it does, the phone can't sleep when locked, and Android blames the drain on itself. " +
                "Restrict or uninstall it, or turn off the feature that keeps it listening.",
        )
        Spacer(Modifier.height(8.dp))
        locks.forEach { (name, w) -> KeyValue(name, formatDuration(w.ms), if (w === worst.second) p.warn else p.ink) }
    }
}

/** Drain while the phone was idle in the selected period: the usual cause of a dead battery. */
@Composable
private fun IdleDrain(d: BatteryData, no: Int) {
    val p = LocalPalette.current
    val off = d.offDrain
    Section(no, "Drain while locked", if (off.ms > 0) "%.1f%% per hour idle".format(off.perHour) else "") {
        if (off.ms <= 0) {
            Empty("Not enough readings off the charger yet.")
            return@Section
        }
        val high = off.perHour >= HIGH_OFF_DRAIN
        val scale = maxOf(off.perHour.toFloat(), HIGH_OFF_DRAIN.toFloat() * 2)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DrainTile("Yours", "%.1f%%".format(off.perHour), off.perHour.toFloat() / scale, if (high) p.error else p.ok, Modifier.weight(1f))
            DrainTile("Ideal", "<%.0f%%".format(HIGH_OFF_DRAIN.toFloat()), HIGH_OFF_DRAIN.toFloat() / scale, p.ok, Modifier.weight(1f))
        }
        Cap("%.1f points over %s locked".format(off.points, formatDuration(off.ms)), Modifier.padding(top = 8.dp), color = p.ink3)
    }
}

/** One side of the idle-drain comparison: a rate per hour with a bar on a shared scale. */
@Composable
private fun DrainTile(label: String, value: String, fraction: Float, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier.border(1.dp, p.rule).padding(12.dp)) {
        Cap(label.uppercase(), color = p.ink3)
        Row(verticalAlignment = Alignment.Bottom) {
            Num(value, style = Type.figure, color = color)
            Text(" /h", style = Type.small, color = p.ink3, modifier = Modifier.padding(bottom = 4.dp))
        }
        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).background(p.track)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).background(color))
        }
    }
}

/** Warning block; [command] is shown selectable in mono below the text. */
@Composable
private fun Alert(text: String, command: String? = null) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.warnBg).padding(12.dp)) {
        Text(text, style = Type.small, color = p.onWarnBg)
        if (command != null) {
            SelectionContainer {
                Text(command, style = Type.cap.copy(letterSpacing = 0.sp), color = p.onWarnBg, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
