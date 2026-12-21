package com.chris.usagetracker.collect

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Process
import com.chris.usagetracker.data.AppBattery
import com.chris.usagetracker.data.AppUsage
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.BatterySource
import com.chris.usagetracker.data.DataLock
import com.chris.usagetracker.data.Db
import com.chris.usagetracker.data.Prefs
import com.chris.usagetracker.data.ScreenSession
import com.chris.usagetracker.data.UploadCheckpoint
import com.chris.usagetracker.data.Unlocks
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object Permissions {
    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasBatteryStats(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.BATTERY_STATS) == PackageManager.PERMISSION_GRANTED
}

/** Reads the battery state the system already keeps; registers nothing and wakes nothing. */
object BatterySampler {
    fun sample(ctx: Context, now: Long = System.currentTimeMillis()): BatterySample? {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plug = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val bm = ctx.getSystemService(BatteryManager::class.java)
        fun prop(id: Int) = bm.getLongProperty(id).takeIf { it != Long.MIN_VALUE && it != 0L }
        return BatterySample(
            ts = now,
            level = level * 100f / scale,
            // Plugged in but held at a charge limit reports "not charging": still not on battery.
            charging = plug != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            plug = plug,
            tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f,
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            currentUa = prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            chargeUah = prop(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
        )
    }
}

/**
 * Real per-app battery use from the system, only when BATTERY_STATS was granted over adb.
 * These are hidden platform APIs, so this is best effort: any failure returns null and the
 * estimate is used instead. Figures are mAh since the battery stats were last reset (full charge).
 */
object SystemBatteryStats {
    fun read(ctx: Context): Map<String, Double>? = try {
        if (!Permissions.hasBatteryStats(ctx)) null else {
            val mgr = ctx.getSystemService("batterystats") ?: error("no service")
            val stats = mgr.javaClass.getMethod("getBatteryUsageStats").invoke(mgr)!!
            val consumers = stats.javaClass.getMethod("getUidBatteryConsumers").invoke(stats) as List<*>
            val pm = ctx.packageManager
            val out = HashMap<String, Double>()
            for (c in consumers) {
                c ?: continue
                val uid = c.javaClass.getMethod("getUid").invoke(c) as Int
                val mah = c.javaClass.getMethod("getConsumedPower").invoke(c) as Double
                if (mah <= 0) continue
                val pkg = pm.getPackagesForUid(uid)?.minOrNull() ?: "uid:$uid"
                out.merge(pkg, mah, Double::plus)
            }
            out
        }
    } catch (t: Throwable) {
        null
    }
}

/** One app holding the phone awake: total partial wakelock time since the last full charge. */
data class Wakelock(val pkg: String, val ms: Long)

/**
 * Partial wakelock time per app from the system's battery stats (needs BATTERY_STATS, like
 * [SystemBatteryStats]). A wakelock stops the phone sleeping while locked, which drains it even
 * though the app itself is charged little power. Best effort: null on any failure.
 */
object WakelockStats {
    fun read(ctx: Context): List<Wakelock>? = try {
        if (!Permissions.hasBatteryStats(ctx)) null else {
            val mgr = ctx.getSystemService("batterystats") ?: error("no service")
            val stats = mgr.javaClass.getMethod("getBatteryUsageStats").invoke(mgr)!!
            val consumers = stats.javaClass.getMethod("getUidBatteryConsumers").invoke(stats) as List<*>
            val bc = Class.forName("android.os.BatteryConsumer")
            val component = bc.getField("POWER_COMPONENT_WAKELOCK").getInt(null)
            val duration = bc.getMethod("getUsageDurationMillis", Int::class.javaPrimitiveType)
            val pm = ctx.packageManager
            val out = HashMap<String, Long>()
            for (c in consumers) {
                c ?: continue
                val uid = c.javaClass.getMethod("getUid").invoke(c) as Int
                val ms = duration.invoke(c, component) as Long
                if (ms <= 0) continue
                val pkg = pm.getPackagesForUid(uid)?.minOrNull() ?: "uid:$uid"
                out.merge(pkg, ms, Long::plus)
            }
            out.map { (k, v) -> Wakelock(k, v) }.sortedByDescending { it.ms }
        }
    } catch (t: Throwable) {
        null
    }
}

/** App rows with less foreground time than this in a day are accidental and not kept. */
const val MIN_APP_MS = 5_000L

/** Bump when the rules for what gets recorded change; forces a rebuild and full re-upload. */
const val DATA_VERSION = 3

private data class DayApp(val day: LocalDate, val pkg: String)

private class UsageTotals {
    var fgMs = 0L
    var launches = 0
    var lastUsed = 0L
}

/** Rebuilds the stored usage from the system's own usage history; cheap to run every few hours. */
class UsageCollector(private val ctx: Context) {
    private val db = Db.get(ctx)
    private val prefs = Prefs(ctx)
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val labels = HashMap<String, String>()

    fun run(now: Long = System.currentTimeMillis()) {
        synchronized(DataLock) { collect(now) }
    }

    private fun collect(now: Long) {
        if (!Permissions.hasUsageAccess(ctx)) return
        if (prefs.dataVersion < DATA_VERSION) {
            // The rules for what counts changed: rebuild what the system still remembers. Older
            // days keep their figures, here and in D1; the rebuilt days are re-uploaded through
            // the usual checkpoint below.
            prefs.lastCollect = 0
            prefs.dataVersion = DATA_VERSION
        }
        val last = prefs.lastCollect.takeIf { it > 0 } ?: (now - 7L * 24 * 3600 * 1000)
        val fromDate = Instant.ofEpochMilli(minOf(last, now)).atZone(zone).toLocalDate()
        val from = startOfDay(fromDate, zone)

        // Readings can be up to MAX_GAP_MS apart, so a drop counted on the first day may have begun
        // the day before: the timeline reaches back that far, and only whole days are stored.
        val lead = from - MAX_GAP_MS
        val raw = buildTimeline(readEvents(lead - 2 * 3600 * 1000, now), lead, now)
        // Only apps a person opens count; time on the home screen or in system UI
        // becomes "screen on (system / other)" in the battery estimate.
        val tl = raw.copy(
            foreground = raw.foreground.filter { isUserApp(it.pkg) },
            launches = raw.launches.filter { isUserApp(it.pkg) },
        )

        val usage = HashMap<DayApp, UsageTotals>()
        for (app in tl.foreground) {
            for ((day, piece) in splitByDay(app, zone)) {
                if (day < fromDate) continue
                val t = usage.getOrPut(DayApp(day, app.pkg)) { UsageTotals() }
                t.fgMs += piece.length
                t.lastUsed = maxOf(t.lastUsed, piece.end)
            }
        }
        tl.launches.filter { it.ts >= from }.forEach { l -> usage.getOrPut(DayApp(dayOf(l.ts, zone), l.pkg)) { UsageTotals() }.launches++ }
        val usageRows = usage.filterValues { it.fgMs >= MIN_APP_MS }
            .map { (k, t) -> AppUsage(k.day, k.pkg, label(k.pkg), t.fgMs, t.launches, t.lastUsed) }
        val sessions = tl.screenOn.flatMap { splitByDay(it, zone) }.filter { (d, _) -> d >= fromDate }.map { (d, i) -> ScreenSession(d, i.start, i.end) }
        val unlocks = tl.unlocks.filter { it >= from }.groupingBy { dayOf(it, zone) }.eachCount().map { (d, n) -> Unlocks(d, n) }

        val samples = db.samples(lead, now).map { it.toSample() }
        val estimates = attributeBattery(samples, tl.foreground, tl.screenOn, zone)
            .filterKeys { it.day >= fromDate }
            .map { (k, v) -> AppBattery(k.day, k.consumer, BatterySource.ESTIMATE, v) }

        db.replaceDays(fromDate, usageRows, sessions, unlocks, estimates)

        SystemBatteryStats.read(ctx)?.let { sys ->
            val today = LocalDate.now(zone)
            db.replaceSystemBattery(today, sys.map { (pkg, mah) -> AppBattery(today, Consumer.App(pkg), BatterySource.SYSTEM, mah) })
        }

        prefs.lastCollect = now
        prefs.uploadFromDay = UploadCheckpoint.afterCollect(prefs.uploadFromDay, fromDate)
    }

    private fun readEvents(from: Long, to: Long): List<Ev> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val events = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        val out = ArrayList<Ev>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            out += Ev(e.timeStamp, e.eventType, e.packageName ?: "", e.className ?: "")
        }
        return out
    }

    private val homeApps: Set<String> by lazy {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }.toSet()
    }
    private val userApps = HashMap<String, Boolean>()

    /** Has an icon in the app drawer and isn't the home screen or System UI. */
    private fun isUserApp(pkg: String): Boolean = userApps.getOrPut(pkg) {
        pkg.isNotEmpty() && pkg != "com.android.systemui" && pkg !in homeApps &&
            ctx.packageManager.getLaunchIntentForPackage(pkg) != null
    }

    private fun label(pkg: String): String = labels.getOrPut(pkg) {
        try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }
}
