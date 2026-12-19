package com.mansi.missedcall

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object SmsSender {

    class SimInfo(val subId: Int, val label: String)

    @Suppress("DEPRECATION", "MissingPermission")
    fun activeSims(ctx: Context): List<SimInfo> {
        return try {
            val sm = ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val list = sm.activeSubscriptionInfoList
            if (list == null) {
                emptyList<SimInfo>()
            } else {
                list.map { SimInfo(it.subscriptionId, "SIM " + (it.simSlotIndex + 1) + " - " + it.displayName) }
            }
        } catch (e: Exception) {
            emptyList<SimInfo>()
        }
    }

    @Suppress("DEPRECATION")
    private fun managerFor(ctx: Context, subId: Int): SmsManager {
        if (subId >= 0) {
            return if (Build.VERSION.SDK_INT >= 31) {
                ctx.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(subId)
            }
        }
        return if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        }
    }

    // 0 = गया, 1 या उससे ऊपर = फ़ोन का एरर कोड, -2 = जवाब नहीं आया, -3 = कोई गड़बड़ी
    private fun sendOnce(ctx: Context, subId: Int, dest: String, msg: String): Int {
        val app = ctx.applicationContext
        val action = "com.mansi.missedcall.SMS_SENT_" + System.nanoTime()
        var receiver: BroadcastReceiver? = null
        try {
            val sm = managerFor(app, subId)
            val parts = sm.divideMessage(msg)
            val latch = CountDownLatch(parts.size)
            val fail = AtomicInteger(0)
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (resultCode != Activity.RESULT_OK) fail.set(resultCode)
                    latch.countDown()
                }
            }
            receiver = r
            ContextCompat.registerReceiver(app, r, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)

            val sentIntents = ArrayList<PendingIntent>()
            for (i in parts.indices) {
                val intent = Intent(action)
                intent.setPackage(app.packageName)
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        app, i, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }
            sm.sendMultipartTextMessage(dest, null, parts, sentIntents, null)
            val done = latch.await(20, TimeUnit.SECONDS)
            if (!done) return -2
            return fail.get()
        } catch (e: Exception) {
            return -3
        } finally {
            try {
                receiver?.let { app.unregisterReceiver(it) }
            } catch (e: Exception) {
            }
        }
    }

    // पहले चुनी हुई सिम, फिर डिफ़ॉल्ट, फिर बाकी सिम। पक्की गड़बड़ी हो तभी अगली सिम आज़माता है।
    fun send(ctx: Context, dest: String, msg: String): Pair<Boolean, String> {
        val p = Prefs(ctx)
        val order = ArrayList<Int>()
        if (p.simId >= 0) order.add(p.simId)
        order.add(-1)
        for (s in activeSims(ctx)) {
            if (!order.contains(s.subId)) order.add(s.subId)
        }
        val errors = ArrayList<String>()
        for (sub in order) {
            val code = sendOnce(ctx, sub, dest, msg)
            if (code == 0) return Pair(true, "sim" + sub)
            errors.add("sim" + sub + ":" + code)
            if (code == -2) break
        }
        return Pair(false, errors.joinToString("|"))
    }
}
