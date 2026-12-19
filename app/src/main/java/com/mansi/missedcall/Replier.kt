package com.mansi.missedcall

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.CallLog
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// WhatsApp वाला काम इसी से साझा होता है: Replier -> WaAccessibilityService
object WaState {
    @Volatile var pendingNumber: String? = null
    @Volatile var startedAt: Long = 0L
    @Volatile var done: Boolean = false
    @Volatile var relock: Boolean = false
}

object Replier {

    fun normalize(raw: String, cc: String): String? {
        var d = raw.filter { it.isDigit() }
        if (d.isEmpty()) return null
        if (d.startsWith("00")) {
            d = d.substring(2)
        } else if (d.length == 11 && d.startsWith("0")) {
            d = d.substring(1)
        }
        if (d.length == 10) d = cc + d
        if (d.length < 11) return null
        return d
    }

    // कॉल लॉग से आखिरी मिस्ड नंबर (जब सिस्टम ने नंबर नहीं दिया)
    fun lastMissedFromLog(ctx: Context): String? {
        return try {
            Thread.sleep(2500)
            val c = ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                CallLog.Calls.TYPE + " IN (?, ?)",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString(), CallLog.Calls.REJECTED_TYPE.toString()),
                CallLog.Calls.DATE + " DESC"
            )
            var result: String? = null
            if (c != null) {
                if (c.moveToFirst()) {
                    val num = c.getString(0)
                    val date = c.getLong(1)
                    if (System.currentTimeMillis() - date < 3L * 60L * 1000L) result = num
                }
                c.close()
            }
            result
        } catch (e: Exception) {
            null
        }
    }

    // ऐप की स्क्रीन पर और डैशबोर्ड, दोनों में नतीजा दर्ज करता है
    private fun record(ctx: Context, type: String, num: String, result: String) {
        val p = Prefs(ctx)
        val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val line = t + "  " + type + ": " + result
        val old = p.lastResult.split("\n").filter { it.isNotBlank() }
        p.lastResult = (listOf(line) + old).take(6).joinToString("\n")
        // ऐप के डैशबोर्ड टैब के लिए अपना रिकॉर्ड
        try {
            when (type) {
                "missed" -> CallStore.addMissed(ctx, num)
                "sms" -> CallStore.setReply(ctx, num, 's', if (result == "sent") 1 else 2)
                "whatsapp" -> CallStore.setReply(ctx, num, 'w', if (result == "sent") 1 else 2)
                "blocked" -> CallStore.setReply(ctx, num, 'b', 3)
            }
        } catch (e: Exception) {
        }
        Dashboard.log(ctx, type, num, result)
    }

    fun handleMissed(ctx: Context, raw: String) {
        val p = Prefs(ctx)
        val num = normalize(raw, p.countryCode)
        record(ctx, "missed", num ?: (if (raw.isBlank()) "unknown" else raw), "ok")
        if (num == null) return
        if (!p.enabled) return
        if (!Dashboard.isActive(ctx)) {
            record(ctx, "blocked", num, "dashboard-deactive")
            return
        }
        val now = System.currentTimeMillis()
        if (now - p.lastSent(num) < Config.COOLDOWN_MS) return
        p.setLastSent(num, now)
        sendReply(ctx, num)
    }

    fun handleTest(ctx: Context, raw: String) {
        val p = Prefs(ctx)
        val num = normalize(raw, p.countryCode)
        if (num == null) {
            record(ctx, "test", raw, "number-galat")
            return
        }
        if (!Dashboard.isActive(ctx)) {
            record(ctx, "blocked", num, "dashboard-deactive")
            return
        }
        sendReply(ctx, num)
    }

    private fun sendReply(ctx: Context, num: String) {
        val p = Prefs(ctx)
        val msg = p.fullMessage()
        when (p.mode) {
            0 -> doSms(ctx, num, msg)
            1 -> doWa(ctx, num, msg, 45)
            2 -> {
                if (!doWa(ctx, num, msg, 30)) doSms(ctx, num, msg)
            }
            else -> {
                // SMS अलग धागे में तुरंत (लॉक में भी जाता है), साथ-साथ WhatsApp की कोशिश
                val t = Thread { doSms(ctx, num, msg) }
                t.start()
                doWa(ctx, num, msg, 40)
                t.join()
            }
        }
    }

    private fun doSms(ctx: Context, num: String, msg: String) {
        val r = SmsSender.send(ctx, "+" + num, msg)
        record(ctx, "sms", num, if (r.first) "sent" else "failed:" + r.second)
    }

    private fun doWa(ctx: Context, num: String, msg: String, timeoutSec: Int): Boolean {
        val ok = doWhatsApp(ctx, num, msg, timeoutSec)
        record(ctx, "whatsapp", num, if (ok) "sent" else "failed")
        return ok
    }

    fun whatsAppIntent(num: String, msg: String, pkg: String): Intent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + num + "?text=" + Uri.encode(msg)))
        i.setPackage(pkg)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return i
    }

    private fun postFullScreen(ctx: Context, nm: NotificationManager, wake: Intent) {
        val ch = "missedcall_wake"
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(ch, "Screen wake", NotificationManager.IMPORTANCE_HIGH))
        }
        val pi = PendingIntent.getActivity(
            ctx, 7, wake, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, ch)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle("मैसेज भेज रहा है…")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .build()
        nm.notify(1002, n)
    }

    @Suppress("DEPRECATION")
    private fun doWhatsApp(ctx: Context, num: String, msg: String, timeoutSec: Int): Boolean {
        val p = Prefs(ctx)
        var wl: PowerManager.WakeLock? = null
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            WaState.relock = !pm.isInteractive
            wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "missedcall:wa"
            )
            wl.acquire((timeoutSec + 20) * 1000L)

            WaState.done = false
            WaState.startedAt = System.currentTimeMillis()
            WaState.pendingNumber = num

            val wake = Intent(ctx, WakeActivity::class.java)
            wake.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            wake.putExtra("token", WaState.startedAt)
            wake.putExtra("num", num)
            wake.putExtra("msg", msg)
            wake.putExtra("pkg", p.waPkg)

            try {
                postFullScreen(ctx, nm, wake)
            } catch (e: Exception) {
            }
            try {
                ctx.startActivity(wake)
            } catch (e: Exception) {
            }

            val end = System.currentTimeMillis() + timeoutSec * 1000L
            while (System.currentTimeMillis() < end && !WaState.done) {
                Thread.sleep(500)
            }
            return WaState.done
        } catch (e: Exception) {
            return false
        } finally {
            WaState.pendingNumber = null
            try {
                nm.cancel(1002)
            } catch (e: Exception) {
            }
            try {
                if (wl != null && wl.isHeld) wl.release()
            } catch (e: Exception) {
            }
        }
    }
}
