package com.luxxcas.tickhub.scheduler

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.luxxcas.tickhub.util.AppLogger
import kotlinx.coroutines.CancellationException

/**
 * WorkManager worker that performs the actual dispatch in the background,
 * surviving receiver lifecycle limits.
 */
class DispatchWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ruleId = inputData.getString(KEY_RULE_ID)
        if (ruleId == null) {
            AppLogger.e("Worker", "no ruleId in input")
            return Result.failure()
        }
        val plannedAt = inputData.getLong(KEY_PLANNED_AT, System.currentTimeMillis())
        val isMakeup = inputData.getBoolean(KEY_IS_MAKEUP, false)
        val advance = inputData.getBoolean(KEY_ADVANCE, true)
        val chainDepth = inputData.getInt(KEY_CHAIN_DEPTH, 0)
        AppLogger.i("Worker", "START rule=${ruleId.take(8)} makeup=$isMakeup attempt=$runAttemptCount")

        val engine = com.luxxcas.tickhub.di.AppServices.get(applicationContext as android.app.Application).dispatchEngine
        val wakeLock = engine.acquireWakeLock("dispatch-$ruleId")
        return try {
            engine.markRunning(ruleId, System.currentTimeMillis()) // inside try: no wake-lock leak if it throws
            val status = engine.execute(ruleId, isMakeup, plannedAt, advance, chainDepth)
            AppLogger.i("Worker", "DONE rule=${ruleId.take(8)} status=$status")
            Result.success()
        } catch (e: CancellationException) {
            // 取消不是业务失败：必须原样抛出，否则 WorkManager 会把它当成功/重试处理。
            throw e
        } catch (e: Exception) {
            AppLogger.e("Worker", "EXCEPTION rule=${ruleId.take(8)}", e)
            // WorkManager 级有限重试：DataStore 瞬时写失败等异常不能再直接
            // Result.success() 把槽位丢掉。重试前不写 FAILED 日志，避免和
            // 业务层去重/重试叠加出重复签到；execute 里的 dispatchingSlots
            // 在 finally 已释放，重跑仍是同一槽、由业务层去重兜底。
            if (runAttemptCount < MAX_WORKER_RETRIES) {
                AppLogger.w("Worker", "retry rule=${ruleId.take(8)} attempt=$runAttemptCount -> ${runAttemptCount + 1}")
                return Result.retry()
            }
            // 用尽 WorkManager 重试后回退到业务层：写 FAILED 日志并挂持久化重试，
            // 让槽位在进程重启后仍可恢复；不再让 WorkManager 继续重投。
            AppLogger.w("Worker", "worker retries exhausted rule=${ruleId.take(8)} -> business retry")
            runCatching { engine.handleException(ruleId, plannedAt, isMakeup, advance, e) }
                .onFailure { AppLogger.e("Worker", "handleException FAILED", it) }
            Result.success()
        } finally {
            // Release the wake lock FIRST — markDone does a DataStore write and
            // can throw on cancellation; the old order leaked the lock for 15min.
            wakeLock?.let { if (it.isHeld) it.release() }
            AppLogger.d("Worker", "wakeLock released rule=${ruleId.take(8)}")
            runCatching { engine.markDone(ruleId) }
                .onFailure { AppLogger.e("Worker", "markDone FAILED", it) }
        }
    }

    companion object {
        const val KEY_RULE_ID = "rule_id"
        const val KEY_PLANNED_AT = "planned_at"
        const val KEY_IS_MAKEUP = "is_makeup"
        const val KEY_ADVANCE = "advance" // false for manual trigger: don't consume the planned slot
        const val KEY_CHAIN_DEPTH = "chain_depth" // catch-up chain depth (per-batch, not historical)
        const val UNIQUE_NAME = "tickhub_dispatch"
        /** runAttemptCount 从 0 起：最多额外重试 3 次，之后回退业务层重试。 */
        private const val MAX_WORKER_RETRIES = 3

        fun enqueue(context: Context, ruleId: String, plannedAt: Long, isMakeup: Boolean, advance: Boolean = true, chainDepth: Int = 0) {
            val data = workDataOf(
                KEY_RULE_ID to ruleId,
                KEY_PLANNED_AT to plannedAt,
                KEY_IS_MAKEUP to isMakeup,
                KEY_ADVANCE to advance,
                KEY_CHAIN_DEPTH to chainDepth
            )
            val request = OneTimeWorkRequestBuilder<DispatchWorker>()
                .setInputData(data)
                // 无网络时不启动 Worker（引擎内仍保留 3 分钟等待与 SKIPPED 重试语义）。
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag("dispatch-$ruleId")
                .addTag("tickhub_dispatch_all") // logout cancels ALL queued dispatch work
                .apply { if (!advance) addTag("manual") }
                .build()
            // Unique name includes plannedAt so a manual trigger (now) never
            // replaces a queued scheduled trigger for a different slot.
            WorkManager.getInstance(context)
                .enqueueUniqueWork("${UNIQUE_NAME}-$ruleId-$plannedAt", ExistingWorkPolicy.KEEP, request)
        }
    }
}
