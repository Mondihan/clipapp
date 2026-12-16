package de.retro.sperrbildschirm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val force = inputData.getBoolean("force", false)
        val reroll = inputData.getBoolean("reroll", false)
        if (inputData.getBoolean("reapply", false)) {
            return@withContext try {
                Prefs.put(applicationContext, "status", WallpaperJob.reapply(applicationContext))
                Result.success()
            } catch (e: Exception) {
                Result.failure()
            }
        }
        try {
            val msg = WallpaperJob.run(applicationContext, force, reroll)
            Prefs.put(applicationContext, "status", msg)
            Result.success()
        } catch (e: Exception) {
            Prefs.put(applicationContext, "status", "Fehler: ${e.message ?: e.javaClass.simpleName}")
            if (!force && !reroll && runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
