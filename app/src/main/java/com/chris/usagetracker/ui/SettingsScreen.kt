package com.chris.usagetracker.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.data.Prefs
import com.chris.usagetracker.work.Scheduler
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

fun openUsageAccess(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

fun adbGrantCommand(ctx: Context) = "adb shell pm grant ${ctx.packageName} android.permission.BATTERY_STATS"

@Composable
fun UsageAccessCard() {
    val ctx = LocalContext.current
    Section("Usage access needed", "Android keeps a history of app and screen use. Allow this app to read it; nothing runs in the background to track you live.") {
        Button(onClick = { openUsageAccess(ctx) }) { Text("Open Usage access settings") }
    }
}

@Composable
fun SettingsScreen(refresh: Int) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val clipboard = LocalClipboardManager.current
    var retention by remember { mutableIntStateOf(prefs.retentionDays) }
    val configured = prefs.workerUrl.isNotEmpty() && prefs.token.isNotEmpty()
    var lastSync by remember(refresh) { mutableLongStateOf(prefs.lastSync) }
    var syncing by remember { mutableStateOf(false) }
    // After "Sync now", watch for the upload to record a result (gives up after a minute).
    LaunchedEffect(syncing) {
        if (!syncing) return@LaunchedEffect
        val before = prefs.lastSync
        repeat(60) {
            delay(1000)
            if (prefs.lastSync != before) { lastSync = prefs.lastSync; syncing = false; return@LaunchedEffect }
        }
        syncing = false
    }
    val ok = remember(lastSync) { prefs.lastSyncOk }
    val status = when {
        syncing -> "Syncing…"
        lastSync == 0L -> "Not synced yet"
        else -> {
            val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastSync))
            if (ok) "✓ Synced $time" else "✗ Sync failed $time: ${prefs.lastSyncResult}"
        }
    }

    Column {
        Section("Cloudflare sync", "Uploads happen automatically while the phone is charging and online.") {
            if (configured) {
                Text("Uploads to ${android.net.Uri.parse(prefs.workerUrl).host ?: prefs.workerUrl}")
                Button(onClick = { Scheduler.syncNow(ctx); syncing = true }, Modifier.padding(top = 12.dp), enabled = !syncing) {
                    Text("Sync now")
                }
            } else {
                Text(
                    "No upload target in this build. Add ingest.url and ingest.token to local.properties and rebuild.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
                color = if (!syncing && lastSync != 0L && !ok) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        Section("Keep data on the phone for") {
            Row {
                listOf(30, 90, 365).forEach { days ->
                    FilterChip(retention == days, { retention = days; prefs.retentionDays = days }, { Text("$days days") })
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        Section("Permissions") {
            val usage = remember(refresh) { Permissions.hasUsageAccess(ctx) }
            val stats = remember(refresh) { Permissions.hasBatteryStats(ctx) }
            Text("Usage access: ${if (usage) "allowed" else "not allowed"}")
            if (!usage) Button(onClick = { openUsageAccess(ctx) }, Modifier.padding(top = 4.dp)) { Text("Allow") }
            Text("System battery figures: ${if (stats) "granted" else "not granted (optional)"}", Modifier.padding(top = 12.dp))
            if (!stats) {
                Text(
                    "For the system's own per-app battery figures, connect the phone with USB debugging on and run:",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                )
                Text(adbGrantCommand(ctx), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp))
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(adbGrantCommand(ctx))) }) { Text("Copy command") }
                Text(
                    "Some Android versions block these figures for apps even with the grant; the estimate is used then.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
