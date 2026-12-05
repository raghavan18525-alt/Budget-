package com.pocketbudget

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject

/** Pocket Budget: the budget app (assets/index.html) inside a WebView, plus SMS, notifications, fingerprint and file saving. */
class MainActivity : Activity() {
    private lateinit var web: WebView

    private var fileCb: ValueCallback<Array<Uri>>? = null
    private val prefs by lazy { getSharedPreferences("pbb", MODE_PRIVATE) }
    private fun backupUri(): Uri? = prefs.getString("uri", null)?.let { Uri.parse(it) }
    private fun readBackup(u: Uri): String? = try { contentResolver.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) } } catch (e: Exception) { null }
    private var pageReady = false
    private var shareText: String? = null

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
            override fun onPageFinished(v: WebView?, url: String?) {
                pageReady = true
                js("typeof syncNative==='function'&&syncNative()")
                shareText?.let { deliverShare(it); shareText = null }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(w: WebView?, cb: ValueCallback<Array<Uri>>?, p: FileChooserParams?): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { startActivityForResult(p!!.createIntent(), 77); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        web.loadUrl("file:///android_asset/index.html")
        handleShare(intent)
        val p = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        when (rc) {
            77 -> { fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data)); fileCb = null }
            78, 79 -> {
                val uri = data?.data
                if (res == RESULT_OK && uri != null) {
                    try {
                        val fl = ((data?.flags ?: 0) and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                        contentResolver.takePersistableUriPermission(uri, fl)
                    } catch (e: Exception) { }
                    prefs.edit().putString("uri", uri.toString()).apply()
                    if (rc == 78) js("window.onBackupChosen&&window.onBackupChosen(true)")
                    else Thread { js("window.onBackupData&&window.onBackupData(${JSONObject.quote(readBackup(uri) ?: "")})") }.start()
                } else js(if (rc == 78) "window.onBackupChosen&&window.onBackupChosen(false)" else "window.onBackupData&&window.onBackupData(null)")
            }
            else -> super.onActivityResult(rc, res, data)
        }
    }

    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); setIntent(i); handleShare(i) }

    private fun deliverShare(t: String) = js("window.sharedText&&window.sharedText(${JSONObject.quote(t)})")

    /** A screenshot shared to the app: read its text on the phone, then open the chat with what was found. */
    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND || i.type?.startsWith("image/") != true) return
        val uri: Uri = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) ?: return
        Thread {
            val bmp = try { contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
            if (bmp == null) post("") else recognize(bmp) { post(it ?: "") }
        }.start()
    }

    private fun post(text: String) { if (pageReady) deliverShare(text) else shareText = text }

    private fun recognize(bmp: Bitmap, done: (String?) -> Unit) {
        try {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { done(it.text) }
                .addOnFailureListener { done(null) }
        } catch (e: Exception) { done(null) }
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

        /** Reads the text in a screenshot (base64 JPEG) on the phone; the answer comes back through window.onOcr(id, text). */
        @JavascriptInterface
        fun ocr(id: String, b64: String) {
            Thread {
                val q = JSONObject.quote(id)
                try {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp == null) js("window.onOcr&&window.onOcr($q,null)")
                    else recognize(bmp) { t -> js("window.onOcr&&window.onOcr($q,${if (t == null) "null" else JSONObject.quote(t)})") }
                } catch (e: Exception) { js("window.onOcr&&window.onOcr($q,null)") }
            }.start()
        }

        /** True once the person has chosen a backup file (for example in Google Drive). */
        @JavascriptInterface
        fun backupReady(): Boolean = backupUri() != null

        /** Create a new backup file anywhere the person likes, e.g. Google Drive. */
        @JavascriptInterface
        fun backupChoose() {
            runOnUiThread {
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "PocketBudget-backup.json")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                try { startActivityForResult(i, 78) } catch (e: Exception) { js("window.onBackupChosen&&window.onBackupChosen(false)") }
            }
        }

        /** Pick an existing backup file (e.g. from another phone) and keep using it. */
        @JavascriptInterface
        fun backupPick() {
            runOnUiThread {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                try { startActivityForResult(i, 79) } catch (e: Exception) { js("window.onBackupData&&window.onBackupData(null)") }
            }
        }

        @JavascriptInterface
        fun backupWrite(json: String) {
            Thread {
                val u = backupUri()
                var ok = false
                if (u != null) {
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    ok = try { contentResolver.openOutputStream(u, "wt")?.use { it.write(bytes) } != null }
                    catch (e: Exception) { try { contentResolver.openOutputStream(u, "w")?.use { it.write(bytes) } != null } catch (e2: Exception) { false } }
                }
                js("window.onBackupSaved&&window.onBackupSaved($ok)")
            }.start()
        }

        /** Reads the backup file; the page decides whether it is newer than this phone's data. */
        @JavascriptInterface
        fun backupCheck() {
            Thread {
                val u = backupUri()
                val t = if (u == null) null else readBackup(u)
                js("window.onBackupCheck&&window.onBackupCheck(${if (t == null) "null" else JSONObject.quote(t)})")
            }.start()
        }

        @JavascriptInterface
        fun notify(msg: String) { Alerts.notify(this@MainActivity, msg) }

        @JavascriptInterface
        fun saveFile(name: String, b64: String): String {
            return try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                if (Build.VERSION.SDK_INT < 29) {   // older phones: save inside the app's own Download folder
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                    java.io.File(dir, name).writeBytes(bytes)
                    runOnUiThread { Toast.makeText(this@MainActivity, "Saved: $name (in the app's Download folder)", Toast.LENGTH_LONG).show() }
                    return "ok"
                }
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, when {
                        name.endsWith(".pdf", true) -> "application/pdf"
                        name.endsWith(".xlsx", true) -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        name.endsWith(".json", true) -> "application/json"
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
            if (Build.VERSION.SDK_INT < 29) return false
            val bm = getSystemService(BiometricManager::class.java) ?: return false
            val r = if (Build.VERSION.SDK_INT >= 30)
                bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.BIOMETRIC_STRONG)
            else @Suppress("DEPRECATION") bm.canAuthenticate()
            return r == BiometricManager.BIOMETRIC_SUCCESS
        }

        @JavascriptInterface
        fun biometric() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT < 28) { js("window.onBiometric&&window.onBiometric(false)"); return@runOnUiThread }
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
