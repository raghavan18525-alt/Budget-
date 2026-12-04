package com.pocketbudget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

/** Catches new SMS even when the app is closed: raises budget alerts and queues bank messages for the app. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(i) ?: return
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        val time = System.currentTimeMillis()
        if (Parser.parse(body, time) == null && !Parser.isBalance(body)) return   // keep only bank messages
        val sp = c.getSharedPreferences("pbq", Context.MODE_PRIVATE)
        val q = JSONArray(sp.getString("q", "[]"))
        q.put(JSONObject().put("body", body).put("date", time).put("addr", msgs[0].originatingAddress ?: ""))
        sp.edit().putString("q", q.toString()).apply()
        Store.ingest(c, body, time, true)                      // budget alerts in the background
        MainActivity.live?.refresh()                           // if the app is open, show it right away
    }
}
