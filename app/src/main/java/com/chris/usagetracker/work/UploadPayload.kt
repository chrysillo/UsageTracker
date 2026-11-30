package com.chris.usagetracker.work

import com.chris.usagetracker.data.AppBattery
import com.chris.usagetracker.data.AppUsage
import com.chris.usagetracker.data.BatterySample
import com.chris.usagetracker.data.ScreenSession
import com.chris.usagetracker.data.Unlocks
import java.time.LocalDate

/**
 * The upload's JSON shape, as plain maps and lists (null stays null). Field names and types
 * must match `Payload` and `validate` in worker/src/index.ts.
 */
object UploadPayload {
    fun body(
        deviceId: String,
        fromDay: LocalDate,
        usage: List<AppUsage>,
        sessions: List<ScreenSession>,
        unlocks: List<Unlocks>,
        samples: List<BatterySample>,
        battery: List<AppBattery>,
    ): Map<String, Any?> = mapOf(
        "device_id" to deviceId,
        "from_day" to fromDay.toString(),
        "app_usage" to usage.map(::appUsage),
        "screen_sessions" to sessions.map(::session),
        "unlocks" to unlocks.map(::unlocks),
        "battery_samples" to samples.map(::sample),
        "app_battery" to battery.map(::appBattery),
    )

    fun appUsage(u: AppUsage) = mapOf(
        "day" to u.day.toString(), "pkg" to u.pkg, "label" to u.label,
        "fg_ms" to u.fgMs, "launches" to u.launches, "last_used" to u.lastUsed,
    )

    fun session(s: ScreenSession) = mapOf("day" to s.day.toString(), "start" to s.start, "end" to s.end)

    fun unlocks(u: Unlocks) = mapOf("day" to u.day.toString(), "count" to u.count)

    fun sample(s: BatterySample): Map<String, Any?> = mapOf(
        "ts" to s.ts, "level" to s.level.toDouble(), "charging" to s.charging, "plug" to s.plug,
        "temp_c" to s.tempC.toDouble(), "voltage_mv" to s.voltageMv,
        "current_ua" to s.currentUa, "charge_uah" to s.chargeUah,
    )

    fun appBattery(b: AppBattery) = mapOf(
        "day" to b.day.toString(), "pkg" to b.consumer.key, "source" to b.source.key,
        "amount" to b.amount, "unit" to b.source.unit,
    )
}
