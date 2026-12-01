package com.pocketbudget

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/** Pocket Budget: the budget app (assets/index.html) inside a WebView, plus SMS, notifications, fingerprint and file saving. */
class MainActivity : Activity() {
    private lateinit var web: WebView

    private var fileCb: ValueCallback<Array<Uri>>? = null

    companion object { @Volatile var live: MainActivity? = null }
    fun refresh() { js("typeof syncNative==='function'&&syncNative()") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#F4F4FA"))
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "Android")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, url: String?) { js("typeof syncNative==='function'&&syncNative()") }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(w: WebView?, cb: ValueCallback<Array<Uri>>?, p: FileChooserParams?): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { startActivityForResult(p!!.createIntent(), 77); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        web.loadUrl("file:///android_asset/index.html")
        val p = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        if (rc == 77) { fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data)); fileCb = null }
        else super.onActivityResult(rc, res, data)
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    override fun onResume() { super.onResume(); live = this; refresh() }
    override fun onPause() { super.onPause(); if (live === this) live = null }
    override fun onStop() { super.onStop(); js("typeof lock==='function'&&lock()") }
    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        js("typeof syncNative==='function'&&syncNative()")
    }

    inner class Bridge {
        @JavascriptInterface
        fun hasSms(): Boolean = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

        /** Bank transaction SMS from the inbox since the given time (other messages are never sent to the app). */
        @JavascriptInterface
        fun inboxSms(since: Double): String {
            val out = JSONArray()
            if (!hasSms()) return out.toString()
            try {
                contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body", "date", "address"),
                    "date>=?", arrayOf(since.toLong().toString()), "date ASC")?.use {
                    while (it.moveToNext() && out.length() < 20000) {
                        val body = it.getString(0) ?: continue
                        val date = it.getLong(1)
                        if (Parser.parse(body, date) != null || Parser.isBalance(body)) out.put(JSONObject().put("body", body).put("date", date).put("addr", it.getString(2) ?: ""))
                    }
                }
            } catch (e: Exception) { }
            return out.toString()
        }

        /** Messages that arrived while the app was closed. */
        @JavascriptInterface
        fun pendingSms(): String {
            val sp = getSharedPreferences("pbq", MODE_PRIVATE)
            val v = sp.getString("q", "[]") ?: "[]"
            sp.edit().putString("q", "[]").apply()
            return v
        }

        /** The app tells us the current budgets so alerts also work in the background. */
        @JavascriptInterface
        fun setBudgets(json: String) {
            try {
                val o = JSONObject(json)
                val it = o.keys()
                while (it.hasNext()) { val k = it.next(); Store.setBudget(this@MainActivity, k, o.getDouble(k)) }
            } catch (e: Exception) { }
        }

        /** Opens the phone dialer with the number filled in (the person presses call). */
        @JavascriptInterface
        fun dial(n: String) {
            runOnUiThread {
                try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n.replace(" ", ""))))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun notify(msg: String) { Alerts.notify(this@MainActivity, msg) }

        @JavascriptInterface
        fun saveFile(name: String, b64: String): String {
            return try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, when {
                        name.endsWith(".pdf", true) -> "application/pdf"
                        name.endsWith(".xlsx", true) -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        else -> "application/octet-stream"
                    })
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                runOnUiThread { Toast.makeText(this@MainActivity, "Saved to Downloads: $name", Toast.LENGTH_LONG).show() }
                "ok"
            } catch (e: Exception) { "error" }
        }

        @JavascriptInterface
        fun canBiometric(): Boolean {
            val bm = getSystemService(BiometricManager::class.java) ?: return false
            val r = if (Build.VERSION.SDK_INT >= 30)
                bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.BIOMETRIC_STRONG)
            else @Suppress("DEPRECATION") bm.canAuthenticate()
            return r == BiometricManager.BIOMETRIC_SUCCESS
        }

        @JavascriptInterface
        fun biometric() {
            runOnUiThread {
                try {
                    val prompt = BiometricPrompt.Builder(this@MainActivity)
                        .setTitle("Unlock Pocket Budget")
                        .setSubtitle("Use your fingerprint")
                        .setNegativeButton("Use PIN", mainExecutor) { _, _ -> js("window.onBiometric&&window.onBiometric(false)") }
                        .build()
                    prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            js("window.onBiometric&&window.onBiometric(true)")
                        }
                        override fun onAuthenticationError(code: Int, msg: CharSequence?) {
                            js("window.onBiometric&&window.onBiometric(false)")
                        }
                    })
                } catch (e: Exception) { js("window.onBiometric&&window.onBiometric(false)") }
            }
        }
    }
}
