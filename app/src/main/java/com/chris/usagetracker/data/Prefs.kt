package com.chris.usagetracker.data

import android.content.Context
import com.chris.usagetracker.BuildConfig
import java.time.LocalDate
import java.util.UUID

/** Small settings and checkpoints, kept in app-private SharedPreferences. */
class Prefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val deviceId: String
        get() = synchronized(DataLock) {
            p.getString("device_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("device_id", it).apply() }
        }

    /** Set at build time from local.properties (ingest.url / ingest.token). */
    val workerUrl: String get() = BuildConfig.INGEST_URL
    val token: String get() = BuildConfig.INGEST_TOKEN

    var retentionDays: Int
        get() = p.getInt("retention_days", 90)
        set(v) = p.edit().putInt("retention_days", v).apply()

    /** "light" or "dark"; empty until the user picks one in Settings, which means follow the system. */
    var theme: String
        get() = p.getString("theme", "") ?: ""
        set(v) = p.edit().putString("theme", v).apply()

    var dataVersion: Int
        get() = p.getInt("data_version", 1)
        set(v) = p.edit().putInt("data_version", v).apply()

    var lastCollect: Long
        get() = p.getLong("last_collect", 0)
        set(v) = p.edit().putLong("last_collect", v).apply()

    /** First day that changed since the last successful upload; null until the first one. */
    var uploadFromDay: LocalDate?
        get() = p.getString("upload_from_day", null)?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
        set(v) = p.edit().putString("upload_from_day", v?.toString() ?: "").apply()

    var lastUploadedSampleTs: Long
        get() = p.getLong("last_uploaded_sample", 0)
        set(v) = p.edit().putLong("last_uploaded_sample", v).apply()

    var lastSync: Long
        get() = p.getLong("last_sync", 0)
        set(v) = p.edit().putLong("last_sync", v).apply()

    var lastSyncOk: Boolean
        get() = p.getBoolean("last_sync_ok", false)
        set(v) = p.edit().putBoolean("last_sync_ok", v).apply()

    var lastSyncResult: String
        get() = p.getString("last_sync_result", "") ?: ""
        set(v) = p.edit().putString("last_sync_result", v).apply()
}
