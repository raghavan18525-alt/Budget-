package com.pocketbudget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object Alerts {
    fun check(c: Context, cat: String, before: Double, after: Double) {
        val b = Store.budget(c, cat)
        if (b <= 0) return
        val msg = when {
            before <= b && after > b -> "$cat is over budget by ₹${(after - b).toInt()}"
            before < b * 0.8 && after >= b * 0.8 -> "$cat has used ${(after / b * 100).toInt()}% of its budget"
            else -> null
        } ?: return
        notify(c, msg)
    }

    fun notify(c: Context, msg: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("budget", "Budget alerts", NotificationManager.IMPORTANCE_HIGH))
        val n = Notification.Builder(c, "budget")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Pocket Budget")
            .setContentText(msg)
            .setAutoCancel(true)
            .build()
        nm.notify(msg.hashCode(), n)
    }
}
