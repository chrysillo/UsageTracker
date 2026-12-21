package com.chris.usagetracker.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.chris.usagetracker.collect.BatterySampler
import com.chris.usagetracker.data.Db

/**
 * Takes a battery reading every [EVERY_MS] from an alarm that is allowed to fire in Doze, which
 * holds back periodic work for hours while the phone is unplugged and idle. Also runs after a
 * reboot or an app update, since both clear alarms.
 */
class SampleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        schedule(ctx)
        BatterySampler.sample(ctx)?.let(Db.get(ctx)::insertSample)
    }

    companion object {
        private const val EVERY_MS = 30 * 60 * 1000L

        /** Sets the next reading, replacing one already set. */
        fun schedule(ctx: Context) {
            val pi = PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, SampleReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, pi,
            )
        }
    }
}
