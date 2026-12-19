package com.mansi.missedcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// मिस्ड कॉल और उन पर गए रिप्लाई का ऐप के अंदर का रिकॉर्ड (डैशबोर्ड टैब के लिए)
object CallStore {
    // s = SMS, w = WhatsApp
    // 0 = कुछ नहीं हुआ, 1 = गया, 2 = फेल, 3 = ऐप बंद होने से नहीं गया
    class Call(val t: Long, val n: String, var s: Int, var w: Int)

    private val lock = Any()
    private const val KEEP_MS = 15L * 24L * 3600L * 1000L
    private const val MAX_ROWS = 600

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("calls", Context.MODE_PRIVATE)

    private fun load(ctx: Context): MutableList<Call> {
        val out = ArrayList<Call>()
        try {
            val arr = JSONArray(sp(ctx).getString("list", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Call(o.getLong("t"), o.getString("n"), o.optInt("s", 0), o.optInt("w", 0)))
            }
        } catch (e: Exception) {
        }
        return out
    }

    private fun save(ctx: Context, list: List<Call>) {
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject()
            o.put("t", c.t)
            o.put("n", c.n)
            o.put("s", c.s)
            o.put("w", c.w)
            arr.put(o)
        }
        sp(ctx).edit().putString("list", arr.toString()).apply()
    }

    fun all(ctx: Context): List<Call> {
        synchronized(lock) {
            return load(ctx)
        }
    }

    fun addMissed(ctx: Context, num: String) {
        synchronized(lock) {
            val list = load(ctx)
            val now = System.currentTimeMillis()
            list.add(Call(now, num, 0, 0))
            val kept = list.filter { it.t >= now - KEEP_MS }
            save(ctx, if (kept.size > MAX_ROWS) kept.takeLast(MAX_ROWS) else kept)
        }
    }

    // channel: 's' = SMS, 'w' = WhatsApp, 'b' = दोनों (ऐप बंद)
    fun setReply(ctx: Context, num: String, channel: Char, status: Int) {
        synchronized(lock) {
            val list = load(ctx)
            val now = System.currentTimeMillis()
            var i = list.size - 1
            while (i >= 0) {
                val c = list[i]
                if (c.n == num && now - c.t < 30L * 60L * 1000L) {
                    if (channel == 's') {
                        c.s = status
                    } else if (channel == 'w') {
                        c.w = status
                    } else {
                        c.s = status
                        c.w = status
                    }
                    save(ctx, list)
                    return
                }
                i--
            }
        }
    }
}
