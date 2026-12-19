package com.mansi.missedcall

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters

// तय समय (जैसे 08:00, 17:00) पर फ़ोन को जगाकर फॉलोअप SMS भेजने के लिए अलार्म
object FollowupScheduler {

    fun schedule(ctx: Context) {
        try {
            val app = ctx.applicationContext
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                app, 21, Intent(app, FollowupAlarmReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val t = Followup.nextSlotMillis(app)
            var exact = true
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) exact = false
            try {
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
                }
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
            }
        } catch (e: Exception) {
        }
    }

    // "अभी देखो, समय हो गया हो तो भेजो"
    fun runNow(ctx: Context) {
        try {
            val req = OneTimeWorkRequestBuilder<FollowupWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniqueWork("followup_run", ExistingWorkPolicy.KEEP, req)
        } catch (e: Exception) {
        }
    }
}

class FollowupAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FollowupScheduler.runNow(context)
        FollowupScheduler.schedule(context)
    }
}

// फ़ोन रीस्टार्ट या ऐप अपडेट के बाद अलार्म फिर से लगाता है
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FollowupScheduler.schedule(context)
        FollowupScheduler.runNow(context)
    }
}

class FollowupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        try {
            Followup.runIfDue(applicationContext)
        } catch (e: Exception) {
        }
        FollowupScheduler.schedule(applicationContext)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val ctx = applicationContext
        val channel = "missedcall_followup"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(channel, "Followup SMS", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle("फॉलोअप SMS भेज रहा है…")
            .setOngoing(true)
            .build()
        return ForegroundInfo(1003, n)
    }
}
