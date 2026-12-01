package com.chris.usagetracker.ui

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.R
import com.chris.usagetracker.collect.BatterySampler
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.collect.UsageCollector
import com.chris.usagetracker.data.Db
import com.chris.usagetracker.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val label: String, val title: String, val icon: Int) {
    SCREEN("Screen", "Screen time", R.drawable.ic_tab_screen),
    APPS("Apps", "Apps", R.drawable.ic_tab_apps),
    BATTERY("Battery", "Battery", R.drawable.ic_tab_battery),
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
    var tab by rememberSaveable { mutableStateOf(Tab.SCREEN) }
    var range by rememberSaveable { mutableStateOf(Range.WEEK) }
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
        val scroll = rememberSaveable(tab, saver = ScrollState.Saver) { ScrollState(0) }
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            if (!hasAccess) UsageAccessBanner()
            Column(Modifier.padding(horizontal = 20.dp).then(if (hasAccess) Modifier.statusBarsPadding() else Modifier)) {
                Header(tab.title, if (tab != Tab.SETTINGS) rangeLabel(range) else "")
                if (tab != Tab.SETTINGS) {
                    Segmented(Range.entries.map { it.label }, range.ordinal, { range = Range.entries[it] }, Modifier.padding(top = 14.dp))
                }
                when (tab) {
                    Tab.SCREEN -> ScreenTimeScreen(db, range, refresh)
                    Tab.APPS -> AppsScreen(db, range, refresh)
                    Tab.BATTERY -> BatteryScreen(db, range, refresh)
                    Tab.SETTINGS -> SettingsScreen(refresh, dark, onTheme)
                }
                Spacer(Modifier.height(28.dp))
            }
        }
        NavBar(tab) { tab = it }
    }
}
