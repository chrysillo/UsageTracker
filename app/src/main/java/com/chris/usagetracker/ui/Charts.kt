package com.chris.usagetracker.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp

/** Categorical palette: five series colours plus a neutral for "Other". */
val SeriesColors = listOf(
    Color(0xFF3B82F6), Color(0xFFF59E0B), Color(0xFF10B981), Color(0xFFEC4899), Color(0xFF8B5CF6),
)
val OtherColor = Color(0xFF9CA3AF)

private const val CHART_HEIGHT = 170

@Composable
private fun grid(): Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

private fun DrawScope.gridLines(color: Color) {
    for (k in 0..3) {
        val y = size.height * k / 3f
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    }
}

@Composable
private fun AxisLabels(top: String) {
    Text(top, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun XLabels(labels: List<String>) {
    if (labels.isEmpty()) return
    val shown = if (labels.size <= 3) labels else listOf(labels.first(), labels[labels.size / 2], labels.last())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (shown.size == 1) Arrangement.Center else Arrangement.SpaceBetween) {
        shown.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Bars per x position, each made of stacked segments (bottom first). */
@Composable
fun StackedBarChart(
    stacks: List<List<Float>>,
    colors: List<Color>,
    xLabels: List<String>,
    yFormat: (Float) -> String,
    modifier: Modifier = Modifier,
) {
    val max = stacks.maxOfOrNull { it.sum() }?.takeIf { it > 0 } ?: 1f
    val gridColor = grid()
    Column(modifier) {
        AxisLabels(yFormat(max))
        Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT.dp).padding(vertical = 4.dp)) {
            gridLines(gridColor)
            val n = stacks.size.coerceAtLeast(1)
            val slot = size.width / n
            val barW = (slot * 0.7f).coerceAtMost(48.dp.toPx())
            stacks.forEachIndexed { i, stack ->
                var y = size.height
                val x = slot * i + (slot - barW) / 2
                stack.forEachIndexed { j, v ->
                    val h = size.height * v / max
                    if (h > 0) drawRect(colors[j % colors.size], Offset(x, y - h), Size(barW, h))
                    y -= h
                }
            }
        }
        XLabels(xLabels)
    }
}

/**
 * A line over x in [xMin, xMax], with optional shaded x ranges (e.g. charging)
 * and a strip of marks along the bottom (e.g. screen on).
 */
@Composable
fun LineChart(
    points: List<Pair<Float, Float>>,
    xMin: Float,
    xMax: Float,
    yMin: Float,
    yMax: Float,
    color: Color,
    xLabels: List<String>,
    yFormat: (Float) -> String,
    modifier: Modifier = Modifier,
    bands: List<Pair<Float, Float>> = emptyList(),
    bandColor: Color = Color(0x3310B981),
    marks: List<Pair<Float, Float>> = emptyList(),
    markColor: Color = Color(0xFFF59E0B),
    dots: Boolean = false,
) {
    val gridColor = grid()
    Column(modifier) {
        AxisLabels(yFormat(yMax))
        Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT.dp).padding(vertical = 4.dp)) {
            gridLines(gridColor)
            val xs = (xMax - xMin).takeIf { it > 0 } ?: 1f
            val ys = (yMax - yMin).takeIf { it > 0 } ?: 1f
            fun px(x: Float) = size.width * (x - xMin) / xs
            fun py(y: Float) = size.height * (1 - (y - yMin) / ys)
            bands.forEach { (a, b) -> drawRect(bandColor, Offset(px(a), 0f), Size(px(b) - px(a), size.height)) }
            val markH = 4.dp.toPx()
            marks.forEach { (a, b) ->
                drawRect(markColor, Offset(px(a), size.height - markH), Size((px(b) - px(a)).coerceAtLeast(1f), markH))
            }
            if (points.size >= 2) {
                val path = Path()
                points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(px(x), py(y)) else path.lineTo(px(x), py(y)) }
                drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (dots || points.size == 1) points.forEach { (x, y) -> drawCircle(color, 3.dp.toPx(), Offset(px(x), py(y))) }
        }
        XLabels(xLabels)
    }
}

@Composable
fun DonutChart(values: List<Float>, colors: List<Color>, modifier: Modifier = Modifier) {
    val total = values.sum().takeIf { it > 0 } ?: return
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier.size(150.dp)) {
        val stroke = 26.dp.toPx()
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
        var start = -90f
        values.forEachIndexed { i, v ->
            val sweep = 360f * v / total
            drawArc(colors[i % colors.size], start, (sweep - 1f).coerceAtLeast(0.5f), false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            start += sweep
        }
    }
}

/** 24 cells, one per hour, shaded by value. */
@Composable
fun HourHeatmap(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val gap = 2.dp.toPx()
            val w = (size.width - gap * 23) / 24
            values.forEachIndexed { h, v ->
                val c = if (v <= 0) empty else color.copy(alpha = 0.15f + 0.85f * v / max)
                drawRoundRect(c, Offset(h * (w + gap), 0f), Size(w, size.height), CornerRadius(3.dp.toPx()))
            }
        }
        XLabels(listOf("00", "06", "12", "18", "23"))
    }
}

@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
    Canvas(modifier.width(72.dp).height(24.dp)) {
        if (values.size < 2) return@Canvas
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = size.height * (1 - v / max)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun LegendItem(color: Color, text: String, trailing: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1)
        if (trailing.isNotEmpty()) Text(trailing, style = MaterialTheme.typography.bodySmall)
    }
}
