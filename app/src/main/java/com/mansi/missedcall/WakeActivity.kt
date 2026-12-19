package com.mansi.missedcall

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

// लॉक या बंद स्क्रीन पर स्क्रीन जगाकर WhatsApp खोलने वाली पारदर्शी स्क्रीन
class WakeActivity : Activity() {

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val token = intent.getLongExtra("token", 0L)
        if (token == handled) {
            finish()
            return
        }
        handled = token

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                km.requestDismissKeyguard(this, null)
            } catch (e: Exception) {
            }
        }

        val num = intent.getStringExtra("num") ?: ""
        val msg = intent.getStringExtra("msg") ?: ""
        val pkg = intent.getStringExtra("pkg") ?: Config.PKG_BUSINESS

        Handler(Looper.getMainLooper()).postDelayed({
            try {
                startActivity(Replier.whatsAppIntent(num, msg, pkg))
            } catch (e: Exception) {
            }
            finish()
        }, 1200L)
    }

    companion object {
        @Volatile var handled: Long = 0L
    }
}
