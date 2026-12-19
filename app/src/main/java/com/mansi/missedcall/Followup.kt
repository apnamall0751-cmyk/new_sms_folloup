package com.mansi.missedcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TreeSet

// कल के फॉलोअप वाले मरीज़ों को SMS
//
// "राउंड" = तय समयों (जैसे 08:00 और 17:00) में से सबसे ताज़ा बीता हुआ समय।
// एक राउंड में जिस नंबर पर SMS जा चुका है उस पर दोबारा नहीं जाता; नया राउंड शुरू होते ही सब पर फिर जा सकता है।
// "सभी को दोबारा भेजो" इस जाँच को छोड़ देता है।
object Followup {
    const val MODE_SCHEDULED = 0
    const val MODE_PENDING = 1
    const val MODE_ALL = 2

    class Item(
        val ref: String,
        val num: String,
        var name: String,
        val date: String,
        var message: String,
        var marked: Boolean
    )

    // state: 0 = बाकी, 1 = इस राउंड में गया, 2 = आज गया पर इस राउंड में बाकी, 3 = फेल
    class Row(val name: String, val num: String, val state: Int, val countToday: Int, val lastOk: Long)

    class Result(val text: String, val ok: Boolean, val failed: Int)

    private class Ev(val t: Long, val n: String, val nm: String, val ok: Boolean)

    private val lock = Any()
    private const val EV_KEEP_MS = 10L * 24L * 3600L * 1000L
    private const val EV_MAX = 2000

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("followup", Context.MODE_PRIVATE)

    // ---------- सेटिंग ----------
    fun url(ctx: Context): String = sp(ctx).getString("url", "") ?: ""
    fun key(ctx: Context): String = sp(ctx).getString("key", "") ?: ""
    fun localTimes(ctx: Context): String = sp(ctx).getString("times", "08:00, 17:00") ?: "08:00, 17:00"
    fun remoteTimes(ctx: Context): String = sp(ctx).getString("rtimes", "") ?: ""

    fun save(ctx: Context, url: String, key: String, times: String) {
        sp(ctx).edit().putString("url", url.trim()).putString("key", key.trim())
            .putString("times", times.trim()).apply()
    }

    // डैशबोर्ड से समय आए तो वही चलेगा (खाली हो तो ऐप का अपना)
    fun saveRemoteTimes(ctx: Context, times: String) {
        sp(ctx).edit().putString("rtimes", times.trim()).apply()
    }

    fun parseSlots(s: String): List<Int> {
        val out = TreeSet<Int>()
        for (part in s.split(",", ";", " ")) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val bits = p.split(":", ".")
            val h = bits[0].toIntOrNull() ?: continue
            val m = if (bits.size > 1) (bits[1].toIntOrNull() ?: 0) else 0
            if (h in 0..23 && m in 0..59) out.add(h * 60 + m)
        }
        return out.toList()
    }

    fun slots(ctx: Context): List<Int> {
        val r = parseSlots(remoteTimes(ctx))
        if (r.isNotEmpty()) return r
        val l = parseSlots(localTimes(ctx))
        if (l.isNotEmpty()) return l
        return listOf(480, 1020)
    }

    fun fmtSlots(l: List<Int>): String =
        l.joinToString(", ") { String.format(Locale.US, "%02d:%02d", it / 60, it % 60) }

    // ---------- समय के छोटे हिसाब ----------
    fun dayKey(t: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t))

    private fun midnight(t: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun nextSlotMillis(ctx: Context): Long {
        val now = System.currentTimeMillis()
        val base = midnight(now)
        val sl = slots(ctx)
        for (s in sl) {
            val t = base + s * 60000L
            if (t > now + 1000L) return t
        }
        val c = Calendar.getInstance()
        c.timeInMillis = base
        c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis + sl[0] * 60000L
    }

    private fun roundStart(ctx: Context, at: Long): Long {
        val base = midnight(at)
        val nowMin = ((at - base) / 60000L).toInt()
        var best = 0
        for (s in slots(ctx)) {
            if (s <= nowMin) best = s
        }
        return base + best * 60000L
    }

    // ---------- भेजने का रिकॉर्ड ----------
    private fun loadEvents(ctx: Context): MutableList<Ev> {
        val out = ArrayList<Ev>()
        try {
            val arr = JSONArray(sp(ctx).getString("events", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Ev(o.getLong("t"), o.getString("n"), o.optString("nm"), o.optBoolean("ok", false)))
            }
        } catch (e: Exception) {
        }
        return out
    }

    private fun addEvent(ctx: Context, num: String, name: String, ok: Boolean) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val list = loadEvents(ctx)
            list.add(Ev(now, num, name, ok))
            var kept: List<Ev> = list.filter { it.t >= now - EV_KEEP_MS }
            if (kept.size > EV_MAX) kept = kept.takeLast(EV_MAX)
            val arr = JSONArray()
            for (e in kept) {
                val o = JSONObject()
                o.put("t", e.t)
                o.put("n", e.n)
                o.put("nm", e.nm)
                o.put("ok", e.ok)
                arr.put(o)
            }
            sp(ctx).edit().putString("events", arr.toString()).apply()
        }
    }

    // ---------- आज की सूची (फ़ोन में सहेजी हुई) ----------
    private fun loadCache(ctx: Context): MutableList<Item> {
        val out = ArrayList<Item>()
        try {
            val o = JSONObject(sp(ctx).getString("cache", "{}") ?: "{}")
            if (o.optString("day") != dayKey(System.currentTimeMillis())) return out
            val arr = o.optJSONArray("items") ?: return out
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                out.add(
                    Item(
                        x.optString("ref"), x.optString("num"), x.optString("name"),
                        x.optString("date"), x.optString("msg"), x.optBoolean("m", false)
                    )
                )
            }
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveCache(ctx: Context, items: List<Item>) {
        val arr = JSONArray()
        for (it2 in items) {
            val x = JSONObject()
            x.put("ref", it2.ref)
            x.put("num", it2.num)
            x.put("name", it2.name)
            x.put("date", it2.date)
            x.put("msg", it2.message)
            x.put("m", it2.marked)
            arr.put(x)
        }
        val o = JSONObject()
        o.put("day", dayKey(System.currentTimeMillis()))
        o.put("items", arr)
        sp(ctx).edit().putString("cache", o.toString()).apply()
    }

    // ---------- शीट से बातचीत ----------
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(u: String): JSONObject? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 60000
        val body = c.inputStream.bufferedReader().use { it.readText() }
        c.disconnect()
        JSONObject(body)
    } catch (e: Exception) {
        null
    }

    private fun fetchList(ctx: Context): Boolean {
        val base = url(ctx)
        val k = key(ctx)
        if (base.isEmpty() || k.isEmpty()) return false
        // all=1: शीट में "SMS Sent" लग चुके नाम भी लिस्ट में आएँ, ताकि दिन में दोबारा भेज सकें
        val j = get(base + "?action=list&all=1&key=" + enc(k)) ?: return false
        val arr = j.optJSONArray("items") ?: return false
        if (j.has("times")) saveRemoteTimes(ctx, j.optString("times", ""))
        val cc = Prefs(ctx).countryCode
        synchronized(lock) {
            val items = loadCache(ctx)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val num = Replier.normalize(o.optString("phone"), cc) ?: continue
                val ref = o.optString("ref")
                var name = o.optString("name")
                if (name.isBlank()) name = o.optString("patient")
                val msg = o.optString("message")
                val date = o.optString("date")
                val sheetSent = o.optBoolean("sent", false)
                var found: Item? = null
                for (x in items) {
                    val same = if (ref.isNotEmpty()) x.ref == ref else (x.num == num && x.date == date)
                    if (same) {
                        found = x
                        break
                    }
                }
                if (found != null) {
                    found.message = msg
                    if (name.isNotBlank()) found.name = name
                    if (sheetSent) found.marked = true
                } else {
                    items.add(Item(ref, num, name, date, msg, sheetSent))
                }
            }
            saveCache(ctx, items)
        }
        return true
    }

    // शीट वाली स्क्रिप्ट से सिर्फ़ फॉलोअप के समय मँगाता है (हल्का कॉल)
    fun syncTimes(ctx: Context) {
        val app = ctx.applicationContext
        val base = url(app)
        val k = key(app)
        if (base.isEmpty() || k.isEmpty()) return
        val j = get(base + "?action=settings&key=" + enc(k)) ?: return
        if (j.has("times")) saveRemoteTimes(app, j.optString("times", ""))
    }

    @Synchronized
    fun refresh(ctx: Context): Result {
        val app = ctx.applicationContext
        if (url(app).isEmpty() || key(app).isEmpty()) {
            return Result("पहले सेटिंग टैब में फॉलोअप का लिंक और पासवर्ड भरें", false, 0)
        }
        return if (fetchList(app)) Result("सूची ताज़ा हो गई", true, 0)
        else Result("शीट से लिस्ट नहीं मिली (लिंक/पासवर्ड/इंटरनेट देखें)", false, 0)
    }

    @Synchronized
    fun refreshIfStale(ctx: Context) {
        val app = ctx.applicationContext
        val empty = synchronized(lock) { loadCache(app).isEmpty() }
        if (empty && url(app).isNotEmpty() && key(app).isNotEmpty()) fetchList(app)
    }

    // ---------- भेजना ----------
    @Synchronized
    fun run(ctx: Context, mode: Int, at: Long = System.currentTimeMillis()): Result {
        val app = ctx.applicationContext
        if (url(app).isEmpty() || key(app).isEmpty()) {
            return Result("फॉलोअप का लिंक और पासवर्ड भरें (सेटिंग टैब)", false, 0)
        }
        if (!Prefs(app).enabled || !Dashboard.isActive(app)) return Result("ऐप बंद है", false, 0)

        val fetched = fetchList(app)
        val items = synchronized(lock) { loadCache(app) }
        if (!fetched && items.isEmpty()) {
            return Result("शीट से लिस्ट नहीं मिली (लिंक/पासवर्ड/इंटरनेट देखें)", false, 0)
        }
        if (items.isEmpty()) return Result("आज की सूची में कोई फॉलोअप नहीं है", true, 0)

        val rs = roundStart(app, at)
        val done = HashSet<String>()
        val evs = synchronized(lock) { loadEvents(app) }
        for (e in evs) {
            if (e.ok && e.t >= rs) done.add(e.n)
        }

        var sent = 0
        var skipped = 0
        var failed = 0
        val seen = HashSet<String>()
        for (it2 in items) {
            if (it2.message.isBlank()) continue
            if (!seen.add(it2.num)) continue
            if (mode != MODE_ALL && done.contains(it2.num)) {
                skipped++
                continue
            }
            val r = SmsSender.send(app, "+" + it2.num, it2.message)
            // जवाब न आए (-2) तो SMS शायद चला गया, डबल से बचने को गया मानते हैं
            val unsure = !r.first && r.second.contains(":-2")
            val ok = r.first || unsure
            addEvent(app, it2.num, it2.name, ok)
            if (ok) {
                sent++
                if (!it2.marked && it2.ref.isNotEmpty()) {
                    get(url(app) + "?action=sent&key=" + enc(key(app)) + "&ref=" + enc(it2.ref))
                    it2.marked = true
                }
            } else {
                failed++
            }
            Dashboard.log(
                app, "followup", it2.num,
                if (r.first) "sent" else if (unsure) "unconfirmed" else "failed:" + r.second
            )
            try {
                Thread.sleep(1200)
            } catch (e: InterruptedException) {
            }
        }
        synchronized(lock) { saveCache(app, items) }

        var text = "फॉलोअप: " + sent + " SMS गए"
        if (skipped > 0) text += ", " + skipped + " को पहले भेजा जा चुका (छोड़े)"
        if (failed > 0) text += ", " + failed + " फेल"
        text += " (कुल " + seen.size + " नंबर)"
        return Result(text, true, failed)
    }

    // तय समय आ गया हो और इस राउंड का काम बाकी हो तभी चलता है (अलार्म और हर 15 मिनट की जाँच दोनों यही बुलाते हैं)
    fun runIfDue(ctx: Context): Result? {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis() + 5000L
        val base = midnight(now)
        val nowMin = ((now - base) / 60000L).toInt()
        var latest = -1
        for (s in slots(app)) {
            if (s <= nowMin) latest = s
        }
        if (latest < 0) return null
        val rk = dayKey(now) + "_" + latest
        val p = sp(app)
        if (p.getBoolean("done_" + rk, false)) return null
        val r = run(app, MODE_SCHEDULED, now)
        if (r.ok) {
            val tries = p.getInt("try_" + rk, 0) + 1
            val e = p.edit().putInt("try_" + rk, tries)
            if (r.failed == 0 || tries >= 3) e.putBoolean("done_" + rk, true)
            e.apply()
        }
        return r
    }

    // ---------- स्क्रीन के लिए ----------
    fun rows(ctx: Context): List<Row> {
        val app = ctx.applicationContext
        val items = synchronized(lock) { loadCache(app) }
        val evs = synchronized(lock) { loadEvents(app) }
        val now = System.currentTimeMillis()
        val rs = roundStart(app, now)
        val today = midnight(now)
        val seen = HashSet<String>()
        val out = ArrayList<Row>()
        for (it2 in items) {
            if (!seen.add(it2.num)) continue
            var cnt = 0
            var lastOk = 0L
            var lastFail = 0L
            for (e in evs) {
                if (e.n != it2.num || e.t < today) continue
                if (e.ok) {
                    cnt++
                    if (e.t > lastOk) lastOk = e.t
                } else if (e.t > lastFail) {
                    lastFail = e.t
                }
            }
            val state = if (lastOk > 0L && lastOk >= rs) 1
            else if (lastFail > lastOk) 3
            else if (lastOk > 0L) 2
            else 0
            out.add(Row(it2.name, it2.num, state, cnt, lastOk))
        }
        return out
    }
}
