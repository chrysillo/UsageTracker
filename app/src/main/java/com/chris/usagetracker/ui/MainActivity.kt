package com.chris.usagetracker.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.chris.usagetracker.R
import com.chris.usagetracker.collect.BatterySampler
import com.chris.usagetracker.collect.Permissions
import com.chris.usagetracker.collect.UsageCollector
import com.chris.usagetracker.data.Db
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val label: String, val icon: Int) {
    SCREEN("Screen", R.drawable.ic_tab_screen),
    APPS("Apps", R.drawable.ic_tab_apps),
    BATTERY("Battery", R.drawable.ic_tab_battery),
    SETTINGS("Settings", R.drawable.ic_tab_settings),
}

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { Main(resumes) } }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun Main(resumes: Int) {
    val ctx = LocalContext.current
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

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            if (!hasAccess) UsageAccessCard()
            if (tab != Tab.SETTINGS) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Range.entries.forEach { r -> FilterChip(range == r, { range = r }, { Text(r.label) }) }
                }
            }
            when (tab) {
                Tab.SCREEN -> ScreenTimeScreen(db, range, refresh)
                Tab.APPS -> AppsScreen(db, range, refresh)
                Tab.BATTERY -> BatteryScreen(db, range, refresh)
                Tab.SETTINGS -> SettingsScreen(refresh)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
