package com.chris.usagetracker.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.chris.usagetracker.collect.Consumer
import com.chris.usagetracker.collect.TimeRange
import java.time.LocalDate

data class AppUsage(val day: LocalDate, val pkg: String, val label: String, val fgMs: Long, val launches: Int, val lastUsed: Long)
data class ScreenSession(val day: LocalDate, override val start: Long, override val end: Long) : TimeRange
data class Unlocks(val day: LocalDate, val count: Int)
data class BatterySample(
    val ts: Long, val level: Float, val charging: Boolean, val plug: Int, val tempC: Float,
    val voltageMv: Int, val currentUa: Long?, val chargeUah: Long?,
)

/** Where a per-app battery figure comes from; each source has one unit. */
enum class BatterySource(val key: String, val unit: String) {
    /** Estimated from screen time and readings, in percentage points of battery. */
    ESTIMATE("estimate", "pct"),

    /** The system's own figure, in mAh since the last full charge. */
    SYSTEM("system", "mah");

    companion object {
        fun of(key: String) = entries.first { it.key == key }
    }
}

data class AppBattery(val day: LocalDate, val consumer: Consumer, val source: BatterySource, val amount: Double)

/**
 * Local store. Days are stored as yyyy-MM-dd text, which sorts like the dates themselves;
 * times are epoch milliseconds. Day ranges are inclusive, and a null end means no end.
 */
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
        fromDay: LocalDate, usage: List<AppUsage>, sessions: List<ScreenSession>,
        unlocks: List<Unlocks>, estimates: List<AppBattery>,
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val arg = arrayOf(fromDay.toString())
            db.delete("app_usage", "day >= ?", arg)
            db.delete("screen_session", "day >= ?", arg)
            db.delete("unlocks", "day >= ?", arg)
            db.delete("app_battery", "day >= ? AND source = '${BatterySource.ESTIMATE.key}'", arg)
            usage.forEach { u ->
                db.insert("app_usage", null, ContentValues().apply {
                    put("day", u.day.toString()); put("pkg", u.pkg); put("label", u.label); put("fg_ms", u.fgMs)
                    put("launches", u.launches); put("last_used", u.lastUsed)
                })
            }
            sessions.forEach { s ->
                db.insert("screen_session", null, ContentValues().apply {
                    put("day", s.day.toString()); put("start", s.start); put("end", s.end)
                })
            }
            unlocks.forEach { u ->
                db.insert("unlocks", null, ContentValues().apply { put("day", u.day.toString()); put("count", u.count) })
            }
            estimates.forEach { putBattery(db, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Replaces the system figures for [day] (they are a running total since the last full charge). */
    fun replaceSystemBattery(day: LocalDate, rows: List<AppBattery>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("app_battery", "day = ? AND source = '${BatterySource.SYSTEM.key}'", arrayOf(day.toString()))
            rows.forEach { putBattery(db, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun putBattery(db: SQLiteDatabase, b: AppBattery) {
        db.insertWithOnConflict("app_battery", null, ContentValues().apply {
            put("day", b.day.toString()); put("pkg", b.consumer.key); put("source", b.source.key)
            put("amount", b.amount); put("unit", b.source.unit)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Earliest day with any per-day row, or null when there is none. */
    fun firstDay(): LocalDate? = query(
        "SELECT MIN(d) FROM (SELECT MIN(day) d FROM app_usage UNION ALL SELECT MIN(day) FROM screen_session" +
            " UNION ALL SELECT MIN(day) FROM unlocks UNION ALL SELECT MIN(day) FROM app_battery)",
    ) { if (it.isNull(0)) null else LocalDate.parse(it.getString(0)) }.firstOrNull()

    fun prune(beforeDay: LocalDate, beforeTs: Long) {
        val db = writableDatabase
        val arg = arrayOf(beforeDay.toString())
        db.delete("app_usage", "day < ?", arg)
        db.delete("screen_session", "day < ?", arg)
        db.delete("unlocks", "day < ?", arg)
        db.delete("app_battery", "day < ?", arg)
        db.delete("battery_sample", "ts < ?", arrayOf(beforeTs.toString()))
    }

    fun appUsage(from: LocalDate, to: LocalDate? = null): List<AppUsage> =
        queryDays("SELECT day, pkg, label, fg_ms, launches, last_used FROM app_usage", from, to) {
            AppUsage(it.day(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4), it.getLong(5))
        }

    fun sessions(from: LocalDate, to: LocalDate? = null): List<ScreenSession> =
        queryDays("SELECT day, start, `end` FROM screen_session", from, to, orderBy = "start") {
            ScreenSession(it.day(0), it.getLong(1), it.getLong(2))
        }

    fun unlocks(from: LocalDate, to: LocalDate? = null): List<Unlocks> =
        queryDays("SELECT day, count FROM unlocks", from, to) { Unlocks(it.day(0), it.getInt(1)) }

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

    fun appBattery(from: LocalDate, to: LocalDate? = null): List<AppBattery> =
        queryDays("SELECT day, pkg, source, amount FROM app_battery", from, to) {
            AppBattery(it.day(0), Consumer.of(it.getString(1)), BatterySource.of(it.getString(2)), it.getDouble(3))
        }

    private fun Cursor.day(i: Int): LocalDate = LocalDate.parse(getString(i))

    private fun <T> queryDays(
        select: String, from: LocalDate, to: LocalDate?, orderBy: String? = null, map: (Cursor) -> T,
    ): List<T> {
        val where = if (to == null) " WHERE day >= ?" else " WHERE day >= ? AND day <= ?"
        val args = listOfNotNull(from.toString(), to?.toString()).toTypedArray()
        return query(select + where + (orderBy?.let { " ORDER BY $it" } ?: ""), *args, map = map)
    }

    private fun <T> query(sql: String, vararg args: String, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }

    companion object {
        @Volatile private var instance: Db? = null
        fun get(ctx: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(ctx.applicationContext).also { instance = it }
        }
    }
}
