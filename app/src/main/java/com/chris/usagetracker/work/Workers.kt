package com.chris.usagetracker.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chris.usagetracker.collect.BatterySampler
import com.chris.usagetracker.collect.UsageCollector
import com.chris.usagetracker.data.Db
import com.chris.usagetracker.data.Prefs
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Every 30 minutes, or later in Doze: a battery reading on top of those from [SampleReceiver], plus
 * a usage rebuild every few hours. No network.
 */
class SampleWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val db = Db.get(ctx)
        val prefs = Prefs(ctx)
        BatterySampler.sample(ctx)?.let(db::insertSample)
        val now = System.currentTimeMillis()
        if (now - prefs.lastCollect > COLLECT_EVERY_MS) {
            UsageCollector(ctx).run(now)
            val keep = prefs.retentionDays.toLong()
            db.prune(LocalDate.now().minusDays(keep), now - TimeUnit.DAYS.toMillis(keep))
        }
        return Result.success()
    }

    companion object {
        const val COLLECT_EVERY_MS = 3 * 60 * 60 * 1000L
    }
}

/** Uploads to the Cloudflare Worker. Scheduled runs only happen while charging and online. */
class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (prefs.workerUrl.isEmpty() || prefs.token.isEmpty()) return Result.success()
        UsageCollector(applicationContext).run()
        return when (Uploader(applicationContext).upload()) {
            Uploader.Outcome.OK -> Result.success()
            Uploader.Outcome.RETRY -> if (runAttemptCount < 5) Result.retry() else Result.failure()
            Uploader.Outcome.FAILED -> Result.failure()
        }
    }
}

object Scheduler {
    private const val SAMPLE = "sample"
    private const val UPLOAD = "upload"
    private const val UPLOAD_NOW = "upload-now"

    fun ensure(ctx: Context) {
        SampleReceiver.schedule(ctx)
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork(
            SAMPLE, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SampleWorker>(30, TimeUnit.MINUTES, 10, TimeUnit.MINUTES).build(),
        )
        wm.enqueueUniquePeriodicWork(
            UPLOAD, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UploadWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiresCharging(true).setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build(),
        )
    }

    /** "Sync now" from Settings: needs a network but not a charger. */
    fun syncNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            UPLOAD_NOW, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }
}
