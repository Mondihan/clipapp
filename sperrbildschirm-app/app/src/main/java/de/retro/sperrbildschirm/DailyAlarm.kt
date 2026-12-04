package de.retro.sperrbildschirm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.time.LocalDateTime
import java.time.ZoneId

/** Weckt die App jede Nacht kurz nach Mitternacht, zusätzlich zur täglichen Hintergrundaufgabe. */
object DailyAlarm {

    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(0, 10)
            if (!next.isAfter(now.plusMinutes(1))) next = next.plusDays(1)
            val millis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val pi = PendingIntent.getBroadcast(
                ctx, 1, Intent(ctx, AlarmReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
        } catch (e: Exception) {
            // ohne Wecker bleibt die Hintergrundaufgabe als Reserve
        }
    }

    /** Startet einen normalen Tageslauf. Ist heute schon gezeichnet, passiert nichts. */
    fun enqueueRun(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<DailyWorker>()
            .setInputData(Data.Builder().putBoolean("force", false).putBoolean("reroll", false).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("daily-now", ExistingWorkPolicy.KEEP, req)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DailyAlarm.schedule(context)
        DailyAlarm.enqueueRun(context)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DailyAlarm.schedule(context)
        DailyAlarm.enqueueRun(context)
    }
}
