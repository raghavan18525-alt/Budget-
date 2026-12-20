package com.pocketbudget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class Tx(val id: String, val amt: Double, val debit: Boolean, val merchant: String, val cat: String, val time: Long)

object Store {
    val CATS = listOf("Food", "Travel", "Shopping", "Bills", "Health", "Entertainment", "Other")
    private val DEF = mapOf("Food" to 6000.0, "Travel" to 3000.0, "Shopping" to 4000.0, "Bills" to 8000.0,
        "Health" to 2000.0, "Entertainment" to 1500.0, "Other" to 2000.0)

    private fun prefs(c: Context) = c.getSharedPreferences("pb", Context.MODE_PRIVATE)

    fun monthStart(): Long {
        val k = Calendar.getInstance()
        k.set(Calendar.DAY_OF_MONTH, 1); k.set(Calendar.HOUR_OF_DAY, 0)
        k.set(Calendar.MINUTE, 0); k.set(Calendar.SECOND, 0); k.set(Calendar.MILLISECOND, 0)
        return k.timeInMillis
    }

    fun all(c: Context): MutableList<Tx> {
        val a = JSONArray(prefs(c).getString("tx", "[]"))
        return MutableList(a.length()) {
            val o = a.getJSONObject(it)
            Tx(o.getString("id"), o.getDouble("amt"), o.getBoolean("debit"), o.getString("m"), o.getString("cat"), o.getLong("t"))
        }
    }

    private fun add(c: Context, t: Tx): Boolean {
        val l = all(c)
        if (l.any { it.id == t.id }) return false
        l.add(t)
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("amt", it.amt).put("debit", it.debit).put("m", it.merchant).put("cat", it.cat).put("t", it.time)) }
        prefs(c).edit().putString("tx", a.toString()).apply()
        return true
    }

    fun budget(c: Context, cat: String): Double = prefs(c).getFloat("b_$cat", (DEF[cat] ?: 0.0).toFloat()).toDouble()
    fun setBudget(c: Context, cat: String, v: Double) = prefs(c).edit().putFloat("b_$cat", v.toFloat()).apply()

    fun spent(c: Context): Map<String, Double> {
        val m = CATS.associateWith { 0.0 }.toMutableMap()
        val start = monthStart()
        all(c).filter { it.debit && it.time >= start }.forEach { m[it.cat] = (m[it.cat] ?: 0.0) + it.amt }
        return m
    }

    fun ingest(c: Context, body: String, time: Long, alert: Boolean): Boolean {
        val t = Parser.parse(body, time) ?: return false
        val before = spent(c)[t.cat] ?: 0.0
        if (!add(c, t)) return false
        if (alert && t.debit && time >= monthStart()) Alerts.check(c, t.cat, before, before + t.amt)
        return true
    }
}
