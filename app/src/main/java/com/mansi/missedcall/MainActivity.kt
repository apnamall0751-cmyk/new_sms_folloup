package com.mansi.missedcall

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private val cTeal = Color.parseColor("#00796B")
    private val cTealDark = Color.parseColor("#004D40")
    private val cTealLight = Color.parseColor("#B2DFDB")
    private val cGreen = Color.parseColor("#2E7D32")
    private val cRed = Color.parseColor("#C62828")
    private val cOrange = Color.parseColor("#EF6C00")
    private val cBlue = Color.parseColor("#1565C0")
    private val cPurple = Color.parseColor("#6A1B9A")
    private val cText = Color.parseColor("#263238")
    private val cGrey = Color.parseColor("#607D8B")

    private lateinit var prefs: Prefs
    private lateinit var tvStatus: TextView
    private lateinit var tvChecks: TextView
    private lateinit var tvLast: TextView
    private lateinit var swEnabled: Switch
    private lateinit var rbAll: RadioButton
    private lateinit var rbFallback: RadioButton
    private lateinit var rbWa: RadioButton
    private lateinit var rbSms: RadioButton
    private lateinit var rbBiz: RadioButton
    private lateinit var rbNormal: RadioButton
    private lateinit var simBox: RadioGroup
    private lateinit var etCc: EditText
    private lateinit var etMsg: EditText
    private lateinit var etLink: EditText
    private lateinit var etTest: EditText
    private lateinit var fUrl: EditText
    private lateinit var fKey: EditText
    private lateinit var fTimes: EditText
    private lateinit var tvTimesNote: TextView

    private lateinit var dashScroll: ScrollView
    private lateinit var settingsScroll: ScrollView
    private lateinit var tabDash: Button
    private lateinit var tabSettings: Button
    private lateinit var subMissed: Button
    private lateinit var subFollow: Button
    private lateinit var fToday: Button
    private lateinit var fYest: Button
    private lateinit var fWeek: Button
    private lateinit var missedPane: LinearLayout
    private lateinit var followPane: LinearLayout
    private lateinit var missedSummary: TextView
    private lateinit var followSummary: TextView
    private lateinit var missedList: LinearLayout
    private lateinit var followList: LinearLayout

    private val simIds = ArrayList<Int>()
    private var building = true
    private var tab = 0
    private var subTab = 0
    private var mFilter = 0
    private var busy = false
    private var lastMissedSig = ""
    private var lastFollowSig = ""
    private val handler = Handler(Looper.getMainLooper())

    private val refresher = object : Runnable {
        override fun run() {
            val r = prefs.lastResult
            tvLast.text = "आखिरी नतीजे (नए ऊपर):\n" + (if (r.isBlank()) "अभी कोई नहीं" else r)
            refreshDash(false)
            handler.postDelayed(this, 3000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        building = true
        prefs = Prefs(this)
        window.statusBarColor = cTeal

        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.setBackgroundColor(Color.parseColor("#F1F5F4"))

        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.setBackgroundColor(cTeal)
        header.setPadding(dp(16), dp(14), dp(16), dp(12))
        header.addView(tv("मिस्ड कॉल ऑटो-रिप्लाई", 20, Color.WHITE, true))
        tvStatus = tv("डैशबोर्ड की स्थिति जाँच रहा हूँ…", 12, cTealLight, false)
        header.addView(tvStatus)
        outer.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabs.setPadding(dp(8), dp(4), dp(8), 0)
        tabDash = tabButton("📊 डैशबोर्ड") { selectTab(0) }
        tabSettings = tabButton("⚙️ सेटिंग") { selectTab(1) }
        tabs.addView(tabDash, weightLp())
        tabs.addView(tabSettings, weightLp())
        outer.addView(tabs, LinearLayout.LayoutParams(MATCH, WRAP))

        val frame = FrameLayout(this)
        outer.addView(frame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        dashScroll = ScrollView(this)
        dashScroll.addView(buildDash())
        frame.addView(dashScroll, FrameLayout.LayoutParams(MATCH, MATCH))

        settingsScroll = ScrollView(this)
        settingsScroll.addView(buildSettings())
        frame.addView(settingsScroll, FrameLayout.LayoutParams(MATCH, MATCH))

        setContentView(outer)

        scheduleHeartbeat()
        selectTab(0)
        selectSub(0)
        building = false
    }

    override fun onResume() {
        super.onResume()
        building = true
        buildSims()
        building = false
        refreshChecks()
        refreshStatus()
        FollowupScheduler.schedule(this)
        FollowupScheduler.runNow(this)
        refreshDash(true)
        handler.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresher)
        saveSettings()
    }

    // =====================  डैशबोर्ड टैब  =====================

    private fun buildDash(): LinearLayout {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(10), dp(12), dp(40))

        val sub = LinearLayout(this)
        sub.orientation = LinearLayout.HORIZONTAL
        subMissed = tabButton("📞 मिस्ड कॉल") { selectSub(0) }
        subFollow = tabButton("💬 फॉलोअप SMS") { selectSub(1) }
        sub.addView(subMissed, weightLp())
        sub.addView(subFollow, weightLp())
        root.addView(sub)

        // ---- मिस्ड कॉल वाला हिस्सा ----
        missedPane = LinearLayout(this)
        missedPane.orientation = LinearLayout.VERTICAL

        val fr = LinearLayout(this)
        fr.orientation = LinearLayout.HORIZONTAL
        fToday = tabButton("आज") { mFilter = 0; styleFilters(); renderMissed(true) }
        fYest = tabButton("कल") { mFilter = 1; styleFilters(); renderMissed(true) }
        fWeek = tabButton("7 दिन") { mFilter = 2; styleFilters(); renderMissed(true) }
        fr.addView(fToday, weightLp())
        fr.addView(fYest, weightLp())
        fr.addView(fWeek, weightLp())
        missedPane.addView(fr)

        val mc = card(Color.parseColor("#E0F2F1"), cTealLight)
        missedSummary = tv("", 15, cTealDark, true)
        mc.addView(missedSummary)
        missedPane.addView(mc)
        missedList = LinearLayout(this)
        missedList.orientation = LinearLayout.VERTICAL
        missedPane.addView(missedList)
        root.addView(missedPane)

        // ---- फॉलोअप वाला हिस्सा ----
        followPane = LinearLayout(this)
        followPane.orientation = LinearLayout.VERTICAL

        val fc = card(Color.parseColor("#FFF8E1"), Color.parseColor("#FFE082"))
        followSummary = tv("", 14, Color.parseColor("#5D4037"), true)
        fc.addView(followSummary)
        followPane.addView(fc)

        followPane.addView(coloredButton("📤 बचे हुए सभी फॉलोअप अभी भेजें", cGreen) { runFollow(Followup.MODE_PENDING) })
        followPane.addView(coloredButton("🔁 सभी नंबरों पर दोबारा भेजें", cOrange) { confirmResend() })
        followPane.addView(coloredButton("🔄 सूची ताज़ा करें", cBlue) { refreshList() })
        followPane.addView(
            tv(
                "हरा = इस बार SMS गया   |   नारंगी = आज गया पर इस बार बाकी\nलाल = फेल   |   स्लेटी = अभी बाकी",
                12, cGrey, false
            )
        )
        followList = LinearLayout(this)
        followList.orientation = LinearLayout.VERTICAL
        followPane.addView(followList)
        root.addView(followPane)

        styleFilters()
        return root
    }

    private fun selectTab(i: Int) {
        tab = i
        dashScroll.visibility = if (i == 0) View.VISIBLE else View.GONE
        settingsScroll.visibility = if (i == 1) View.VISIBLE else View.GONE
        styleTab(tabDash, i == 0)
        styleTab(tabSettings, i == 1)
        if (i == 0) refreshDash(true)
    }

    private fun selectSub(i: Int) {
        subTab = i
        missedPane.visibility = if (i == 0) View.VISIBLE else View.GONE
        followPane.visibility = if (i == 1) View.VISIBLE else View.GONE
        styleTab(subMissed, i == 0)
        styleTab(subFollow, i == 1)
        refreshDash(true)
        if (i == 1) {
            Thread {
                try {
                    Followup.refreshIfStale(applicationContext)
                } catch (e: Exception) {
                }
                runOnUiThread { refreshDash(true) }
            }.start()
        }
    }

    private fun styleFilters() {
        styleTab(fToday, mFilter == 0)
        styleTab(fYest, mFilter == 1)
        styleTab(fWeek, mFilter == 2)
    }

    private fun styleTab(b: Button, selected: Boolean) {
        b.background = roundBg(if (selected) cTeal else cTealLight, 10, 0)
        b.setTextColor(if (selected) Color.WHITE else cTealDark)
    }

    private fun refreshDash(force: Boolean) {
        if (tab != 0) return
        if (subTab == 0) renderMissed(force) else renderFollow(force)
    }

    private fun dayStart(daysAgo: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_MONTH, -daysAgo)
        return c.timeInMillis
    }

    private fun renderMissed(force: Boolean) {
        val start = dayStart(if (mFilter == 2) 6 else mFilter)
        val end = if (mFilter == 1) dayStart(0) else Long.MAX_VALUE
        val list = CallStore.all(this).filter { it.t >= start && it.t < end }.sortedByDescending { it.t }
        val total = list.size
        val replied = list.count { it.s == 1 || it.w == 1 }
        val summary = "📞 कुल मिस्ड कॉल: " + total + "\n✔ रिप्लाई गया: " + replied +
            "      ✘ नहीं गया: " + (total - replied)
        val sig = mFilter.toString() + summary + list.joinToString("|") { it.t.toString() + it.s + it.w }
        if (!force && sig == lastMissedSig) return
        lastMissedSig = sig

        missedSummary.text = summary
        missedList.removeAllViews()
        if (list.isEmpty()) {
            missedList.addView(tv("इस अवधि में कोई मिस्ड कॉल नहीं आया", 14, cGrey, false))
            return
        }
        val fmtDay = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())
        val fmtTime = SimpleDateFormat("HH:mm", Locale.getDefault())
        var lastDay = ""
        for (c in list.take(200)) {
            val d = fmtDay.format(Date(c.t))
            if (mFilter == 2 && d != lastDay) {
                missedList.addView(tv(d, 13, cPurple, true))
                lastDay = d
            }
            val parts = ArrayList<String>()
            if (c.s == 1) parts.add("SMS ✔")
            if (c.s == 2) parts.add("SMS ✘ फेल")
            if (c.w == 1) parts.add("WhatsApp ✔")
            if (c.w == 2) parts.add("WhatsApp ✘ फेल")
            val ok = c.s == 1 || c.w == 1
            val blocked = c.s == 3 || c.w == 3
            val status: String
            val bg: Int
            val line: Int
            val fg: Int
            if (ok) {
                status = parts.joinToString("   ")
                bg = Color.parseColor("#E8F5E9"); line = Color.parseColor("#A5D6A7"); fg = cGreen
            } else if (blocked) {
                status = "ऐप बंद था, रिप्लाई नहीं गया"
                bg = Color.parseColor("#FFF3E0"); line = Color.parseColor("#FFCC80"); fg = cOrange
            } else if (parts.isNotEmpty()) {
                status = parts.joinToString("   ")
                bg = Color.parseColor("#FFEBEE"); line = Color.parseColor("#EF9A9A"); fg = cRed
            } else {
                status = "रिप्लाई नहीं गया"
                bg = Color.parseColor("#F5F5F5"); line = Color.parseColor("#E0E0E0"); fg = cGrey
            }
            val row = card(bg, line)
            row.addView(tv(c.n + "     🕒 " + fmtTime.format(Date(c.t)), 15, cText, true))
            row.addView(tv(status, 13, fg, true))
            missedList.addView(row)
        }
    }

    private fun renderFollow(force: Boolean) {
        val rows = Followup.rows(this)
        val sentRound = rows.count { it.state == 1 }
        val failed = rows.count { it.state == 3 }
        val pending = rows.size - sentRound - failed
        val summary = "👥 आज की सूची: " + rows.size + " नंबर\n✔ इस बार SMS गया: " + sentRound +
            "     ⏳ बाकी: " + pending + "     ✘ फेल: " + failed +
            "\n🕗 ऑटो-भेजने का समय: " + Followup.fmtSlots(Followup.slots(this))
        val sig = summary + rows.joinToString("|") { it.num + it.state + it.countToday + it.lastOk }
        if (!force && sig == lastFollowSig) return
        lastFollowSig = sig

        followSummary.text = summary
        followList.removeAllViews()
        if (rows.isEmpty()) {
            followList.addView(
                tv(
                    "आज की सूची अभी फ़ोन में नहीं है। \"सूची ताज़ा करें\" दबाइए।\n(फॉलोअप का लिंक और पासवर्ड सेटिंग टैब में भरे होने चाहिए)",
                    13, cGrey, false
                )
            )
            return
        }
        val fmtTime = SimpleDateFormat("HH:mm", Locale.getDefault())
        for (r in rows) {
            val bg: Int
            val line: Int
            val fg: Int
            val status: String
            when (r.state) {
                1 -> {
                    bg = Color.parseColor("#E8F5E9"); line = Color.parseColor("#A5D6A7"); fg = cGreen
                    status = "✔ SMS गया " + fmtTime.format(Date(r.lastOk)) +
                        (if (r.countToday > 1) "   (आज " + r.countToday + " बार)" else "")
                }
                2 -> {
                    bg = Color.parseColor("#FFF3E0"); line = Color.parseColor("#FFCC80"); fg = cOrange
                    status = "◐ आज " + r.countToday + " बार गया (आखिरी " + fmtTime.format(Date(r.lastOk)) +
                        "), इस बार बाकी"
                }
                3 -> {
                    bg = Color.parseColor("#FFEBEE"); line = Color.parseColor("#EF9A9A"); fg = cRed
                    status = "✘ SMS नहीं गया — दोबारा भेजकर देखें"
                }
                else -> {
                    bg = Color.parseColor("#F5F5F5"); line = Color.parseColor("#E0E0E0"); fg = cGrey
                    status = "… अभी बाकी"
                }
            }
            val rowCard = card(bg, line)
            val title = if (r.name.isBlank()) r.num else r.name + "  (" + r.num + ")"
            rowCard.addView(tv(title, 15, cText, true))
            rowCard.addView(tv(status, 13, fg, true))
            followList.addView(rowCard)
        }
    }

    private fun runFollow(mode: Int) {
        if (busy) {
            toast("पहले का काम चल रहा है, थोड़ा रुकिए")
            return
        }
        busy = true
        toast("भेजना शुरू हुआ…")
        Thread {
            val res = try {
                Followup.run(applicationContext, mode)
            } catch (e: Exception) {
                Followup.Result("गड़बड़ी: " + e.message, false, 0)
            }
            runOnUiThread {
                busy = false
                toast(res.text)
                refreshDash(true)
            }
        }.start()
    }

    private fun confirmResend() {
        val rows = Followup.rows(this)
        if (rows.isEmpty()) {
            toast("सूची खाली है, पहले \"सूची ताज़ा करें\" दबाइए")
            return
        }
        val done = rows.count { it.state == 1 }
        AlertDialog.Builder(this)
            .setTitle("सभी को दोबारा भेजें?")
            .setMessage(
                "सूची में " + rows.size + " नंबर हैं। इनमें से " + done +
                    " को इस बार SMS जा चुका है। फिर भी सभी को दोबारा भेजना है?"
            )
            .setPositiveButton("हाँ, भेजो") { _, _ -> runFollow(Followup.MODE_ALL) }
            .setNegativeButton("नहीं", null)
            .show()
    }

    private fun refreshList() {
        if (busy) {
            toast("पहले का काम चल रहा है, थोड़ा रुकिए")
            return
        }
        busy = true
        Thread {
            val res = try {
                Followup.refresh(applicationContext)
            } catch (e: Exception) {
                Followup.Result("गड़बड़ी: " + e.message, false, 0)
            }
            runOnUiThread {
                busy = false
                toast(res.text)
                refreshDash(true)
            }
        }.start()
    }

    // =====================  सेटिंग टैब  =====================

    private fun buildSettings(): LinearLayout {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(8), dp(16), dp(40))

        tvLast = tv("", 13, cText, false)
        root.addView(tvLast)

        root.addView(section("पहली बार के चार काम"))
        tvChecks = tv("", 14, cText, false)
        root.addView(tvChecks)
        root.addView(coloredButton("1. अनुमतियाँ दें (कॉल, कॉल लॉग, SMS)", cBlue) { askPermissions() })
        root.addView(coloredButton("2. Accessibility चालू करें", cBlue) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(coloredButton("3. Display over other apps की अनुमति", cBlue) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        })
        root.addView(coloredButton("4. बैटरी की पाबंदी हटाएँ", cBlue) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + packageName)))
        })

        root.addView(section("सेटिंग (अपने-आप सेव होती हैं)"))
        swEnabled = Switch(this)
        swEnabled.text = "ऑटो-रिप्लाई चालू"
        swEnabled.isChecked = prefs.enabled
        root.addView(swEnabled)

        root.addView(label("मैसेज कैसे भेजें"))
        val rgMode = RadioGroup(this)
        rbAll = RadioButton(this)
        rbAll.text = "दोनों: SMS और WhatsApp (सबसे सही)"
        rbFallback = RadioButton(this)
        rbFallback.text = "पहले WhatsApp, न जाए तो SMS"
        rbWa = RadioButton(this)
        rbWa.text = "सिर्फ़ WhatsApp"
        rbSms = RadioButton(this)
        rbSms.text = "सिर्फ़ SMS"
        rgMode.addView(rbAll)
        rgMode.addView(rbFallback)
        rgMode.addView(rbWa)
        rgMode.addView(rbSms)
        root.addView(rgMode)
        when (prefs.mode) {
            0 -> rbSms.isChecked = true
            1 -> rbWa.isChecked = true
            2 -> rbFallback.isChecked = true
            else -> rbAll.isChecked = true
        }

        root.addView(label("SMS किस सिम से जाए"))
        simBox = RadioGroup(this)
        root.addView(simBox)

        root.addView(label("कौन-सा WhatsApp"))
        val rgWa = RadioGroup(this)
        rbBiz = RadioButton(this)
        rbBiz.text = "WhatsApp Business"
        rbNormal = RadioButton(this)
        rbNormal.text = "WhatsApp (साधारण)"
        rgWa.addView(rbBiz)
        rgWa.addView(rbNormal)
        root.addView(rgWa)
        if (prefs.waPkg == Config.PKG_NORMAL) rbNormal.isChecked = true else rbBiz.isChecked = true

        root.addView(label("देश का कोड (भारत के लिए 91)"))
        etCc = EditText(this)
        etCc.inputType = InputType.TYPE_CLASS_NUMBER
        etCc.setText(prefs.countryCode)
        root.addView(etCc)

        root.addView(label("मैसेज"))
        etMsg = EditText(this)
        etMsg.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        etMsg.minLines = 3
        etMsg.setText(prefs.message)
        root.addView(etMsg)

        root.addView(label("अपॉइंटमेंट का लिंक (मैसेज के नीचे जुड़ जाएगा)"))
        etLink = EditText(this)
        etLink.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        etLink.setText(prefs.link)
        root.addView(etLink)

        root.addView(coloredButton("सेटिंग सेव करें", cTeal) {
            saveSettings()
            toast("सेव हो गया")
        })

        root.addView(section("टेस्ट"))
        root.addView(label("किसी दूसरे फ़ोन का नंबर डालें (10 अंक)"))
        etTest = EditText(this)
        etTest.inputType = InputType.TYPE_CLASS_PHONE
        root.addView(etTest)
        root.addView(coloredButton("टेस्ट मैसेज भेजें", cPurple) {
            saveSettings()
            val n = etTest.text.toString().trim()
            if (n.isEmpty()) {
                toast("पहले नंबर डालें")
            } else {
                val req = OneTimeWorkRequestBuilder<ReplyWorker>()
                    .setInputData(workDataOf("number" to n, "test" to true))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                WorkManager.getInstance(this).enqueue(req)
                toast("टेस्ट शुरू हुआ। नतीजे ऊपर \"आखिरी नतीजे\" में दिखेंगे")
            }
        })

        root.addView(section("फॉलोअप रिमाइंडर SMS"))
        root.addView(label("फॉलोअप स्क्रिप्ट का /exec लिंक"))
        fUrl = EditText(this)
        fUrl.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        fUrl.setText(Followup.url(this))
        root.addView(fUrl)
        root.addView(label("पासवर्ड (स्क्रिप्ट वाला)"))
        fKey = EditText(this)
        fKey.inputType = InputType.TYPE_CLASS_TEXT
        fKey.setText(Followup.key(this))
        root.addView(fKey)
        root.addView(label("किन-किन समयों पर अपने-आप भेजें (जितने चाहें, कोई भी समय)"))
        fTimes = EditText(this)
        fTimes.inputType = InputType.TYPE_CLASS_TEXT
        fTimes.setText(Followup.localTimes(this))
        root.addView(fTimes)
        tvTimesNote = tv("", 12, cGrey, false)
        root.addView(tvTimesNote)
        root.addView(coloredButton("फॉलोअप सेटिंग सेव करें", cTeal) {
            Followup.save(this, fUrl.text.toString(), fKey.text.toString(), fTimes.text.toString())
            FollowupScheduler.schedule(this)
            refreshTimesNote()
            lastFollowSig = ""
            toast("सेव हो गया। समय: " + Followup.fmtSlots(Followup.slots(this)))
        })
        refreshTimesNote()

        // बदलते ही अपने-आप सेव
        swEnabled.setOnCheckedChangeListener { _, _ -> if (!building) saveSettings() }
        rgMode.setOnCheckedChangeListener { _, _ -> if (!building) saveSettings() }
        rgWa.setOnCheckedChangeListener { _, _ -> if (!building) saveSettings() }
        simBox.setOnCheckedChangeListener { _, _ -> if (!building) saveSettings() }

        return root
    }

    private fun refreshTimesNote() {
        val remote = Followup.remoteTimes(this)
        tvTimesNote.text = if (remote.isNotBlank()) {
            "अभी डैशबोर्ड से तय समय चल रहा है: " + Followup.fmtSlots(Followup.parseSlots(remote))
        } else {
            "उदाहरण: 08:00, 13:00, 17:00 (अभी चल रहा: " + Followup.fmtSlots(Followup.slots(this)) + ")"
        }
    }

    private fun buildSims() {
        simBox.removeAllViews()
        simIds.clear()
        addSim("फ़ोन की डिफ़ॉल्ट सिम", -1)
        for (s in SmsSender.activeSims(this)) addSim(s.label, s.subId)
        val idx = simIds.indexOf(prefs.simId)
        (simBox.getChildAt(if (idx >= 0) idx else 0) as RadioButton).isChecked = true
    }

    private fun addSim(text: String, id: Int) {
        val rb = RadioButton(this)
        rb.text = text
        simBox.addView(rb)
        simIds.add(id)
    }

    private fun saveSettings() {
        prefs.enabled = swEnabled.isChecked
        prefs.mode = if (rbSms.isChecked) 0 else if (rbWa.isChecked) 1 else if (rbFallback.isChecked) 2 else 3
        prefs.waPkg = if (rbNormal.isChecked) Config.PKG_NORMAL else Config.PKG_BUSINESS
        val cc = etCc.text.toString().filter { it.isDigit() }
        prefs.countryCode = if (cc.isEmpty()) "91" else cc
        prefs.message = etMsg.text.toString().trim()
        prefs.link = etLink.text.toString().trim()
        val checked = simBox.findViewById<RadioButton>(simBox.checkedRadioButtonId)
        if (checked != null) {
            val idx = simBox.indexOfChild(checked)
            if (idx >= 0 && idx < simIds.size) prefs.simId = simIds[idx]
        }
    }

    private fun scheduleHeartbeat() {
        val req = PeriodicWorkRequestBuilder<HeartbeatWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("heartbeat", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    private fun askPermissions() {
        val list = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= 33) list.add("android.permission.POST_NOTIFICATIONS")
        requestPermissions(list.toTypedArray(), 11)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshChecks()
        building = true
        buildSims()
        building = false
    }

    private fun hasPerm(p: String): Boolean = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun accessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(packageName + "/")
    }

    private fun batteryOk(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun mark(ok: Boolean, text: String): String = (if (ok) "✔ " else "✘ ") + text

    private fun refreshChecks() {
        val phone = hasPerm(Manifest.permission.READ_PHONE_STATE) && hasPerm(Manifest.permission.READ_CALL_LOG)
        val sms = hasPerm(Manifest.permission.SEND_SMS)
        tvChecks.text = listOf(
            mark(phone, "कॉल और कॉल लॉग की अनुमति"),
            mark(sms, "SMS की अनुमति"),
            mark(accessibilityOn(), "Accessibility चालू"),
            mark(Settings.canDrawOverlays(this), "Display over other apps"),
            mark(batteryOk(), "बैटरी की पाबंदी हटी")
        ).joinToString("\n")
    }

    private fun refreshStatus() {
        Thread {
            val r = Dashboard.refreshStatus(this)
            val s = when (r) {
                true -> "डैशबोर्ड: चालू ✔"
                false -> "डैशबोर्ड: बंद ✘ (मालिक ने Deactive किया है या तारीख निकल गई)"
                null -> "डैशबोर्ड से कनेक्ट नहीं हो पाया (इंटरनेट देखें)"
            }
            val txt = "Device ID: " + Dashboard.deviceId(this) + "\n" + s
            runOnUiThread {
                tvStatus.text = txt
                refreshTimesNote()
            }
        }.start()
    }

    // =====================  छोटे औज़ार  =====================

    private fun toast(t: String) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundBg(color: Int, radiusDp: Int, stroke: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) g.setStroke(dp(1), stroke)
        return g
    }

    private fun weightLp(): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
        lp.setMargins(dp(3), dp(4), dp(3), dp(4))
        return lp
    }

    private fun tv(text: String, size: Int, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size.toFloat()
        t.setTextColor(color)
        if (bold) t.setTypeface(null, Typeface.BOLD)
        t.setPadding(0, dp(3), 0, dp(3))
        return t
    }

    private fun label(text: String): TextView {
        val t = tv(text, 14, cText, true)
        t.setPadding(0, dp(12), 0, dp(4))
        return t
    }

    private fun section(text: String): TextView {
        val t = tv(text, 17, cTealDark, true)
        t.setPadding(0, dp(20), 0, dp(6))
        return t
    }

    private fun card(bg: Int, stroke: Int): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(12), dp(8), dp(12), dp(8))
        c.background = roundBg(bg, 12, stroke)
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.setMargins(0, dp(5), 0, dp(5))
        c.layoutParams = lp
        return c
    }

    private fun tabButton(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.textSize = 14f
        b.setTypeface(null, Typeface.BOLD)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun coloredButton(text: String, color: Int, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.textSize = 15f
        b.setTextColor(Color.WHITE)
        b.background = roundBg(color, 10, 0)
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.setMargins(0, dp(6), 0, dp(2))
        b.layoutParams = lp
        return b
    }
}
