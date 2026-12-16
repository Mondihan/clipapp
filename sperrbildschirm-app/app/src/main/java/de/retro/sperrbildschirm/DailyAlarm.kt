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

    /** Gewünschte Uhrzeit für den Tageswechsel, Standard 06:40. */
    fun runTime(ctx: Context): Pair<Int, Int> {
        val t = Prefs.get(ctx, "runTime").trim()
        val m = Regex("^(\\d{1,2})[:.](\\d{2})$").find(t)
        val h = m?.groupValues?.get(1)?.toIntOrNull() ?: 6
        val min = m?.groupValues?.get(2)?.toIntOrNull() ?: 40
        return Pair(h.coerceIn(0, 23), min.coerceIn(0, 59))
    }

    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = LocalDateTime.now()
            val (h, min) = runTime(ctx)
            var next = now.toLocalDate().atTime(h, min)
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

    /** Weckt die App morgens, um das Bild notfalls erneut zu setzen. */
    fun scheduleReapply(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = LocalDateTime.now()
            val (h, min) = runTime(ctx)
            var next = now.toLocalDate().atTime(h, min).plusMinutes(30)
            if (!next.isAfter(now.plusMinutes(1))) next = next.plusDays(1)
            val millis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val intent = Intent(ctx, AlarmReceiver::class.java).putExtra("reapply", true)
            val pi = PendingIntent.getBroadcast(
                ctx, 2, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
        } catch (e: Exception) {
            // ohne Wecker bleibt das Setzen beim Öffnen der App
        }
    }

    /** Setzt das gespeicherte Bild erneut, ohne Server. */
    fun enqueueReapply(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<DailyWorker>()
            .setInputData(Data.Builder().putBoolean("reapply", true).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("reapply-now", ExistingWorkPolicy.REPLACE, req)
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
        if (intent?.getBooleanExtra("reapply", false) == true) {
            DailyAlarm.scheduleReapply(context)
            DailyAlarm.enqueueReapply(context)
        } else {
            DailyAlarm.schedule(context)
            DailyAlarm.enqueueRun(context)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DailyAlarm.schedule(context)
        DailyAlarm.scheduleReapply(context)
        DailyAlarm.enqueueReapply(context)
        DailyAlarm.enqueueRun(context)
    }
}
