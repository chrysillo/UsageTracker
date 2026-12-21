package com.chris.usagetracker.ui

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.R
import com.chris.usagetracker.collect.BatterySampler
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.collect.UsageCollector
import com.chris.usagetracker.data.Db
import com.chris.usagetracker.data.Prefs
import kotlinx.coroutines.Dispatchers
import java.time.LocalDate
import kotlinx.coroutines.withContext

private enum class Tab(val label: String, val title: String, val icon: Int) {
    BATTERY("Battery", "Battery", R.drawable.ic_tab_battery),
    SCREEN("Screen", "Screen time", R.drawable.ic_tab_screen),
    APPS("Apps", "Apps", R.drawable.ic_tab_apps),
    SETTINGS("Settings", "Settings", R.drawable.ic_tab_settings),
}

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs = remember { Prefs(this) }
            val system = isSystemInDarkTheme()
            var dark by remember { mutableStateOf(prefs.theme.ifEmpty { if (system) "dark" else "light" } == "dark") }
            // Status and navigation bar icons follow the app's theme, not the system's.
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(style, style)
            }
            AppTheme(dark) {
                Main(resumes, dark) { dark = it; prefs.theme = if (it) "dark" else "light" }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }
}

/** Bottom navigation: icon and mono label; the current tab is a solid ink block. */
@Composable
private fun NavBar(current: Tab, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.bg)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.ruleStrong))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(72.dp).selectableGroup()) {
            Tab.entries.forEach { t ->
                val on = t == current
                Column(
                    Modifier.weight(1f).fillMaxSize().background(if (on) p.sel else Color.Transparent)
                        .selectable(on, role = Role.Tab) { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(painterResource(t.icon), contentDescription = null, tint = if (on) p.onSel else p.ink2)
                    Text(
                        t.label.uppercase(), style = Type.axis.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Normal),
                        color = if (on) p.onSel else p.ink2, modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Main(resumes: Int, dark: Boolean, onTheme: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val db = remember { Db.get(ctx) }
    var tab by rememberSaveable { mutableStateOf(Tab.BATTERY) }
    var range by rememberSaveable { mutableStateOf(Range.WEEK) }
    // A day in the period shown; stepping back and forth moves it a whole period at a time.
    var end by rememberSaveable { mutableStateOf(LocalDate.now()) }
    val today = LocalDate.now()
    var refresh by remember { mutableIntStateOf(0) }
    var hasAccess by remember { mutableStateOf(true) }

    // Opening the app brings the data up to date: one battery reading and a usage rebuild.
    LaunchedEffect(resumes) {
        hasAccess = Permissions.hasUsageAccess(ctx)
        withContext(Dispatchers.IO) {
            BatterySampler.sample(ctx)?.let(db::insertSample)
            UsageCollector(ctx).run()
        }
        refresh++
    }

    Column(Modifier.fillMaxSize().background(p.bg)) {
        // Each tab starts at the top rather than at the previous tab's scroll position.
        val scroll = rememberSaveable(tab, range, end, saver = ScrollState.Saver) { ScrollState(0) }
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            if (!hasAccess) UsageAccessBanner()
            Column(Modifier.padding(horizontal = 20.dp).then(if (hasAccess) Modifier.statusBarsPadding() else Modifier)) {
                val first by load(refresh) { db.firstDay() }
                Header(tab.title)
                // The range picker sits right above what it controls; each screen places it after
                // anything that doesn't depend on the range.
                val filter: @Composable () -> Unit = {
                    Row(Modifier.fillMaxWidth().padding(top = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).height(2.dp).background(p.ruleStrong))
                    }
                    Segmented(Range.entries.map { it.label }, range.ordinal, { range = Range.entries[it]; end = today }, Modifier.padding(top = 12.dp))
                    if (range != Range.ALL) {
                        // Nothing to step back to before the first recorded day.
                        val canBack = first?.let { range.start(end) > it } ?: false
                        val canNext = !range.isCurrent(end)
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            StepArrow("‹", "Previous ${range.noun}", canBack) { end = range.shift(end, -1) }
                            Text(
                                periodLabel(range, end, first), style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = p.ink,
                                textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
                                    .then(if (canNext) Modifier.selectable(false, role = Role.Button) { end = today } else Modifier),
                            )
                            StepArrow("›", "Next ${range.noun}", canNext) { end = minOf(range.shift(end, 1), today) }
                        }
                    } else {
                        Cap(periodLabel(range, end, first), Modifier.padding(top = 12.dp))
                    }
                }
                when (tab) {
                    Tab.SCREEN -> ScreenTimeScreen(db, range, end, refresh, filter)
                    Tab.APPS -> AppsScreen(db, range, end, refresh, filter)
                    Tab.BATTERY -> BatteryScreen(db, range, end, refresh, filter) { range = Range.DAY; end = it }
                    Tab.SETTINGS -> SettingsScreen(refresh, dark, onTheme)
                }
                Spacer(Modifier.height(28.dp))
            }
        }
        NavBar(tab) { tab = it }
    }
}

/** Square arrow button for stepping between periods; faint and inert when there's nowhere to go. */
@Composable
private fun StepArrow(glyph: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.size(44.dp).border(1.5.dp, if (enabled) p.ruleStrong else p.rule)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = Type.section.copy(fontSize = 20.sp), color = if (enabled) p.ink else p.ink3)
    }
}
