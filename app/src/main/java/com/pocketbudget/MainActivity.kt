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
        ScanJob.schedule(this)                                  // background catch-up of bank messages
        BackupJob.schedule(this)                                // automatic .json backup every 12 hours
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

    override fun onResume() {
        super.onResume(); live = this; refresh()
        Thread { try { if (AutoBackup.due(this)) AutoBackup.run(this) } catch (e: Exception) { } }.start()   // safety net if the phone skipped the 12-hour job
    }
    override fun onPause() { super.onPause(); js("typeof persist==='function'&&persist()"); if (live === this) live = null }
    override fun onStop() { super.onStop(); js("typeof persist==='function'&&persist()"); js("typeof clSync==='function'&&clSync('auto')"); js("typeof lock==='function'&&lock()") }
    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        ScanJob.schedule(this)
        if (!(checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED)) js("window.onSmsDenied&&window.onSmsDenied()")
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
                        if (Parser.looksFinancial(body)) out.put(JSONObject().put("body", body).put("date", date).put("addr", it.getString(2) ?: ""))
                    }
                }
            } catch (e: Exception) { }
            return out.toString()
        }

        /** Messages that arrived while the app was closed. They stay queued until the app confirms with ackSms. */
        @JavascriptInterface
        fun pendingSms(): String = SmsQueue.items(this@MainActivity)

        @JavascriptInterface
        fun ackSms(upTo: Double) { SmsQueue.ack(this@MainActivity, upTo.toLong()) }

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

        /** Ask for SMS permission again (Android may refuse silently for apps installed outside Play Store; the app then shows the steps). */
        @JavascriptInterface
        fun askSms() {
            runOnUiThread { requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS), 1) }
        }

        /** Opens this app's page in Android settings (menu there has "Allow restricted settings"; Permissions > SMS). */
        @JavascriptInterface
        fun openAppSettings() {
            runOnUiThread {
                try { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e: Exception) { }
            }
        }

        /** The latest bank-looking messages in the inbox (newest first), so the person can see exactly what the app sees. */
        @JavascriptInterface
        fun recentBank(n: Double): String {
            val out = JSONArray()
            if (!hasSms()) return out.toString()
            try {
                contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body", "date", "address"), null, null, "date DESC")?.use {
                    while (it.moveToNext() && out.length() < n.toInt()) {
                        val body = it.getString(0) ?: continue
                        if (Parser.looksFinancial(body)) out.put(JSONObject().put("body", body).put("date", it.getLong(1)).put("addr", it.getString(2) ?: ""))
                    }
                }
            } catch (e: Exception) { }
            return out.toString()
        }

        /** How many messages the app can see, and how many of them look like bank messages. */
        @JavascriptInterface
        fun smsStatus(): String {
            val o = JSONObject().put("granted", hasSms())
            var all = 0; var fin = 0
            if (hasSms()) {
                try {
                    contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body"), null, null, null)?.use {
                        while (it.moveToNext()) { all++; val b = it.getString(0) ?: continue; if (Parser.looksFinancial(b)) fin++ }
                    }
                } catch (e: Exception) { }
            }
            return o.put("inbox", all).put("bank", fin).toString()
        }

        /** Is Notification access switched on for this app (needed to read PhonePe / Google Pay / Paytm payments)? */
        @JavascriptInterface
        fun notifAccessOn(): Boolean = try {
            android.provider.Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun openNotifAccess() {
            runOnUiThread { try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } catch (e: Exception) { } }
        }

        /** Automatic backups kept on this phone (twice a day, last 14). */
        @JavascriptInterface
        fun autoBackupList(): String = AutoBackup.list(this@MainActivity)

        @JavascriptInterface
        fun autoBackupInfo(): String = AutoBackup.info(this@MainActivity)

        @JavascriptInterface
        fun autoBackupNow() {
            Thread { val ok = try { AutoBackup.run(this@MainActivity) } catch (e: Exception) { false }; js("window.onAutoBackup&&window.onAutoBackup($ok)") }.start()
        }

        @JavascriptInterface
        fun autoBackupRead(name: String) {
            Thread { val t = AutoBackup.read(this@MainActivity, name); js("window.onBackupData&&window.onBackupData(${if (t == null) "null" else JSONObject.quote(t)})") }.start()
        }

        /** A second copy of all app data in the app's own files (keeps every previous save as a backup too). */
        @JavascriptInterface
        fun saveState(json: String): Boolean = try {
            val f = java.io.File(filesDir, "pbstate.json")
            val bak = java.io.File(filesDir, "pbstate.bak")
            val tmp = java.io.File(filesDir, "pbstate.tmp")
            tmp.writeText(json)
            if (f.exists()) { bak.delete(); f.renameTo(bak) }
            tmp.renameTo(f)
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun loadState(): String {
            for (n in listOf("pbstate.json", "pbstate.bak")) {
                try {
                    val f = java.io.File(filesDir, n)
                    if (f.exists()) { val t = f.readText(); if (t.startsWith("{")) return t }
                } catch (e: Exception) { }
            }
            return ""
        }

        // ---------- cloud account: network calls, and a key that locks the data before it leaves the phone ----------
        @JavascriptInterface
        fun http(id: String, method: String, url: String, headersJson: String, body: String) {
            Thread {
                var status = 0
                var text = ""
                try {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.requestMethod = method
                    c.connectTimeout = 20000
                    c.readTimeout = 40000
                    val h = JSONObject(headersJson)
                    val names = h.keys()
                    while (names.hasNext()) { val k = names.next(); c.setRequestProperty(k, h.getString(k)) }
                    if (body.isNotEmpty() && method != "GET" && method != "DELETE") {
                        c.doOutput = true
                        c.outputStream.use { o -> o.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    status = c.responseCode
                    val st = if (status >= 400) c.errorStream else c.inputStream
                    text = st?.bufferedReader(Charsets.UTF_8)?.use { r -> r.readText() } ?: ""
                    c.disconnect()
                } catch (e: Exception) { status = 0; text = "" }
                js("window.onHttp&&window.onHttp(${JSONObject.quote(id)},$status,${JSONObject.quote(text)})")
            }.start()
        }

        private fun wrapKey(): javax.crypto.SecretKey {
            val ks = java.security.KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            val have = ks.getKey("pb_wrap", null) as? javax.crypto.SecretKey
            if (have != null) return have
            val kg = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    "pb_wrap",
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return kg.generateKey()
        }

        private fun storeKey(raw: ByteArray) {
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, wrapKey())
            val ct = c.doFinal(raw)
            getSharedPreferences("pbk", MODE_PRIVATE).edit().putString("k", Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)).apply()
        }

        private fun loadKey(): ByteArray? {
            return try {
                val s = getSharedPreferences("pbk", MODE_PRIVATE).getString("k", null) ?: return null
                val b = Base64.decode(s, Base64.NO_WRAP)
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.DECRYPT_MODE, wrapKey(), javax.crypto.spec.GCMParameterSpec(128, b.copyOfRange(0, 12)))
                c.doFinal(b, 12, b.size - 12)
            } catch (e: Exception) { null }
        }

        /** Makes the data key from the account password (the same password gives the same key on every phone). */
        @JavascriptInterface
        fun deriveKey(pw: String, uid: String): Boolean {
            return try {
                val spec = javax.crypto.spec.PBEKeySpec(pw.toCharArray(), ("pocketbudget:" + uid).toByteArray(Charsets.UTF_8), 120000, 256)
                storeKey(javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded)
                true
            } catch (e: Exception) { false }
        }

        @JavascriptInterface
        fun encrypt(text: String): String {
            return try {
                val raw = loadKey() ?: return ""
                val iv = ByteArray(12)
                java.security.SecureRandom().nextBytes(iv)
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(raw, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
                Base64.encodeToString(iv + c.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface
        fun decrypt(b64: String): String {
            return try {
                val raw = loadKey() ?: return ""
                val b = Base64.decode(b64, Base64.NO_WRAP)
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(raw, "AES"), javax.crypto.spec.GCMParameterSpec(128, b.copyOfRange(0, 12)))
                String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface
        fun clearKey() { getSharedPreferences("pbk", MODE_PRIVATE).edit().clear().apply() }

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
