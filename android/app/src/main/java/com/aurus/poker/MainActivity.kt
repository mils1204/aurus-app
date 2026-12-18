package com.aurus.poker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * AURUS Póker para Android.
 * - Lee la dirección del servidor de config.json en GitHub (si falla, usa la última guardada): al cambiar
 *   de dominio solo se edita ese archivo y nadie reinstala.
 * - Solo abre páginas del servidor AURUS; los demás enlaces van al navegador.
 * - Avisa "Hay versión nueva" cuando config.json trae una APK más nueva.
 * - "Continuar con Google" con el inicio de sesión del propio celular (Google no deja hacerlo dentro de un WebView).
 * - Protección: informa al servidor (en el User-Agent y en AurusApp.info()) si el celular tiene root, es un emulador,
 *   tiene la depuración USB encendida, servicios de accesibilidad (auto-clic) o si la APK fue modificada (firma distinta).
 *   No bloquea: el servidor decide.
 */
class MainActivity : Activity() {

    companion object {
        const val CONFIG_URL = "https://raw.githubusercontent.com/mils1204/aurus-app/main/config.json"
        const val DEFAULT_SERVER = "https://aurus-poker-production.up.railway.app/poker/"
        const val GOOGLE_WEB_CLIENT_ID = "931584927764-8qn2q9nbtb4ph8c3816573safqjto02m.apps.googleusercontent.com"
        /** SHA-256 del certificado de la llave AURUS (AURUS-APP-LLAVES/aurus-poker.jks). */
        const val SIGNATURE_SHA256 = "F53D7B5009B231834B4F767E94CA39E35665AA24ED5AB9C9022A13EBBDFD7C13"
        const val FILE_CHOOSER = 41
    }

    private lateinit var web: WebView
    private lateinit var cover: TextView
    private var allowHosts = mutableSetOf<String>()
    @Volatile private var pageAllowed = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var loadedOnce = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        web = WebView(this)
        web.setBackgroundColor(Color.BLACK)
        cover = TextView(this).apply {
            text = "AURUS Póker\n\nCargando…"
            setTextColor(Color.rgb(212, 175, 55)); textSize = 22f; gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        fullScreen()

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportMultipleWindows(false)
        s.userAgentString = s.userAgentString + " " + appTag()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.addJavascriptInterface(Bridge(), "AurusApp")
        web.webViewClient = Client()
        web.webChromeClient = Chrome()

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { goBack() }
        }

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        Thread { start() }.start()
    }

    /* ---------- config.json ---------- */
    private fun start() {
        val prefs = getSharedPreferences("aurus", MODE_PRIVATE)
        var cfg: JSONObject? = null
        try {
            val c = URL(CONFIG_URL + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            c.connectTimeout = 6000; c.readTimeout = 6000
            c.setRequestProperty("User-Agent", appTag())
            if (c.responseCode == 200) {
                val txt = c.inputStream.bufferedReader().readText()
                val j = JSONObject(txt)
                if (j.optString("server").startsWith("https://")) { cfg = j; prefs.edit().putString("config", txt).apply() }
            }
            c.disconnect()
        } catch (_: Exception) { }
        if (cfg == null) cfg = try { JSONObject(prefs.getString("config", "{}")!!) } catch (_: Exception) { JSONObject() }

        var server = cfg!!.optString("server")
        if (!server.startsWith("https://")) server = DEFAULT_SERVER
        val hosts = mutableSetOf(Uri.parse(server).host ?: "")
        cfg.optJSONArray("allow")?.let { a -> for (i in 0 until a.length()) hosts.add(a.optString(i)) }
        hosts.remove("")

        val apk = cfg.optJSONObject("apk")
        val newVer = apk?.optInt("version") ?: 0
        val newUrl = apk?.optString("url") ?: ""
        val note = apk?.optString("note") ?: ""

        runOnUiThread {
            allowHosts = hosts
            if (web.url == null) web.loadUrl(server)
            if (newVer > myVersion() && newUrl.startsWith("https://")) askUpdate(newUrl, note)
        }
    }

    private fun askUpdate(url: String, note: String) {
        AlertDialog.Builder(this)
            .setTitle("Hay versión nueva")
            .setMessage("Hay una versión nueva de AURUS Póker." + (if (note.isNotBlank()) "\n\n$note" else "") +
                "\n\nSe descargará la APK: ábrela al terminar para instalarla (no pierdes tu cuenta).")
            .setPositiveButton("Actualizar") { _, _ -> openOutside(url) }
            .setNegativeButton("Luego", null)
            .show()
    }

    private fun myVersion(): Int = try {
        val p = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    } catch (_: Exception) { 0 }

    /* ---------- navegación ---------- */
    private fun isAllowed(uri: Uri?): Boolean =
        uri != null && uri.scheme == "https" && allowHosts.contains(uri.host ?: "")

    private fun openOutside(url: String) {
        try {
            val i = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
            startActivity(i)
        } catch (_: Exception) { }
    }

    inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            if (isAllowed(req.url)) return false
            if (req.isForMainFrame || req.hasGesture()) openOutside(req.url.toString())
            return true
        }
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            pageAllowed = isAllowed(url?.let { Uri.parse(it) })
        }
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            pageAllowed = isAllowed(url?.let { Uri.parse(it) })
        }
        override fun onPageFinished(view: WebView, url: String?) {
            loadedOnce = true
            cover.visibility = View.GONE
        }
        override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
            if (!req.isForMainFrame) return
            cover.text = "AURUS Póker\n\nSin conexión\n\nToca para reintentar"
            cover.visibility = View.VISIBLE
            cover.setOnClickListener {
                cover.text = "AURUS Póker\n\nCargando…"; cover.setOnClickListener(null)
                if (web.url != null) web.reload() else Thread { start() }.start()
            }
        }
    }

    inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = cb
            return try { startActivityForResult(params.createIntent(), FILE_CHOOSER); true }
            catch (_: Exception) { fileCallback = null; false }
        }
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
            return
        }
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }

    /* ---------- puente con la página: window.AurusApp ---------- */
    inner class Bridge {
        @JavascriptInterface fun version(): Int = myVersion()
        @JavascriptInterface fun info(): String = if (pageAllowed) checks().toString() else "{}"
        /** La página lo llama al tocar "Continuar con Google"; responde con window.__aurusGoogle(token) o window.__aurusGoogleErr(texto). */
        @JavascriptInterface fun google() { if (pageAllowed) runOnUiThread { googleSignIn() } }
    }

    private fun googleSignIn() {
        val cm = CredentialManager.create(this)
        val req = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(GOOGLE_WEB_CLIENT_ID).build())
            .build()
        cm.getCredentialAsync(this, req, CancellationSignal(), mainExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val c = result.credential
                    if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        val token = try { GoogleIdTokenCredential.createFrom(c.data).idToken } catch (_: Exception) { "" }
                        if (token.isNotEmpty()) { js("window.__aurusGoogle && window.__aurusGoogle(" + JSONObject.quote(token) + ")"); return }
                    }
                    jsErr("No se pudo iniciar con Google")
                }
                override fun onError(e: GetCredentialException) {
                    if (e is GetCredentialCancellationException) jsErr("")
                    else jsErr("No se pudo iniciar con Google (" + (e.message ?: e.type) + ")")
                }
            })
    }

    private fun js(code: String) { if (pageAllowed) web.evaluateJavascript(code, null) }
    private fun jsErr(msg: String) = js("window.__aurusGoogleErr && window.__aurusGoogleErr(" + JSONObject.quote(msg) + ")")

    /* ---------- protección ---------- */
    private fun checks(): JSONObject = JSONObject().apply {
        put("app", "android"); put("ver", myVersion())
        put("dev", deviceId()); put("root", isRooted()); put("emu", isEmulator())
        put("adb", adbOn()); put("acc", accessibilityCount()); put("sig", signatureOk())
    }

    private fun appTag(): String {
        val b = { v: Boolean -> if (v) "1" else "0" }
        return "AurusApp/" + myVersion() + " (android; dev=" + deviceId() + "; root=" + b(isRooted()) + "; emu=" + b(isEmulator()) +
            "; adb=" + b(adbOn()) + "; acc=" + accessibilityCount() + "; sig=" + b(signatureOk()) + ")"
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }

    /** Id del aparato (Android ID, distinto por app y llave), resumido: no se puede volver atrás al original. */
    private fun deviceId(): String = try {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        sha256(("aurus:" + id).toByteArray()).substring(0, 16).lowercase()
    } catch (_: Exception) { "" }

    private fun isRooted(): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/data/local/su", "/data/local/bin/su",
            "/data/local/xbin/su", "/system/app/Superuser.apk", "/data/adb/magisk", "/system/bin/magisk")
        return paths.any { try { File(it).exists() } catch (_: Exception) { false } }
    }

    private fun isEmulator(): Boolean {
        val f = Build.FINGERPRINT ?: ""; val m = Build.MODEL ?: ""; val h = Build.HARDWARE ?: ""; val p = Build.PRODUCT ?: ""
        return f.startsWith("generic") || f.contains("emulator") || f.contains("vbox") || f.contains("test-keys") && m.contains("sdk") ||
            m.contains("google_sdk") || m.contains("Emulator") || m.contains("Android SDK built for") ||
            h == "goldfish" || h == "ranchu" || h.contains("vbox") || h.contains("nox") ||
            p.contains("sdk_gphone") || p == "sdk" || p.contains("vbox") || p.contains("nox") ||
            (Build.MANUFACTURER ?: "").contains("Genymotion") ||
            listOf("/system/bin/bstk", "/data/bluestacks.prop", "/system/bin/nox-prop", "/system/lib/libldutils.so").any { File(it).exists() }
    }

    private fun adbOn(): Boolean = try { Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 } catch (_: Exception) { false }

    private fun accessibilityCount(): Int = try {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        s.split(':').count { it.isNotBlank() }
    } catch (_: Exception) { 0 }

    private fun signatureOk(): Boolean = try {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
        }
        sigs != null && sigs.isNotEmpty() && sigs.all { sha256(it.toByteArray()) == SIGNATURE_SHA256 }
    } catch (_: Exception) { false }

    /* ---------- pantalla y ciclo de vida ---------- */
    private fun fullScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) fullScreen()
    }

    private fun goBack() {
        if (web.canGoBack()) { web.goBack(); return }
        AlertDialog.Builder(this).setMessage("¿Salir de AURUS Póker?")
            .setPositiveButton("Salir") { _, _ -> finish() }
            .setNegativeButton("Quedarme", null).show()
    }

    @Deprecated("Android < 13")
    override fun onBackPressed() { goBack() }

    override fun onResume() { super.onResume(); web.onResume() }
    override fun onPause() { CookieManager.getInstance().flush(); web.onPause(); super.onPause() }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
