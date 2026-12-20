package com.pocketbudget

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bank messages waiting for the app. Filled by SmsReceiver (live) and ScanJob (catch-up),
 * emptied by the app only after it has saved them (ack), so nothing is lost if the app is killed.
 */
object SmsQueue {
    private fun sp(c: Context) = c.getSharedPreferences("pbq", Context.MODE_PRIVATE)
    private const val BUCKET = 1_800_000L   // the same message seen twice within about 30 minutes is one message

    @Synchronized
    fun add(c: Context, body: String, date: Long, addr: String): Boolean {
        val p = sp(c)
        val h = body.hashCode().toString()
        val b = date / BUCKET
        val recent = JSONArray(p.getString("recent", "[]"))
        val have = HashSet<String>()
        for (i in 0 until recent.length()) have.add(recent.getString(i))
        if (have.contains("$h|$b") || have.contains("$h|${b - 1}") || have.contains("$h|${b + 1}")) return false
        recent.put("$h|$b")
        val keep = JSONArray()
        for (i in maxOf(0, recent.length() - 1000) until recent.length()) keep.put(recent.getString(i))
        val q = JSONArray(p.getString("q", "[]"))
        val seq = p.getLong("seq", 0L) + 1
        q.put(JSONObject().put("body", body).put("date", date).put("addr", addr).put("q", seq))
        p.edit().putString("q", q.toString()).putString("recent", keep.toString()).putLong("seq", seq).apply()
        return true
    }

    @Synchronized
    fun items(c: Context): String = sp(c).getString("q", "[]") ?: "[]"

    /** Remove everything up to and including sequence number upTo (the app has saved those). */
    @Synchronized
    fun ack(c: Context, upTo: Long) {
        val p = sp(c)
        val q = JSONArray(p.getString("q", "[]"))
        val left = JSONArray()
        for (i in 0 until q.length()) { val o = q.getJSONObject(i); if (o.optLong("q", 0L) > upTo) left.put(o) }
        p.edit().putString("q", left.toString()).apply()
    }

    /** Looks in the phone's inbox for bank messages the live receiver missed (phone restarted, app was stopped, etc.). */
    fun catchUp(c: Context) {
        if (c.checkSelfPermission(android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val p = sp(c)
        val now = System.currentTimeMillis()
        val since = p.getLong("last", now - 86_400_000L) - 600_000L
        var newest = p.getLong("last", now - 86_400_000L)
        try {
            c.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body", "date", "address"),
                "date>=?", arrayOf(since.toString()), "date ASC")?.use {
                while (it.moveToNext()) {
                    val body = it.getString(0) ?: continue
                    val date = it.getLong(1)
                    if (date > newest) newest = date
                    if (!Parser.looksFinancial(body)) continue
                    if (add(c, body, date, it.getString(2) ?: "")) {
                        val t = Parser.parse(body, date)
                        if (t != null) {
                            Store.ingest(c, body, date, date >= now - 3_600_000L)
                            if (MainActivity.live == null) Alerts.captured(c, t)
                        }
                    }
                }
            }
        } catch (e: Exception) { }
        p.edit().putLong("last", newest).apply()
        MainActivity.live?.refresh()
    }
}
