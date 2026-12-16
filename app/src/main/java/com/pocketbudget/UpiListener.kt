package com.pocketbudget

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Reads the "Payment successful" notifications of PhonePe, Google Pay, Paytm, BHIM and CRED, for payments
 * that never produce a normal bank SMS. Needs Settings > Notification access to be turned on for Pocket Budget.
 */
class UpiListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val n = sbn.notification ?: return
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            val e = n.extras ?: return
            val app = APPS[sbn.packageName]
            val body: String
            val addr: String
            if (app != null) {
                // PhonePe / Google Pay / Paytm ... "Payment successful"
                val text = listOfNotNull(
                    e.getCharSequence(Notification.EXTRA_TITLE),
                    e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT)
                ).joinToString(" ") { it.toString() }
                body = UpiParser.toBody(app, text) ?: return
                addr = "UPI-$app"
            } else if (isSmsApp(sbn.packageName)) {
                // Backup route: a bank message shown by the Messages app (works even if the phone blocks the normal SMS route, or the bank uses RCS)
                val text = smsText(e) ?: return
                if (!Parser.looksFinancial(text)) return
                body = text
                addr = "UPI-SMS"
            } else return
            val time = sbn.postTime
            if (!SmsQueue.add(this, body, time, addr)) return
            val t = Parser.parse(body, time)
            if (t != null) {
                Store.ingest(this, body, time, true)
                if (MainActivity.live == null) Alerts.captured(this, t)
            }
            MainActivity.live?.refresh()
        } catch (e: Exception) { }
    }

    private fun smsText(e: android.os.Bundle): String? {
        val msgs = try { e.getParcelableArray(Notification.EXTRA_MESSAGES) } catch (x: Exception) { null }
        if (msgs != null && msgs.isNotEmpty()) {
            val last = msgs.last()
            if (last is android.os.Bundle) {
                val t = last.getCharSequence("text")
                if (!t.isNullOrEmpty()) return t.toString()
            }
        }
        return (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString()
    }

    private fun isSmsApp(pkg: String): Boolean {
        if (SMS_APPS.contains(pkg)) return true
        val def = try { android.provider.Telephony.Sms.getDefaultSmsPackage(this) } catch (x: Exception) { null }
        return def != null && def == pkg
    }

    companion object {
        val APPS = mapOf(
            "com.phonepe.app" to "PhonePe",
            "com.google.android.apps.nbu.paisa.user" to "Google Pay",
            "net.one97.paytm" to "Paytm",
            "in.org.npci.upiapp" to "BHIM",
            "com.dreamplug.androidapp" to "CRED"
        )
        val SMS_APPS = setOf(
            "com.google.android.apps.messaging", "com.android.mms", "com.android.messaging",
            "com.samsung.android.messaging", "com.oneplus.mms", "com.miui.mms", "com.coloros.mms",
            "com.vivo.message", "com.truecaller", "com.microsoft.android.smsorganizer"
        )
    }
}

/** Turns a payment notification into a normal bank-style line that the app already understands. Failed, pending and promotional ones are skipped. */
object UpiParser {
    private val AMT = Regex("(?:₹|\\brs\\.?|\\binr)\\s*([0-9,]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
    private val FAIL = Regex("fail|declined|unsuccessful|pending|in progress|reversed|requested|request from|reminder|\\bdue\\b|expire", RegexOption.IGNORE_CASE)
    private val PROMO = Regex("cashback|reward|scratch|offer|coupon|\\bwin\\b|earn", RegexOption.IGNORE_CASE)
    private val CREDIT = Regex("received|credited|paid you|sent you|refund", RegexOption.IGNORE_CASE)
    private val DEBIT = Regex("\\bpaid\\b|\\bsent\\b|debited|payment of|payment successful|transferred|money sent", RegexOption.IGNORE_CASE)
    private const val NAME = "([A-Za-z0-9][A-Za-z0-9 .&'@_*-]{1,32}?)"
    private const val TAIL = "(?=\\s+(?:via|using|on|from|successfully|successful|ref|upi|is|has|at|for|with)\\b|[.,!(\\n]|\\s*$)"
    private val TO = Regex("\\bto\\s+$NAME$TAIL", RegexOption.IGNORE_CASE)
    private val FROM = Regex("\\bfrom\\s+$NAME$TAIL", RegexOption.IGNORE_CASE)
    private val WHO_PAID_YOU = Regex("^$NAME\\s+(?:paid|sent)\\s+you", RegexOption.IGNORE_CASE)

    fun toBody(app: String, raw: String): String? {
        val s = raw.replace("\n", " ").replace(Regex("\\s+"), " ").trim()
        val a = AMT.find(s) ?: return null
        val amt = a.groupValues[1]
        if (FAIL.containsMatchIn(s)) return null
        val credit = CREDIT.containsMatchIn(s)
        val debit = DEBIT.containsMatchIn(s)
        if (!credit && !debit) return null
        val hasParty = WHO_PAID_YOU.containsMatchIn(s) || FROM.containsMatchIn(s) || TO.containsMatchIn(s)
        if (PROMO.containsMatchIn(s) && !hasParty) return null
        return if (credit) {
            val who = WHO_PAID_YOU.find(s)?.groupValues?.get(1) ?: FROM.find(s)?.groupValues?.get(1)
            "Rs $amt received ${if (who != null) "from ${who.trim()} " else ""}via UPI ($app). Status: Successful."
        } else {
            val who = TO.find(s)?.groupValues?.get(1)
            "Rs $amt paid ${if (who != null) "to ${who.trim()} " else ""}via UPI ($app). Status: Successful."
        }
    }
}
