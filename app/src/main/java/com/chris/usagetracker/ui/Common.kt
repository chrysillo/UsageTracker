package com.chris.usagetracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.SCREEN_OFF
import com.chris.usagetracker.collect.SCREEN_OTHER
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class Range(val days: Int, val label: String) {
    DAY(1, "Day"), WEEK(7, "Week"), MONTH(30, "Month"), QUARTER(90, "90 days");

    fun dates(today: LocalDate = LocalDate.now()): List<LocalDate> = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
}

private val shortDate = DateTimeFormatter.ofPattern("MMM d")
fun LocalDate.short(): String = if (this == LocalDate.now()) "Today" else format(shortDate)

fun formatDuration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> if (ms > 0) "<1m" else "0m"
        m < 60 -> "${m}m"
        else -> "${m / 60}h ${m % 60}m"
    }
}

fun displayName(pkg: String, labels: Map<String, String>): String = when (pkg) {
    SCREEN_OFF -> "Screen off / background"
    SCREEN_OTHER -> "Screen on (system / other)"
    else -> labels[pkg] ?: pkg
}

/** Loads data off the main thread whenever any key changes. */
@Composable
fun <T> load(vararg keys: Any?, block: () -> T): State<T?> = produceState<T?>(null, *keys) {
    value = withContext(Dispatchers.IO) { block() }
}

@Composable
fun Section(title: String, subtitle: String = "", content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.padding(top = 12.dp), content = content)
        }
    }
}

@Composable
fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
