package com.chris.usagetracker.work

import android.content.Context
import com.chris.usagetracker.data.DataLock
import com.chris.usagetracker.data.Db
import com.chris.usagetracker.data.Prefs
import com.chris.usagetracker.data.UploadCheckpoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.zip.GZIPOutputStream

/**
 * Sends everything changed since the last successful upload as one gzipped JSON POST.
 * The Worker upserts, so sending a day twice is harmless; checkpoints move only after a 2xx.
 */
class Uploader(ctx: Context) {
    enum class Outcome { OK, RETRY, FAILED }

    private val db = Db.get(ctx)
    private val prefs = Prefs(ctx)

    /** Holds [DataLock] throughout, so no rebuild can change rows or the checkpoint mid-upload. */
    fun upload(): Outcome = synchronized(DataLock) { send() }

    private fun send(): Outcome {
        // Today keeps changing, so after a success the next upload starts again from this day.
        val today = LocalDate.now().toString()
        val fromDay = UploadCheckpoint.uploadFrom(prefs.uploadFromDay, db.firstDay(), today)
        val sinceTs = prefs.lastUploadedSampleTs
        val samples = db.samples(sinceTs + 1)
        val body = JSONObject().apply {
            put("device_id", prefs.deviceId)
            put("from_day", fromDay)
            put("app_usage", JSONArray(db.appUsage(fromDay).map {
                JSONObject().put("day", it.day).put("pkg", it.pkg).put("label", it.label)
                    .put("fg_ms", it.fgMs).put("launches", it.launches).put("last_used", it.lastUsed)
            }))
            put("screen_sessions", JSONArray(db.sessions(fromDay).map {
                JSONObject().put("day", it.day).put("start", it.start).put("end", it.end)
            }))
            put("unlocks", JSONArray(db.unlocks(fromDay).map { JSONObject().put("day", it.day).put("count", it.count) }))
            put("battery_samples", JSONArray(samples.map {
                JSONObject().put("ts", it.ts).put("level", it.level.toDouble()).put("charging", it.charging)
                    .put("plug", it.plug).put("temp_c", it.tempC.toDouble()).put("voltage_mv", it.voltageMv)
                    .put("current_ua", it.currentUa ?: JSONObject.NULL).put("charge_uah", it.chargeUah ?: JSONObject.NULL)
            }))
            put("app_battery", JSONArray(db.appBattery(fromDay).map {
                JSONObject().put("day", it.day).put("pkg", it.pkg).put("source", it.source)
                    .put("amount", it.amount).put("unit", it.unit)
            }))
        }.toString().toByteArray()

        val now = System.currentTimeMillis()
        val code = try {
            val c = URL(prefs.workerUrl.trimEnd('/') + "/ingest").openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer ${prefs.token}")
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("Content-Encoding", "gzip")
                GZIPOutputStream(c.outputStream).use { it.write(body) }
                c.responseCode
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            prefs.lastSync = now
            prefs.lastSyncOk = false; prefs.lastSyncResult = "no connection, will retry"
            return Outcome.RETRY
        }

        prefs.lastSync = now
        return when {
            code in 200..299 -> {
                prefs.uploadFromDay = today
                samples.lastOrNull()?.let { prefs.lastUploadedSampleTs = it.ts }
                prefs.lastSyncOk = true; prefs.lastSyncResult = ""
                Outcome.OK
            }
            code == 401 || code == 403 -> { prefs.lastSyncOk = false; prefs.lastSyncResult = "the Worker rejected the token ($code)"; Outcome.FAILED }
            code in 400..499 -> { prefs.lastSyncOk = false; prefs.lastSyncResult = "the Worker rejected the upload ($code)"; Outcome.FAILED }
            else -> { prefs.lastSyncOk = false; prefs.lastSyncResult = "server error ($code), will retry"; Outcome.RETRY }
        }
    }
}
