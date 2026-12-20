package com.aurus.poker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * AURUS Póker para Android.
 * - v4: portada propia (imagen + "Actualizando… %"), el juego va GUARDADO DENTRO de la app (assets/www) y al abrir baja
 *   solo los archivos que cambiaron en el servidor (/api/app-files); las páginas se sirven desde el celular con la misma
 *   dirección del servidor (las cuentas y el inicio de sesión siguen igual). Vibración y aviso "¡Te toca!" con la app cerrada.
 * - Lee la dirección del servidor de config.json en GitHub (si falla, usa la última guardada): al cambiar
 *   de dominio solo se edita ese archivo y nadie reinstala.
 * - Solo abre páginas del servidor AURUS; los demás enlaces van al navegador.
 * - Barra de actualización abajo (estilo TLBB): si config.json trae una APK más nueva la baja dentro de la app con su %
 *   y abre la instalación de Android (solo pide el toque de "Instalar").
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
        const val ACTION_INSTALL = "com.aurus.poker.INSTALL"
        /* Compartidos por todas las copias de la pantalla: si Android la recrea, la copia vieja deja de vigilar
           (antes seguía avisando "¡Te toca!" con la app abierta). */
        @Volatile private var foreground = false
        @Volatile private var watchGen = 0
        @Volatile private var lastTurn = ""   /* un solo aviso por turno, aunque haya dos vigilantes */
    }

    private lateinit var web: WebView
    private lateinit var cover: FrameLayout
    private lateinit var coverTxt: TextView
    private lateinit var coverBar: ProgressBar
    @Volatile private var local: Map<String, () -> java.io.InputStream> = emptyMap()
    @Volatile private var serverOrigin = ""
    private var shownAt = 0L
    @Volatile private var restored = false
    private var allowHosts = mutableSetOf<String>()
    @Volatile private var pageAllowed = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var loadedOnce = false
    private lateinit var upd: LinearLayout
    private lateinit var updTitle: TextView
    private lateinit var updPct: TextView
    private lateinit var updSub: TextView
    private lateinit var updBar: ProgressBar
    private lateinit var updBtn: Button
    @Volatile private var updRunning = false
    private var updUrl = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        web = WebView(this)
        web.setBackgroundColor(Color.BLACK)
        cover = buildCover()
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        root.addView(buildUpdateBar(), FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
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

        /* la página sigue viva con la app minimizada (si no, Android congela la mesa y no llega el "¡Te toca!") */
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        web.addJavascriptInterface(Bridge(), "AurusApp")
        web.webViewClient = Client()
        web.webChromeClient = Chrome()

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { goBack() }
        }

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 5)
        shownAt = System.currentTimeMillis()
        if (savedInstanceState != null) restored = web.restoreState(savedInstanceState) != null
        Thread { start() }.start()
    }

    /* ---------- config.json ---------- */
    private fun start() {
        val prefs = getSharedPreferences("aurus", MODE_PRIVATE)
        var cfg: JSONObject? = null
        if (BuildConfig.DEV_SERVER.isNotEmpty()) cfg = JSONObject().put("server", BuildConfig.DEV_SERVER)   /* prueba con el servidor de la PC */
        else try {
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
        if (!server.startsWith("https://") && BuildConfig.DEV_SERVER.isEmpty()) server = DEFAULT_SERVER
        val hosts = mutableSetOf(Uri.parse(server).host ?: "")
        cfg.optJSONArray("allow")?.let { a -> for (i in 0 until a.length()) hosts.add(a.optString(i)) }
        hosts.remove("")

        val apk = cfg.optJSONObject("apk")
        val newVer = apk?.optInt("version") ?: 0
        val newUrl = apk?.optString("url") ?: ""
        val note = apk?.optString("note") ?: ""

        val su = Uri.parse(server)
        serverOrigin = su.scheme + "://" + su.host + (if (su.port > 0) ":" + su.port else "")
        if (!restored) syncGame()   /* (web.url solo se puede leer en el hilo principal) */
        val wait = 900 - (System.currentTimeMillis() - shownAt)   /* la portada se ve al menos un momento */
        if (wait > 0) Thread.sleep(wait)

        runOnUiThread {
            allowHosts = hosts
            if (web.url == null) { coverTxt.text = "Entrando…"; coverBar.progress = 1000; web.loadUrl(server) }
            if (newVer > myVersion() && newUrl.startsWith("https://")) startUpdate(newUrl)
        }
    }

    /* ---------- portada: imagen + "Actualizando… %" sobre el paño + versión abajo ---------- */
    private fun buildCover(): FrameLayout {
        val gold = Color.rgb(243, 220, 146)
        val f = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isClickable = true }
        f.addView(ImageView(this).apply { setImageResource(R.drawable.portada); scaleType = ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(-1, -1))
        val w = resources.displayMetrics.widthPixels
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        coverTxt = TextView(this).apply {
            text = "Buscando novedades…"; setTextColor(gold); gravity = Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, w * 0.042f); letterSpacing = 0.04f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL)
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        }
        val bh = maxOf(dp(9), (w * 0.034f).toInt())
        val track = GradientDrawable().apply { setColor(Color.argb(160, 0, 0, 0)); cornerRadius = bh / 2f; setStroke(maxOf(2, bh / 10), Color.rgb(138, 109, 34)) }
        val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(169, 122, 28), Color.rgb(251, 231, 161))).apply { cornerRadius = bh / 2f }
        val layers = LayerDrawable(arrayOf(track, ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)))
        layers.setId(0, android.R.id.background); layers.setId(1, android.R.id.progress)
        coverBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progress = 0; progressDrawable = layers }
        col.addView(coverTxt, LinearLayout.LayoutParams(-2, -2))
        col.addView(coverBar, LinearLayout.LayoutParams((w * 0.74f).toInt(), bh).apply { topMargin = (w * 0.022f).toInt() })
        val h = resources.displayMetrics.heightPixels
        f.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (h * 0.825f).toInt() })
        val ver = TextView(this).apply {
            text = "v" + (try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" })
            setTextColor(Color.argb(180, 232, 198, 106)); setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, w * 0.026f); gravity = Gravity.CENTER
        }
        f.addView(ver, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = (h * 0.018f).toInt() })
        return f
    }

    private fun coverProgress(text: String, pct: Int) = runOnUiThread { coverTxt.text = text; coverBar.progress = pct * 10 }

    /* ---------- juego guardado en el celular: baja solo lo que cambió ---------- */
    private fun readAll(c: HttpURLConnection): ByteArray = c.inputStream.use { it.readBytes() }
    private fun hash20(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }.substring(0, 20)

    private fun syncGame() {
        val dir = File(filesDir, "www")
        val idxFile = File(dir, "index.json")
        val bundled = mutableMapOf<String, String>()
        try {
            val j = JSONObject(assets.open("www/files.json").bufferedReader().readText()).getJSONObject("files")
            for (k in j.keys()) bundled[k] = j.getJSONArray(k).getString(0)
        } catch (_: Exception) { }
        val have = mutableMapOf<String, String>()   /* bajados antes: ruta → huella */
        try { val j = JSONObject(idxFile.readText()); for (k in j.keys()) have[k] = j.getString(k) } catch (_: Exception) { }

        val remote = try {
            val c = URL("$serverOrigin/api/app-files").openConnection() as HttpURLConnection
            c.connectTimeout = 6000; c.readTimeout = 8000; c.setRequestProperty("User-Agent", appTag())
            val ok = c.responseCode == 200
            val txt = if (ok) String(readAll(c)) else ""
            c.disconnect()
            if (ok) JSONObject(txt).getJSONObject("files") else null
        } catch (_: Exception) { null }
        if (remote == null) { local = emptyMap(); return }   /* servidor viejo o sin red: todo por internet, como antes */

        val need = mutableListOf<Pair<String, String>>(); var total = 0L
        for (k in remote.keys()) {
            val a = remote.getJSONArray(k); val hsh = a.getString(0)
            if (have[k] != hsh && bundled[k] != hsh) { need.add(k to hsh); total += a.optLong(1) }
        }
        if (need.isNotEmpty()) {
            coverProgress("Actualizando… 0%", 0)
            val done = AtomicLong(0); val pool = Executors.newFixedThreadPool(4)
            for ((k, hsh) in need) pool.execute {
                try {
                    val c = URL(serverOrigin + k.split('/').joinToString("/") { Uri.encode(it) }).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", appTag())
                    if (c.responseCode == 200) {
                        val b = readAll(c)
                        if (hash20(b) == hsh) {
                            val out = File(dir, k.trimStart('/')); out.parentFile?.mkdirs()
                            val tmp = File(out.path + ".tmp"); tmp.writeBytes(b); tmp.renameTo(out)
                            synchronized(have) { have[k] = hsh }
                        }
                        val d = done.addAndGet(b.size.toLong())
                        val pct = if (total > 0) minOf(100, (d * 100 / total).toInt()) else 100
                        coverProgress("Actualizando… $pct%", pct)
                    }
                    c.disconnect()
                } catch (_: Exception) { }
            }
            pool.shutdown(); pool.awaitTermination(3, TimeUnit.MINUTES)
        }
        /* lo bajado que ya no existe en el servidor se borra */
        for (k in have.keys.toList()) if (!remote.has(k)) { have.remove(k); File(dir, k.trimStart('/')).delete() }
        try { dir.mkdirs(); idxFile.writeText(JSONObject(have as Map<*, *>).toString()) } catch (_: Exception) { }

        val m = mutableMapOf<String, () -> java.io.InputStream>()
        for (k in remote.keys()) {
            val hsh = remote.getJSONArray(k).getString(0)
            if (have[k] == hsh) { val f = File(dir, k.trimStart('/')); m[k] = { f.inputStream() } }
            else if (bundled[k] == hsh) { val a = "www$k"; m[k] = { assets.open(a) } }
        }
        local = m
        coverProgress("Actualizando… 100%", 100)
    }

    private val MIMES = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css", "json" to "application/json",
        "webp" to "image/webp", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "svg" to "image/svg+xml", "mp3" to "audio/mpeg", "m4a" to "audio/mp4")

    private fun localResponse(req: WebResourceRequest): WebResourceResponse? {
        if (req.method != "GET" || local.isEmpty()) return null
        val u = req.url
        if (u.scheme + "://" + u.host + (if (u.port > 0) ":" + u.port else "") != serverOrigin) return null
        var p = u.path ?: return null
        if (p.endsWith("/")) p += "index.html"
        if (p == "/poker") p = "/poker/index.html"
        val open = local[p] ?: return null
        return try {
            val ext = p.substringAfterLast('.', "").lowercase()
            val mime = MIMES[ext] ?: "application/octet-stream"
            val text = mime.startsWith("text/") || ext == "json" || ext == "svg"
            WebResourceResponse(mime, if (text) "utf-8" else null, 200, "OK", mapOf("Cache-Control" to "no-cache"), open())
        } catch (_: Exception) { null }
    }

    /* ---------- vibración y aviso "¡Te toca!" ---------- */
    private val NATIVE_JS = "(function(){if(window.__aurusNat)return;window.__aurusNat=1;try{Object.defineProperty(navigator,'vibrate',{configurable:true,value:function(p){try{AurusApp.vibrate(JSON.stringify(p))}catch(e){}return true}})}catch(e){}})()"

    private fun doVibrate(pattern: String) {
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
            val t = pattern.trim()
            if (t.startsWith("[")) {
                val a = org.json.JSONArray(t); val arr = LongArray(a.length() + 1) { if (it == 0) 0L else a.optLong(it - 1) }
                if (arr.size > 1) v.vibrate(VibrationEffect.createWaveform(arr, -1))
            } else {
                val ms = t.toLongOrNull() ?: 0L
                if (ms > 0) v.vibrate(VibrationEffect.createOneShot(minOf(ms, 2000L), VibrationEffect.DEFAULT_AMPLITUDE))
                else v.cancel()
            }
        } catch (_: Exception) { }
    }

    /* minimizada en una mesa: pregunta al servidor cada 3 s si te toca (/api/my-turn) y avisa una vez por turno */
    private fun turnWatch() {
        val gen = ++watchGen
        val origin = serverOrigin
        Thread {
            val until = System.currentTimeMillis() + 30 * 60 * 1000L
            while (gen == watchGen && !foreground && System.currentTimeMillis() < until) {
                try {
                    val c = URL("$origin/api/my-turn").openConnection() as HttpURLConnection
                    c.connectTimeout = 5000; c.readTimeout = 5000
                    c.setRequestProperty("User-Agent", appTag())
                    CookieManager.getInstance().getCookie(origin)?.let { c.setRequestProperty("Cookie", it) }
                    if (c.responseCode == 200) {
                        val turn = JSONObject(String(readAll(c))).optJSONObject("turn")
                        val key = turn?.let { it.optString("table") + "/" + it.optInt("hand") + "/" + it.optInt("street") } ?: ""
                        if (key.isNotEmpty() && key != lastTurn && gen == watchGen && !foreground) {
                            trace("turno $key")
                            doVibrate("[150,100,150]")
                            notifyUser("¡Te toca!", "Es tu turno" + (turn!!.optString("table").let { if (it.isNotEmpty()) " en $it" else "" }) + " · AURUS Póker")
                        }
                        lastTurn = key
                    }
                    c.disconnect()
                } catch (_: Exception) { }
                Thread.sleep(3000)
            }
        }.start()
    }

    private fun trace(t: String) { if (BuildConfig.DEV_SERVER.isNotEmpty()) try { File(filesDir, "trace.txt").appendText(System.currentTimeMillis().toString() + " " + t + "\n") } catch (_: Exception) { } }

    private fun notifyUser(title: String, body: String) {
        trace("notify $title")
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("turno", "Tu turno en la mesa", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true); vibrationPattern = longArrayOf(0, 120, 80, 120)
            })
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val n = Notification.Builder(this, "turno").setSmallIcon(R.drawable.ic_notif).setContentTitle(title).setContentText(body)
                .setAutoCancel(true).setContentIntent(open).setCategory(Notification.CATEGORY_MESSAGE).build()
            nm.notify(1, n)
        } catch (e: Exception) { trace("notify error $e") }
    }

    /* ---------- barra de actualización (estilo TLBB): baja la APK dentro de la app con su % ---------- */
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUpdateBar(): View {
        val gold = Color.rgb(212, 175, 55)
        upd = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(14), dp(11))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(29, 22, 8), Color.rgb(11, 9, 4))).apply {
                cornerRadii = floatArrayOf(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), 0f, 0f, 0f, 0f)
                setStroke(dp(1), gold)
            }
            visibility = View.GONE
            elevation = dp(8).toFloat()
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        updTitle = TextView(this).apply { text = "Actualizando AURUS…"; setTextColor(Color.rgb(255, 217, 112)); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        updPct = TextView(this).apply { setTextColor(Color.rgb(255, 217, 112)); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        updBtn = Button(this).apply {
            visibility = View.GONE; isAllCaps = false; textSize = 13f; setTextColor(Color.rgb(26, 18, 4))
            background = GradientDrawable().apply { setColor(gold); cornerRadius = dp(8).toFloat() }
            setPadding(dp(14), 0, dp(14), 0); minHeight = dp(34); minimumHeight = dp(34)
        }
        row.addView(updTitle, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(updPct)
        row.addView(updBtn, LinearLayout.LayoutParams(-2, dp(34)).apply { leftMargin = dp(8) })
        val track = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dp(6).toFloat(); setStroke(dp(1), Color.rgb(107, 85, 32)) }
        val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(138, 106, 22), Color.rgb(255, 217, 112), gold)).apply { cornerRadius = dp(6).toFloat() }
        val layers = LayerDrawable(arrayOf(track, ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)))
        layers.setId(0, android.R.id.background); layers.setId(1, android.R.id.progress)
        updBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressDrawable = layers }
        updSub = TextView(this).apply { setTextColor(Color.rgb(191, 174, 122)); textSize = 11.5f }
        upd.addView(row)
        upd.addView(updBar, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(6) })
        upd.addView(updSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        return upd
    }

    private fun showUpd(title: String, pct: Int?, sub: String, btn: String? = null, onBtn: (() -> Unit)? = null) = runOnUiThread {
        upd.visibility = View.VISIBLE
        updTitle.text = title
        updPct.text = if (pct == null || btn != null) "" else "$pct %"
        updBar.progress = ((pct ?: 100) * 10)
        updSub.text = sub
        if (btn != null) { updBtn.text = btn; updBtn.visibility = View.VISIBLE; updBtn.setOnClickListener { onBtn?.invoke() } }
        else updBtn.visibility = View.GONE
    }

    private fun mb(n: Long): String = if (n >= 1048576) String.format("%.1f MB", n / 1048576.0).replace('.', ',') else "${maxOf(1, n / 1024)} KB"

    private fun startUpdate(url: String) {
        if (updRunning) return
        updUrl = url; updRunning = true
        showUpd("Actualizando AURUS…", 0, "Bajando la versión nueva")
        Thread {
            var session: PackageInstaller.Session? = null
            try {
                val pi = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(packageName)
                val id = pi.createSession(params)
                session = pi.openSession(id)
                var u = URL(url); var c: HttpURLConnection
                var hops = 0
                while (true) {   /* GitHub redirige a otro dominio: seguir a mano */
                    c = u.openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false; c.connectTimeout = 10000; c.readTimeout = 20000
                    c.setRequestProperty("User-Agent", "AurusApp/" + myVersion())
                    val code = c.responseCode
                    if (code in 300..399 && hops++ < 5) { u = URL(u, c.getHeaderField("Location")); c.disconnect(); continue }
                    if (code != 200) throw Exception("HTTP $code")
                    break
                }
                val total = c.contentLengthLong
                val t0 = System.currentTimeMillis(); var got = 0L; var lastUi = 0L
                c.inputStream.use { inp ->
                    session.openWrite("aurus.apk", 0, if (total > 0) total else -1).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); got += n
                            val now = System.currentTimeMillis()
                            if (now - lastUi > 150) {
                                lastUi = now
                                val pct = if (total > 0) (got * 100 / total).toInt() else null
                                val speed = got * 1000 / maxOf(1, now - t0)
                                showUpd("Actualizando AURUS…", pct, mb(got) + (if (total > 0) " / " + mb(total) else "") + " · " + mb(speed) + "/s")
                            }
                        }
                        session.fsync(out)
                    }
                }
                c.disconnect()
                val s = session
                showUpd("Actualización lista", 100, "Toca Instalar (no pierdes tu cuenta)", "Instalar") { install(s) }
                runOnUiThread { install(s) }
            } catch (e: Exception) {
                try { session?.abandon() } catch (_: Exception) { }
                updRunning = false
                showUpd("Sin conexión", null, "No se pudo bajar la actualización", "Reintentar") { startUpdate(updUrl) }
            }
        }.start()
    }

    private fun install(s: PackageInstaller.Session) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            showUpd("Falta un permiso", 100, "Activa \"Permitir de esta fuente\" y vuelve", "Permitir") {
                try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (_: Exception) { }
            }
            pendingSession = s
            return
        }
        try {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getActivity(this, 7, Intent(this, MainActivity::class.java).setAction(ACTION_INSTALL), flags)
            s.commit(pi.intentSender)
            showUpd("Instalando…", 100, "Confirma en la ventana de Android")
        } catch (_: Exception) {
            showUpd("Actualización lista", 100, "Toca Instalar", "Reintentar") { updRunning = false; startUpdate(updUrl) }
        }
    }
    private var pendingSession: PackageInstaller.Session? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != ACTION_INSTALL) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) try { startActivity(confirm) } catch (_: Exception) { }
            }
            PackageInstaller.STATUS_SUCCESS -> showUpd("AURUS actualizado", 100, "¡Listo!")
            else -> { updRunning = false; showUpd("No se instaló", null, "Puedes intentarlo otra vez", "Reintentar") { startUpdate(updUrl) } }
        }
    }

    private fun myVersion(): Int = try {
        val p = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    } catch (_: Exception) { 0 }

    /* ---------- navegación ---------- */
    private fun isAllowed(uri: Uri?): Boolean =
        uri != null && (uri.scheme == "https" || BuildConfig.DEV_SERVER.isNotEmpty() && uri.scheme == "http") && allowHosts.contains(uri.host ?: "")

    private fun openOutside(url: String) {
        try {
            val i = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
            startActivity(i)
        } catch (_: Exception) { }
    }

    inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? = localResponse(req)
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
            if (pageAllowed) view.evaluateJavascript(NATIVE_JS, null)
            if (cover.visibility == View.VISIBLE) cover.animate().alpha(0f).setDuration(250).withEndAction { cover.visibility = View.GONE; cover.alpha = 1f }.start()
        }
        override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
            if (!req.isForMainFrame) return
            cover.animate().cancel(); cover.alpha = 1f
            coverTxt.text = "Sin conexión · toca para reintentar"; coverBar.progress = 0
            cover.visibility = View.VISIBLE
            cover.setOnClickListener {
                coverTxt.text = "Conectando…"; cover.setOnClickListener(null)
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
        /** navigator.vibrate de la página llega aquí; si la app está en segundo plano, además avisa "¡Te toca!". */
        @JavascriptInterface fun vibrate(p: String) {
            trace("vibrate $p fg=$foreground ok=$pageAllowed")
            if (!pageAllowed) return
            if (foreground) doVibrate(p)   /* minimizada: avisa turnWatch (Android congela la página) */
        }
        @JavascriptInterface fun notify(title: String, body: String) { if (pageAllowed) notifyUser(title.take(80), body.take(200)) }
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

    override fun onResume() {
        super.onResume(); web.onResume(); foreground = true; watchGen++
        try { stopService(Intent(this, MesaService::class.java)) } catch (_: Exception) { }
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(1) } catch (_: Exception) { }
        pendingSession?.let { if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) { pendingSession = null; install(it) } }
    }
    override fun onPause() {
        foreground = false; CookieManager.getInstance().flush()
        /* en una mesa (#club/…/mesa): aviso fijo para que Android no congele la app y llegue el "¡Te toca!" */
        if (pageAllowed && Regex("#club/[^/]+/[^/]+").containsMatchIn(web.url ?: "")) {
            try { startForegroundService(Intent(this, MesaService::class.java)) } catch (_: Exception) { }
            turnWatch()
        }
        web.onPause(); super.onPause()
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onDestroy() { try { stopService(Intent(this, MesaService::class.java)) } catch (_: Exception) { }; web.destroy(); super.onDestroy() }
}
