package com.chris.usagetracker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class AppUsage(val day: String, val pkg: String, val label: String, val fgMs: Long, val launches: Int, val lastUsed: Long)
data class ScreenSession(val day: String, val start: Long, val end: Long)
data class Unlocks(val day: String, val count: Int)
data class BatterySample(
    val ts: Long, val level: Float, val charging: Boolean, val plug: Int, val tempC: Float,
    val voltageMv: Int, val currentUa: Long?, val chargeUah: Long?,
)
/** [unit] is "pct" for estimates (battery percentage points) or "mah" for system figures. */
data class AppBattery(val day: String, val pkg: String, val source: String, val amount: Double, val unit: String)

/** Local store. Days are local dates as yyyy-MM-dd; times are epoch milliseconds. */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "usage.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE app_usage(day TEXT, pkg TEXT, label TEXT, fg_ms INTEGER, launches INTEGER, last_used INTEGER, PRIMARY KEY(day, pkg))")
        db.execSQL("CREATE TABLE screen_session(day TEXT, start INTEGER, `end` INTEGER, PRIMARY KEY(day, start))")
        db.execSQL("CREATE TABLE unlocks(day TEXT PRIMARY KEY, count INTEGER)")
        db.execSQL("CREATE TABLE battery_sample(ts INTEGER PRIMARY KEY, level REAL, charging INTEGER, plug INTEGER, temp_c REAL, voltage_mv INTEGER, current_ua INTEGER, charge_uah INTEGER)")
        db.execSQL("CREATE TABLE app_battery(day TEXT, pkg TEXT, source TEXT, amount REAL, unit TEXT, PRIMARY KEY(day, pkg, source))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun insertSample(s: BatterySample) {
        writableDatabase.insertWithOnConflict("battery_sample", null, ContentValues().apply {
            put("ts", s.ts); put("level", s.level); put("charging", if (s.charging) 1 else 0); put("plug", s.plug)
            put("temp_c", s.tempC); put("voltage_mv", s.voltageMv); put("current_ua", s.currentUa); put("charge_uah", s.chargeUah)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Replaces everything recorded for days on or after [fromDay] with freshly computed rows. */
    fun replaceDays(
        fromDay: String, usage: List<AppUsage>, sessions: List<ScreenSession>,
        unlocks: List<Unlocks>, estimates: List<AppBattery>,
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val arg = arrayOf(fromDay)
            db.delete("app_usage", "day >= ?", arg)
            db.delete("screen_session", "day >= ?", arg)
            db.delete("unlocks", "day >= ?", arg)
            db.delete("app_battery", "day >= ? AND source = 'estimate'", arg)
            usage.forEach { u ->
                db.insert("app_usage", null, ContentValues().apply {
                    put("day", u.day); put("pkg", u.pkg); put("label", u.label); put("fg_ms", u.fgMs)
                    put("launches", u.launches); put("last_used", u.lastUsed)
                })
            }
            sessions.forEach { s ->
                db.insert("screen_session", null, ContentValues().apply { put("day", s.day); put("start", s.start); put("end", s.end) })
            }
            unlocks.forEach { u -> db.insert("unlocks", null, ContentValues().apply { put("day", u.day); put("count", u.count) }) }
            estimates.forEach { putBattery(db, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces the system figures for [day] (they are a running total since the last full charge). */
    fun replaceSystemBattery(day: String, rows: List<AppBattery>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("app_battery", "day = ? AND source = 'system'", arrayOf(day))
            rows.forEach { putBattery(db, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun putBattery(db: SQLiteDatabase, b: AppBattery) {
        db.insertWithOnConflict("app_battery", null, ContentValues().apply {
            put("day", b.day); put("pkg", b.pkg); put("source", b.source); put("amount", b.amount); put("unit", b.unit)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Earliest day with any per-day row, or null when there is none. */
    fun firstDay(): String? = query(
        "SELECT MIN(d) FROM (SELECT MIN(day) d FROM app_usage UNION ALL SELECT MIN(day) FROM screen_session" +
            " UNION ALL SELECT MIN(day) FROM unlocks UNION ALL SELECT MIN(day) FROM app_battery)",
    ) { if (it.isNull(0)) null else it.getString(0) }.firstOrNull()

    fun prune(beforeDay: String, beforeTs: Long) {
        val db = writableDatabase
        val arg = arrayOf(beforeDay)
        db.delete("app_usage", "day < ?", arg)
        db.delete("screen_session", "day < ?", arg)
        db.delete("unlocks", "day < ?", arg)
        db.delete("app_battery", "day < ?", arg)
        db.delete("battery_sample", "ts < ?", arrayOf(beforeTs.toString()))
    }

    fun appUsage(fromDay: String, toDay: String = "9999"): List<AppUsage> =
        query("SELECT day, pkg, label, fg_ms, launches, last_used FROM app_usage WHERE day >= ? AND day <= ?", fromDay, toDay) {
            AppUsage(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4), it.getLong(5))
        }

    fun sessions(fromDay: String, toDay: String = "9999"): List<ScreenSession> =
        query("SELECT day, start, `end` FROM screen_session WHERE day >= ? AND day <= ? ORDER BY start", fromDay, toDay) {
            ScreenSession(it.getString(0), it.getLong(1), it.getLong(2))
        }

    fun unlocks(fromDay: String, toDay: String = "9999"): List<Unlocks> =
        query("SELECT day, count FROM unlocks WHERE day >= ? AND day <= ?", fromDay, toDay) { Unlocks(it.getString(0), it.getInt(1)) }

    fun samples(fromTs: Long, toTs: Long = Long.MAX_VALUE): List<BatterySample> =
        query(
            "SELECT ts, level, charging, plug, temp_c, voltage_mv, current_ua, charge_uah FROM battery_sample WHERE ts >= ? AND ts <= ? ORDER BY ts",
            fromTs.toString(), toTs.toString(),
        ) {
            BatterySample(
                it.getLong(0), it.getFloat(1), it.getInt(2) == 1, it.getInt(3), it.getFloat(4), it.getInt(5),
                if (it.isNull(6)) null else it.getLong(6), if (it.isNull(7)) null else it.getLong(7),
            )
        }

    fun appBattery(fromDay: String, toDay: String = "9999"): List<AppBattery> =
        query("SELECT day, pkg, source, amount, unit FROM app_battery WHERE day >= ? AND day <= ?", fromDay, toDay) {
            AppBattery(it.getString(0), it.getString(1), it.getString(2), it.getDouble(3), it.getString(4))
        }

    private fun <T> query(sql: String, vararg args: String, map: (android.database.Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }

    companion object {
        @Volatile private var instance: Db? = null
        fun get(ctx: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(ctx.applicationContext).also { instance = it }
        }
    }
}
