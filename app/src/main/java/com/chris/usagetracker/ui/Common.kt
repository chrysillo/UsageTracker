package com.chris.usagetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chris.usagetracker.collect.Consumer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** A calendar period: the day, Monday-to-Sunday week, month or year holding an anchor day, or all recorded days. */
enum class Range(val label: String) {
    DAY("Day"), WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All");

    /** First day of the period holding [anchor]; [first] is the earliest recorded day, used for [ALL]. */
    fun start(anchor: LocalDate, first: LocalDate? = null): LocalDate = when (this) {
        DAY -> anchor
        WEEK -> anchor.minusDays(anchor.dayOfWeek.value - 1L)
        MONTH -> anchor.withDayOfMonth(1)
        YEAR -> anchor.withDayOfYear(1)
        ALL -> minOf(first ?: LocalDate.now(), LocalDate.now())
    }

    /** Last day of the period holding [anchor], ignoring today. */
    fun fullEnd(anchor: LocalDate): LocalDate = when (this) {
        DAY -> anchor
        WEEK -> start(anchor).plusDays(6)
        MONTH -> anchor.withDayOfMonth(anchor.lengthOfMonth())
        YEAR -> anchor.withDayOfYear(anchor.lengthOfYear())
        ALL -> LocalDate.now()
    }

    /** Days of the period holding [anchor], up to today. */
    fun dates(anchor: LocalDate = LocalDate.now(), first: LocalDate? = null): List<LocalDate> {
        val from = start(anchor, first)
        val to = minOf(fullEnd(anchor), LocalDate.now())
        return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
    }

    /** A day in the period [n] steps from the one holding [anchor]. */
    fun shift(anchor: LocalDate, n: Long): LocalDate = when (this) {
        DAY -> anchor.plusDays(n)
        WEEK -> anchor.plusWeeks(n)
        MONTH -> anchor.plusMonths(n)
        YEAR -> anchor.plusYears(n)
        ALL -> anchor
    }

    /** Whether [anchor] lies in the current period. */
    fun isCurrent(anchor: LocalDate): Boolean = this == ALL || start(anchor) == start(LocalDate.now())

    /**
     * The same stretch of the previous period, as many days as [days] covers so a period in progress
     * is compared fairly; null for [ALL].
     */
    fun previous(days: List<LocalDate>): Pair<LocalDate, LocalDate>? {
        if (this == ALL || days.isEmpty()) return null
        val prevAnchor = shift(days.first(), -1)
        val from = start(prevAnchor)
        return from to minOf(from.plusDays(days.size - 1L), fullEnd(prevAnchor))
    }

    /** "week", "month" and so on, for "vs previous week". */
    val noun: String get() = if (this == DAY) "day" else label.lowercase()
}

private val shortDate = DateTimeFormatter.ofPattern("MMM d")
private val dayDate = DateTimeFormatter.ofPattern("EEE, MMM d")
private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy")
private val monthOnly = DateTimeFormatter.ofPattern("MMMM")
fun LocalDate.short(): String = when (this) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> format(shortDate)
}

/** Short day label for chart axes: weekday within a week, else the date. */
fun LocalDate.axis(count: Int): String = when {
    this == LocalDate.now() -> "Today"
    count <= 7 -> dayOfWeek.name.take(1) + dayOfWeek.name.substring(1, 3).lowercase()
    else -> format(shortDate)
}

/** Name of the period holding [anchor]: "Yesterday", "Last week", "November", "2025", "Since Oct 3". */
fun periodLabel(range: Range, anchor: LocalDate, first: LocalDate?): String {
    val today = LocalDate.now()
    return when (range) {
        Range.DAY -> if (anchor >= today.minusDays(1)) anchor.short() else anchor.format(dayDate)
        Range.WEEK -> when (range.start(anchor)) {
            range.start(today) -> "This week"
            range.start(today.minusWeeks(1)) -> "Last week"
            else -> {
                val a = range.start(anchor)
                val b = range.fullEnd(anchor)
                if (a.month == b.month) "${a.format(shortDate)} – ${b.dayOfMonth}" else "${a.format(shortDate)} – ${b.format(shortDate)}"
            }
        }
        Range.MONTH -> if (anchor.year == today.year) anchor.format(monthOnly) else anchor.format(monthYear)
        Range.YEAR -> "${anchor.year}"
        Range.ALL -> first?.let { "Since ${it.format(if (it.year == today.year) shortDate else DateTimeFormatter.ofPattern("MMM d, yyyy"))}" } ?: "All time"
    }
}

fun formatDuration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> if (ms > 0) "<1m" else "0m"
        m < 60 -> "${m}m"
        else -> "${m / 60}h ${m % 60}m"
    }
}

/** Spoken summary of a per-day series: every value for short ranges, total days and peak otherwise. */
fun describeDays(labels: List<String>, values: List<Float>, format: (Float) -> String): String {
    if (values.isEmpty()) return ""
    if (values.size <= 14) return labels.zip(values).joinToString(", ") { (l, v) -> "$l ${format(v)}" }
    val peak = values.indices.maxBy { values[it] }
    return "${values.size} days, highest ${labels.getOrElse(peak) { "" }} ${format(values[peak])}"
}

fun minutes(m: Float) = formatDuration((m * 60_000).toLong())

/** Percentage change, rounded toward zero, as the app has always shown it; null with no earlier data. */
fun percentChange(now: Long, before: Long): Int? = if (before > 0) ((now - before) * 100 / before).toInt() else null

fun displayName(c: Consumer, labels: Map<String, String>): String = when (c) {
    Consumer.ScreenOff -> "Screen off / background"
    Consumer.ScreenOther -> "Screen on (system / other)"
    is Consumer.App -> labels[c.pkg] ?: c.pkg
}

/** Loads data off the main thread whenever any key changes. */
@Composable
fun <T> load(vararg keys: Any?, block: () -> T): State<T?> = produceState<T?>(null, *keys) {
    value = withContext(Dispatchers.IO) { block() }
}

/** Colour of the app at [rank] in the current ranking: the five series colours, then neutral. */
@Composable
fun appColor(rank: Int): Color = LocalPalette.current.let { if (rank in 0..4) it.series[rank] else it.ink3 }

// ---- Text ----

@Composable
fun Cap(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.ink2, upper: Boolean = true) {
    Text(if (upper) text.uppercase() else text, modifier, style = Type.cap, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Num(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.ink, style: TextStyle = Type.num) {
    Text(text, modifier, style = style, color = color, maxLines = 1)
}

@Composable
fun Empty(text: String) {
    Text(text, style = Type.small, color = LocalPalette.current.ink2, modifier = Modifier.padding(vertical = 8.dp))
}

/** Shown while a screen's data loads for the first time. */
@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = LocalPalette.current.ink, trackColor = LocalPalette.current.track, strokeWidth = 2.dp)
    }
}

// ---- Layout ----

/** Screen title with the period on the right. */
@Composable
fun Header(title: String, aside: String = "") {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = Type.title, color = LocalPalette.current.ink, modifier = Modifier.weight(1f))
        if (aside.isNotEmpty()) Cap(aside, Modifier.padding(bottom = 4.dp))
    }
}

/** A numbered section under a strong rule; sections replace cards throughout the app. */
@Composable
fun Section(no: Int, title: String, aside: String = "", content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.ruleStrong))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("%02d".format(no), style = Type.cap, color = p.ink3)
            Spacer(Modifier.width(10.dp))
            Text(title.uppercase(), style = Type.section, color = p.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (aside.isNotEmpty()) Text(aside, style = Type.cap, color = p.ink2, maxLines = 1)
        }
        content()
    }
}

@Composable
fun Rule(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.rule))
}

/** Label on the left, value on the right, hairline below. */
@Composable
fun KeyValue(label: String, value: String, valueColor: Color = LocalPalette.current.ink, last: Boolean = false) {
    val p = LocalPalette.current
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.body, color = p.ink, modifier = Modifier.weight(1f))
            Num(value, color = valueColor, style = Type.num.copy(fontSize = 12.sp))
        }
        if (!last) Rule()
    }
}

// ---- Controls ----

/** Square segmented control: an outlined strip, the selected cell filled with ink. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().height(44.dp).border(1.5.dp, p.ruleStrong).selectableGroup()) {
        options.forEachIndexed { i, label ->
            if (i > 0) Box(Modifier.width(1.5.dp).height(44.dp).background(p.ruleStrong))
            val on = i == selected
            Box(
                Modifier.weight(1f).height(44.dp).background(if (on) p.sel else Color.Transparent)
                    .selectable(on, role = Role.Tab) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = if (on) p.onSel else p.ink)
            }
        }
    }
}

/** Full-width square button: filled ink, or outlined. */
@Composable
fun BlockButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, outlined: Boolean = false, enabled: Boolean = true, fill: Color? = null, onFill: Color? = null) {
    val p = LocalPalette.current
    val bg = if (outlined) Color.Transparent else fill ?: p.sel
    val fg = if (outlined) p.ink else onFill ?: p.onSel
    Box(
        modifier.fillMaxWidth().height(48.dp)
            .then(if (outlined) Modifier.border(1.5.dp, p.ruleStrong) else Modifier.background(if (enabled) bg else p.track))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text.uppercase(), style = Type.section.copy(fontSize = 14.sp), color = if (enabled) fg else p.ink3)
    }
}

/** Outlined mono chip, for comparisons such as "−6% vs previous week". */
@Composable
fun Chip(text: String, color: Color = LocalPalette.current.ink) {
    val p = LocalPalette.current
    Text(text, style = Type.cap, color = color, modifier = Modifier.border(1.dp, p.rule).padding(horizontal = 7.dp, vertical = 3.dp))
}

@Composable
fun Swatch(color: Color, size: Int = 9) {
    Box(Modifier.size(size.dp).background(color))
}

/** One legend line: swatch, name, value. */
@Composable
fun LegendRow(color: Color, name: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch(color)
            Spacer(Modifier.width(8.dp))
            Text(name, style = Type.small, color = p.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Num(value, style = Type.num.copy(fontSize = 12.sp))
        }
        Rule()
    }
}

/** Legend in two columns. */
@Composable
fun LegendGrid(items: List<Triple<Color, String, String>>) {
    Column {
        items.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { (c, n, v) -> LegendRow(c, n, v, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Day labels under a chart; all of them up to a week, else first, middle and last. */
@Composable
fun AxisLabels(labels: List<String>, emphasiseLast: Boolean = true) {
    val p = LocalPalette.current
    if (labels.isEmpty()) return
    if (labels.size <= 7) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            labels.forEachIndexed { i, l ->
                val last = emphasiseLast && i == labels.lastIndex
                Text(
                    l, style = Type.axis.copy(fontWeight = if (last) FontWeight.Bold else FontWeight.Normal),
                    color = if (last) p.ink else p.ink3, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1,
                )
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(labels.first(), labels[labels.size / 2], labels.last()).forEachIndexed { i, l ->
                Text(l, style = Type.axis.copy(fontWeight = if (i == 2) FontWeight.Bold else FontWeight.Normal), color = if (i == 2) p.ink else p.ink3)
            }
        }
    }
}
