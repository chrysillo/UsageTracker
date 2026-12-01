package com.chris.usagetracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Spoken summary for a chart; empty means the chart is left to the text around it. */
private fun Modifier.describe(text: String) = if (text.isEmpty()) this else semantics { contentDescription = text }

private fun DrawScope.hLines(color: Color, fractions: List<Float>) {
    fractions.forEach { f ->
        val y = size.height * f
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    }
}

/** Path through [pts] with gentle curves (Catmull-Rom), so trends read as a shape rather than steps. */
private fun smoothPath(pts: List<Offset>): Path {
    val path = Path()
    if (pts.isEmpty()) return path
    path.moveTo(pts[0].x, pts[0].y)
    for (i in 0 until pts.size - 1) {
        val p0 = pts.getOrElse(i - 1) { pts[i] }
        val p1 = pts[i]
        val p2 = pts[i + 1]
        val p3 = pts.getOrElse(i + 2) { p2 }
        path.cubicTo(
            p1.x + (p2.x - p0.x) / 6, p1.y + (p2.y - p0.y) / 6,
            p2.x - (p3.x - p1.x) / 6, p2.y - (p3.y - p1.y) / 6,
            p2.x, p2.y,
        )
    }
    return path
}

/** Value labels on the right edge of a chart, top to bottom. */
@Composable
private fun YLabels(labels: List<Pair<Float, String>>, height: Dp) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(height)) {
        labels.forEach { (f, l) ->
            Text(l, style = Type.axis, color = p.ink3, modifier = Modifier.align(Alignment.TopEnd).padding(top = (height.value * f).dp))
        }
    }
}

/**
 * One column per day, made of stacked segments (bottom first). The top segment gets rounded
 * corners so each day reads as one object; segments are separated by a hairline gap.
 */
@Composable
fun StackedBars(
    stacks: List<List<Float>>,
    colors: List<Color>,
    yFormat: (Float) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 140.dp,
    description: String = "",
) {
    val p = LocalPalette.current
    val max = (stacks.maxOfOrNull { it.sum() }?.takeIf { it > 0 } ?: 1f) * 1.08f
    Box(modifier.fillMaxWidth().height(height).describe(description)) {
        Canvas(Modifier.fillMaxSize()) {
            hLines(p.grid, listOf(0.1f, 0.4f, 0.7f))
            val n = stacks.size.coerceAtLeast(1)
            val slot = size.width / n
            val barW = min(slot * 0.62f, 26.dp.toPx()).coerceAtLeast(2f)
            val gap = if (barW > 6) 1.5.dp.toPx() else 0f
            stacks.forEachIndexed { i, stack ->
                val x = slot * i + (slot - barW) / 2
                var y = size.height
                val top = stack.indexOfLast { it > 0 }
                stack.forEachIndexed { j, v ->
                    val h = size.height * v / max
                    if (h <= 0.5f) return@forEachIndexed
                    val color = colors[j % colors.size]
                    if (j == top) {
                        val r = min(barW / 2, h)
                        val path = Path().apply {
                            addRoundRect(RoundRect(x, y - h, x + barW, y, CornerRadius(r), CornerRadius(r), CornerRadius.Zero, CornerRadius.Zero))
                        }
                        drawPath(path, color)
                    } else {
                        drawRect(color, Offset(x, y - h + gap), Size(barW, (h - gap).coerceAtLeast(0.5f)))
                    }
                    y -= h
                }
            }
            drawLine(p.ruleStrong, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), strokeWidth = 1f)
        }
        YLabels(listOf(0.1f to yFormat(max * 0.9f), 0.4f to yFormat(max * 0.6f), 0.7f to yFormat(max * 0.3f)).map { (f, l) -> f - 0.09f to l }, height)
    }
}

/**
 * Minutes per hour as a 24-hour clock: one radial bar per hour, midnight at the top. The busiest
 * hour is drawn at full strength, the rest a step back; empty hours are small track dots.
 */
@Composable
fun HourClock(values: List<Float>, centreTop: String, centreBottom: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
    val peak = values.indexOf(values.maxOrNull())
    val summary = if (values.all { it <= 0f }) "No screen time" else "Busiest hour %02d:00, %.0f minutes".format(peak, values[peak])
    Box(modifier.size(250.dp).semantics(mergeDescendants = true) { contentDescription = summary }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(14.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val r0 = size.minDimension * 0.31f
            val span = size.minDimension * 0.19f
            drawCircle(p.grid, r0 - 4.dp.toPx(), c, style = Stroke(1f))
            val w = 7.dp.toPx()
            values.forEachIndexed { h, v ->
                val a = ((h + 0.5f) / 24f * 2 * PI - PI / 2).toFloat()
                val dir = Offset(cos(a), sin(a))
                if (v <= 0f) {
                    drawCircle(p.track, 2.5.dp.toPx(), c + dir * (r0 + 3.dp.toPx()))
                } else {
                    val len = 5.dp.toPx() + v / max * span
                    drawLine(
                        if (h == peak) p.screenOn else p.screenOn.copy(alpha = 0.45f),
                        c + dir * r0, c + dir * (r0 + len), strokeWidth = w, cap = StrokeCap.Butt,
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centreTop, style = Type.figure, color = p.ink)
            Cap(centreBottom, color = p.ink2)
        }
        listOf("00" to Alignment.TopCenter, "06" to Alignment.CenterEnd, "12" to Alignment.BottomCenter, "18" to Alignment.CenterStart)
            .forEach { (l, al) -> Text(l, style = Type.axis, color = p.ink3, modifier = Modifier.align(al)) }
    }
}

/**
 * A smooth line over daily values with a soft area beneath, an optional dashed reference
 * (e.g. the previous period's daily average) and a dot per day; the last day is emphasised.
 */
@Composable
fun TrendLine(
    values: List<Float>,
    lineColor: Color,
    dotColor: Color,
    lastColor: Color,
    modifier: Modifier = Modifier,
    reference: Float? = null,
    height: Dp = 84.dp,
    area: Boolean = true,
    description: String = "",
) {
    val p = LocalPalette.current
    if (values.isEmpty()) return
    val hi = (listOfNotNull(values.maxOrNull(), reference).maxOrNull() ?: 1f).coerceAtLeast(1f) * 1.12f
    val lo = (listOfNotNull(values.minOrNull(), reference).minOrNull() ?: 0f) * 0.75f
    Canvas(modifier.fillMaxWidth().height(height).describe(description)) {
        val slot = size.width / values.size
        fun y(v: Float) = size.height - 6.dp.toPx() - (v - lo) / (hi - lo).coerceAtLeast(1f) * (size.height - 12.dp.toPx())
        val pts = values.mapIndexed { i, v -> Offset(slot * (i + 0.5f), y(v)) }
        val line = smoothPath(pts)
        if (area && pts.size > 1) {
            val fill = smoothPath(pts).apply {
                lineTo(pts.last().x, size.height); lineTo(pts.first().x, size.height); close()
            }
            drawPath(fill, p.track)
        }
        reference?.let {
            val ry = y(it)
            drawLine(p.ink3, Offset(0f, ry), Offset(size.width, ry), 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
        if (pts.size > 1) drawPath(line, lineColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val showDots = values.size <= 31
        pts.forEachIndexed { i, o ->
            if (i == pts.lastIndex) drawCircle(lastColor, 5.dp.toPx(), o)
            else if (showDots) drawCircle(dotColor, 3.5.dp.toPx(), o)
        }
    }
}

/**
 * Battery level over time: charging spans as soft rounded bands behind the line, and a strip
 * beneath showing when the screen was on.
 */
@Composable
fun LevelChart(
    points: List<Pair<Float, Float>>,
    xMax: Float,
    bands: List<Pair<Float, Float>>,
    marks: List<Pair<Float, Float>>,
    modifier: Modifier = Modifier,
    description: String = "",
) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().describe(description)) {
        Box(Modifier.fillMaxWidth().height(130.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                fun px(x: Float) = size.width * x / xMax.coerceAtLeast(1f)
                fun py(v: Float) = size.height * (1 - v / 100f)
                val r = 3.dp.toPx()
                bands.forEach { (a, b) ->
                    drawRoundRect(p.batteryTint, Offset(px(a), 0f), Size((px(b) - px(a)).coerceAtLeast(2f), size.height), CornerRadius(r))
                }
                hLines(p.grid, listOf(0.004f, 0.5f))
                if (points.size >= 2) {
                    val path = Path()
                    points.forEachIndexed { i, (x, v) -> if (i == 0) path.moveTo(px(x), py(v)) else path.lineTo(px(x), py(v)) }
                    drawPath(path, p.battery, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else points.forEach { (x, v) -> drawCircle(p.battery, 3.dp.toPx(), Offset(px(x), py(v))) }
                drawLine(p.ruleStrong, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
            }
            YLabels(listOf(0.01f to "100", 0.51f to "50"), 130.dp)
        }
        Canvas(Modifier.fillMaxWidth().padding(top = 5.dp).height(8.dp)) {
            drawRect(p.track)
            marks.forEach { (a, b) ->
                val x0 = size.width * a / xMax.coerceAtLeast(1f)
                val x1 = size.width * b / xMax.coerceAtLeast(1f)
                drawRect(p.screenOn, Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(1f), size.height))
            }
        }
    }
}

/** Thick rounded stems from the baseline, one per day; earlier days muted, the last day solid. */
@Composable
fun Lollipops(values: List<Float>, muted: Color, strong: Color, modifier: Modifier = Modifier, height: Dp = 84.dp, description: String = "") {
    val p = LocalPalette.current
    val max = (values.maxOrNull()?.takeIf { it > 0 } ?: 1f) * 1.15f
    Canvas(modifier.fillMaxWidth().height(height).describe(description)) {
        val slot = size.width / values.size.coerceAtLeast(1)
        val w = min(10.dp.toPx(), slot * 0.5f).coerceAtLeast(2f)
        values.forEachIndexed { i, v ->
            if (v <= 0f) return@forEachIndexed
            val x = slot * (i + 0.5f)
            val top = size.height - v / max * size.height
            drawLine(if (i == values.lastIndex) strong else muted, Offset(x, size.height - w / 2), Offset(x, top + w / 2), w, cap = StrokeCap.Round)
        }
        drawLine(p.ruleStrong, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
    }
}

/** Ring split into parts with small gaps, total in the middle. */
@Composable
fun Donut(values: List<Float>, colors: List<Color>, centreTop: String, centreBottom: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val total = values.sum().takeIf { it > 0 } ?: return
    Box(modifier.size(128.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2
            val arc = Size(size.width - stroke, size.height - stroke)
            var start = -90f
            values.forEachIndexed { i, v ->
                val sweep = 360f * v / total
                drawArc(colors[i % colors.size], start + 0.8f, (sweep - 1.6f).coerceAtLeast(0.4f), false, Offset(inset, inset), arc, style = Stroke(stroke))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centreTop, style = Type.figure, color = p.ink)
            Cap(centreBottom, color = p.ink2)
        }
    }
}

/** A single share as a ring, e.g. this app's share of all drain. */
@Composable
fun ShareRing(fraction: Float, color: Color, label: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(84.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            val s = Stroke(10.dp.toPx(), cap = StrokeCap.Round)
            drawArc(p.track, 0f, 360f, false, style = Stroke(10.dp.toPx()))
            if (fraction > 0) drawArc(color, -90f, 360f * fraction.coerceIn(0.01f, 1f), false, style = s)
        }
        Text(label, style = Type.figure.copy(fontSize = 20.sp), color = p.ink)
    }
}

/** A 270° gauge, used for the current battery level. */
@Composable
fun Gauge(fraction: Float, color: Color, label: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(120.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val s = Stroke(12.dp.toPx(), cap = StrokeCap.Round)
            drawArc(p.track, 135f, 270f, false, style = s)
            if (fraction > 0) drawArc(color, 135f, 270f * fraction.coerceIn(0f, 1f), false, style = s)
        }
        Text(label, style = Type.figure.copy(fontSize = 34.sp), color = p.ink)
    }
}

/** Thin continuous line, e.g. temperature, scaled to its own range. */
@Composable
fun ThinLine(points: List<Pair<Float, Float>>, xMax: Float, color: Color, modifier: Modifier = Modifier, description: String = "") {
    val p = LocalPalette.current
    if (points.size < 2) return
    val lo = points.minOf { it.second }
    val hi = points.maxOf { it.second }
    Canvas(modifier.fillMaxWidth().height(54.dp).describe(description)) {
        hLines(p.grid, listOf(0.5f))
        val path = Path()
        points.forEachIndexed { i, (x, v) ->
            val px = size.width * x / xMax.coerceAtLeast(1f)
            val py = size.height - 4.dp.toPx() - (v - lo) / (hi - lo).coerceAtLeast(0.5f) * (size.height - 8.dp.toPx())
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, color, style = Stroke(1.4.dp.toPx(), join = StrokeJoin.Round))
    }
}

/** Small per-day trend for list rows: a curve with a faint area. */
@Composable
fun SparkArea(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
    Canvas(modifier.width(44.dp).height(24.dp)) {
        if (values.size < 2) return@Canvas
        val pts = values.mapIndexed { i, v -> Offset(size.width * i / (values.size - 1), size.height - 2f - v / max * (size.height - 4f)) }
        val area = smoothPath(pts).apply { lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(area, color.copy(alpha = 0.25f))
        drawPath(smoothPath(pts), color, style = Stroke(1.4.dp.toPx(), join = StrokeJoin.Round))
    }
}

/** 100% bar of parts with hairline gaps, percentages underneath. */
@Composable
fun ShareBar(values: List<Float>, colors: List<Color>, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val total = values.sum().takeIf { it > 0 } ?: return
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            values.forEachIndexed { i, v -> if (v > 0) Box(Modifier.weight(v).height(12.dp).background(colors[i % colors.size])) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            values.forEach { v ->
                if (v > 0) {
                    val pct = Math.round(v * 100 / total)
                    Text(if (v / total >= 0.07f) "$pct%" else "", style = Type.axis, color = p.ink3, modifier = Modifier.weight(v), maxLines = 1)
                }
            }
        }
    }
}

/** Value labels above per-day bars, only when every day fits. */
@Composable
fun ValueLabels(labels: List<String>) {
    val p = LocalPalette.current
    if (labels.size > 7) return
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        labels.forEachIndexed { i, l ->
            val last = i == labels.lastIndex
            Text(
                l, style = Type.axis.copy(fontSize = 11.sp, fontWeight = if (last) FontWeight.Bold else FontWeight.Normal),
                color = if (last) p.ink else p.ink3, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1,
            )
        }
    }
}
