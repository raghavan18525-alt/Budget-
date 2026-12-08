package com.pocketbudget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/** Catches every new SMS, even when the app is closed: queues bank messages for the app, raises budget alerts and shows a small "captured" notification. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(i) ?: return
        if (msgs.isEmpty()) return
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        val time = System.currentTimeMillis()
        if (!Parser.looksFinancial(body)) return                       // keep only bank messages
        if (!SmsQueue.add(c, body, time, msgs[0].originatingAddress ?: "")) return
        val t = Parser.parse(body, time)
        if (t != null) {
            Store.ingest(c, body, time, true)                          // budget alerts in the background
            if (MainActivity.live == null) Alerts.captured(c, t)       // app closed: tell the person it was captured
        }
        MainActivity.live?.refresh()                                   // app open: show it right away
    }
}
