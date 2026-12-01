/**
 * 文件作用：后台兜底轮询 helper 事件，保证被系统限制后台时通知延迟但不丢。
 */
package com.dshmobile.app.core.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dshmobile.app.DshApplication
import java.util.concurrent.TimeUnit

class NotificationPollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? DshApplication ?: return Result.failure()
        return runCatching {
            app.container.repository.pollNotificationsOnce()
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}

object PollScheduler {
    private const val PERIODIC = "dsh-notification-poll"
    private const val NOW = "dsh-notification-poll-now"

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val periodic = PeriodicWorkRequestBuilder<NotificationPollWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, periodic)

        val now = OneTimeWorkRequestBuilder<NotificationPollWorker>()
            .setConstraints(constraints)
            .build()
        manager.enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, now)
    }

    fun cancel(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(PERIODIC)
        manager.cancelUniqueWork(NOW)
    }
}
