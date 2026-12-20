package com.pocketbudget

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves a full backup (.json) of all app data. Run twice a day by BackupJob.
 * 1. A dated copy in the app's own files (the last 14 are kept, one week).
 * 2. The backup file the person chose (for example in Google Drive), unless that file already holds newer data from another phone.
 */
object AutoBackup {
    private const val KEEP = 14
    private const val PREFIX = "PocketBudget-auto-"
    const val EVERY_MS = 12 * 60 * 60 * 1000L

    private fun dir(c: Context) = File(c.filesDir, "autobackup").apply { mkdirs() }
    private fun sp(c: Context) = c.getSharedPreferences("pbb", Context.MODE_PRIVATE)

    fun due(c: Context): Boolean = System.currentTimeMillis() - sp(c).getLong("autoLast", 0L) > EVERY_MS - 5 * 60 * 1000L

    @Synchronized
    fun run(c: Context): Boolean {
        val src = File(c.filesDir, "pbstate.json")
        if (!src.exists()) return false
        val data = try {
            val t = src.readText()
            if (!t.startsWith("{")) return false
            JSONObject(t)
        } catch (e: Exception) { return false }
        data.remove("cloud"); data.remove("cq")
        val ts = data.optString("mt", "").ifEmpty { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()) }
        val out = JSONObject().put("app", "pocketbudget").put("v", 1).put("ts", ts).put("data", data).toString()
        val bytes = out.toByteArray(Charsets.UTF_8)

        var ok = false
        try {
            val name = PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".json"
            val tmp = File(dir(c), "$name.tmp")
            tmp.writeBytes(bytes)
            ok = tmp.renameTo(File(dir(c), name))
            dir(c).listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
                ?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        } catch (e: Exception) { }

        val uri = sp(c).getString("uri", null)
        if (uri != null) {
            try {
                val u = Uri.parse(uri)
                val old = try { c.contentResolver.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) } } catch (e: Exception) { null }
                val oldTs = try { if (old.isNullOrEmpty()) "" else JSONObject(old).optString("ts", "") } catch (e: Exception) { "" }
                if (oldTs <= ts) {    // never overwrite a newer backup written by another phone
                    try { c.contentResolver.openOutputStream(u, "wt")?.use { it.write(bytes) } }
                    catch (e: Exception) { c.contentResolver.openOutputStream(u, "w")?.use { it.write(bytes) } }
                }
            } catch (e: Exception) { }
        }
        if (ok) sp(c).edit().putLong("autoLast", System.currentTimeMillis()).apply()
        return ok
    }

    fun list(c: Context): String {
        val a = JSONArray()
        dir(c).listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }?.forEach { a.put(JSONObject().put("name", it.name).put("ms", it.lastModified())) }
        return a.toString()
    }

    fun info(c: Context): String = JSONObject().put("last", sp(c).getLong("autoLast", 0L)).toString()

    fun read(c: Context, name: String): String? {
        if (!name.startsWith(PREFIX) || name.contains("/") || name.contains("..")) return null
        return try { File(dir(c), name).readText() } catch (e: Exception) { null }
    }
}
