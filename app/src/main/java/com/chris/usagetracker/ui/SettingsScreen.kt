package com.chris.usagetracker.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.data.Prefs
import com.chris.usagetracker.work.Scheduler
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

fun openUsageAccess(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

fun adbGrantCommand(ctx: Context) = "adb shell pm grant ${ctx.packageName} android.permission.BATTERY_STATS"

/** Full-width banner shown above every tab while usage access is missing. */
@Composable
fun UsageAccessBanner() {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.warnBg).statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(18.dp)) {
                val w = 2.dp.toPx()
                drawLine(p.warn, Offset(size.width / 2, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
                drawLine(p.warn, Offset(size.width, size.height), Offset(0f, size.height), w, StrokeCap.Round)
                drawLine(p.warn, Offset(0f, size.height), Offset(size.width / 2, 0f), w, StrokeCap.Round)
                drawLine(p.warn, Offset(size.width / 2, size.height * 0.4f), Offset(size.width / 2, size.height * 0.68f), w, StrokeCap.Round)
            }
            Spacer(Modifier.width(10.dp))
            Text("Usage access needed", style = Type.title.copy(fontSize = Type.figure.fontSize), color = p.onWarnBg)
        }
        Text(
            "Android keeps a history of app and screen use. Allow this app to read it; nothing runs in the background to track you live.",
            style = Type.small, color = p.onWarnBg, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp),
        )
        BlockButton("Open Usage access settings", { openUsageAccess(ctx) })
    }
}

/** Three-stop slider for the retention choice; tap a stop to pick it. */
@Composable
private fun StepSlider(options: List<Int>, value: Int, label: (Int) -> String, onChange: (Int) -> Unit) {
    val p = LocalPalette.current
    val idx = options.indexOf(value).coerceAtLeast(0)
    Column(Modifier.padding(top = 8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp).selectableGroup()) {
            val w = maxWidth
            val step = (w - 20.dp) / (options.size - 1)
            Box(Modifier.padding(start = 10.dp, end = 10.dp).offset(y = 20.dp).fillMaxWidth().height(4.dp).background(p.track))
            Box(Modifier.padding(start = 10.dp).offset(y = 20.dp).width(step * idx).height(4.dp).background(p.ink))
            options.forEachIndexed { i, o ->
                val on = i == idx
                Box(
                    Modifier.offset(x = step * i - 12.dp).width(44.dp).height(44.dp)
                        .selectable(on, role = Role.RadioButton) { onChange(o) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Box(Modifier.width(22.dp).height(28.dp).background(p.ink))
                    else Box(Modifier.size(12.dp).background(if (i < idx) p.ink else p.track))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            options.forEachIndexed { i, o ->
                Text(
                    label(o), style = if (i == idx) Type.bodyStrong else Type.num.copy(fontWeight = FontWeight.Normal),
                    color = if (i == idx) p.ink else p.ink2,
                    modifier = Modifier.clickable(role = Role.RadioButton) { onChange(o) },
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(refresh: Int, dark: Boolean, onTheme: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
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

    Column {
        Section(1, "Theme") {
            Segmented(listOf("Light", "Dark"), if (dark) 1 else 0, { onTheme(it == 1) })
        }

        Section(2, "Cloudflare sync") {
            val (mark, headline, detail) = when {
                syncing -> Triple(p.ink3, "Syncing…", "")
                lastSync == 0L -> Triple(p.ink3, "Not synced yet", "")
                else -> {
                    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastSync))
                    if (ok) Triple(p.ok, "Synced", time) else Triple(p.error, "Sync failed", "$time: ${prefs.lastSyncResult}")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(mark))
                Spacer(Modifier.width(10.dp))
                Text(headline, style = Type.bodyStrong, color = if (mark == p.error) p.error else p.ink, modifier = Modifier.weight(1f))
                if (ok || syncing) Num(detail, color = p.ink2)
            }
            if (!ok && detail.isNotEmpty() && !syncing) Text(detail, style = Type.small, color = p.error, modifier = Modifier.padding(top = 4.dp))
            if (configured) {
                KeyValue("Uploads to", android.net.Uri.parse(prefs.workerUrl).host ?: prefs.workerUrl)
                Text(
                    "Uploads happen automatically while the phone is charging and online.",
                    style = Type.cap.copy(letterSpacing = Type.axis.letterSpacing), color = p.ink2, modifier = Modifier.padding(vertical = 12.dp),
                )
                BlockButton("Sync now", { Scheduler.syncNow(ctx); syncing = true }, enabled = !syncing)
            } else {
                Text(
                    "No upload target in this build. Add ingest.url and ingest.token to local.properties and rebuild.",
                    style = Type.small, color = p.error, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        Section(3, "Keep data on the phone for") {
            StepSlider(listOf(30, 90, 365), retention, { "$it days" }) { retention = it; prefs.retentionDays = it }
        }

        Section(4, "Permissions") {
            val usage = remember(refresh) { Permissions.hasUsageAccess(ctx) }
            val stats = remember(refresh) { Permissions.hasBatteryStats(ctx) }
            KeyValue("Usage access", if (usage) "Allowed" else "Not allowed", if (usage) p.ok else p.error)
            if (!usage) BlockButton("Allow", { openUsageAccess(ctx) }, Modifier.padding(vertical = 10.dp))
            KeyValue("System battery figures", if (stats) "Granted" else "Not granted · optional", if (stats) p.ok else p.ink2, last = stats)
            if (!stats) {
                Text(
                    "For the system's own per-app battery figures, connect the phone with USB debugging on and run:",
                    style = Type.small, color = p.ink2, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
                )
                Text(
                    adbGrantCommand(ctx), style = Type.cap.copy(letterSpacing = Type.axis.letterSpacing), color = p.ink,
                    modifier = Modifier.fillMaxWidth().background(p.raised).padding(12.dp),
                )
                BlockButton("Copy command", { clipboard.setText(AnnotatedString(adbGrantCommand(ctx))) }, Modifier.padding(top = 10.dp), outlined = true)
                Text(
                    "Some Android versions block these figures for apps even with the grant; the estimate is used then.",
                    style = Type.axis, color = p.ink3, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}
