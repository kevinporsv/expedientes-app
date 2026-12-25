package com.torogozstudio.expedientes

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import android.view.Gravity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.trusted.TrustedWebActivityIntentBuilder
import com.google.androidbrowserhelper.trusted.TwaLauncher
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Expedientes RGIS: abre la web de Apps Script en una pestaña de Chrome integrada (ahí funciona el inicio de sesión
 * con Google, que dentro de un WebView está bloqueado). La pantalla propia solo tiene accesos y las actualizaciones.
 */
class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("config", MODE_PRIVATE) }
    private val hilo = Executors.newSingleThreadExecutor()
    private var apkPendiente: File? = null
    private var urlActualizacion = ""
    private var lanzador: TwaLauncher? = null

    private lateinit var cajaEnlace: LinearLayout
    private lateinit var cajaMenu: LinearLayout
    private lateinit var cajaActualizar: LinearLayout
    private lateinit var campoEnlace: EditText
    private lateinit var txtErrorEnlace: TextView
    private lateinit var txtActualizar: TextView
    private lateinit var btnActualizar: Button

    /** true: la app abre la web directo (solo se ve el logo un instante) y se cierra detrás de ella. */
    private var directo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        revisarActualizacion()
        if (savedInstanceState != null) { cargarMenu(); return }
        entrar(intent)
    }

    /** Decide qué hacer al abrir: pide huella o PIN si hace falta y luego abre la web (o el menú). */
    private fun entrar(it: Intent?) {
        val desdeWeb = it?.data?.scheme == "expedientes"
        val ir = it?.getStringExtra("ir") ?: it?.data?.getQueryParameter("ir")?.takeIf { x -> x.isNotBlank() }
        val seguir = {
            directo = urlWeb().isNotEmpty() && ir != "menu" && (desdeWeb || !hayActualizacionGuardada())
            if (directo) abrirWeb(ir) else if (!::cajaMenu.isInitialized || !cajaMenu.isAttachedToWindow) cargarMenu() else mostrarEnlace(urlWeb().isEmpty())
        }
        // La página pidió desbloquear (volvió después de un rato): siempre se pide. Al abrir desde el ícono, solo si pasó el tiempo elegido.
        if (bloqueoActivo() && (desdeWeb || System.currentTimeMillis() - prefs.getLong("ultimo", 0) > graciaMin() * 60_000L)) {
            pedirDesbloqueo(onOk = seguir, onNo = { if (desdeWeb) finish() else mostrarBloqueada(seguir) })
        } else seguir()
    }

    /* ---------------- bloqueo con huella o PIN ---------------- */

    private val autenticadores = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    private fun puedeBloquear() = BiometricManager.from(this).canAuthenticate(autenticadores) == BiometricManager.BIOMETRIC_SUCCESS
    /** Activo por defecto si el teléfono tiene bloqueo de pantalla (huella, rostro, PIN, patrón o contraseña). */
    private fun bloqueoActivo() = prefs.getBoolean("bloqueo", true) && puedeBloquear()
    private fun graciaMin() = prefs.getInt("gracia", 1)

    private fun pedirDesbloqueo(titulo: String = "Desbloquear Expedientes", onOk: () -> Unit, onNo: () -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prefs.edit().putLong("ultimo", System.currentTimeMillis()).apply(); onOk()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onNo() }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(titulo)
            .setSubtitle("Use su huella, rostro o el PIN del teléfono")
            .setAllowedAuthenticators(autenticadores)
            .build()
        try { prompt.authenticate(info) } catch (e: Exception) { onOk() }
    }

    /** Pantalla de «bloqueada» cuando cancelan la huella: un botón para volver a intentar. */
    private fun mostrarBloqueada(seguir: () -> Unit) {
        setTheme(R.style.Theme_Expedientes)
        val d = resources.displayMetrics.density
        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.marino))
            setPadding((32 * d).toInt(), 0, (32 * d).toInt(), 0)
        }
        caja.addView(TextView(this).apply { text = "🔒"; textSize = 44f; gravity = Gravity.CENTER })
        caja.addView(TextView(this).apply {
            text = "Expedientes está bloqueado"; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.blanco)); setPadding(0, (12 * d).toInt(), 0, (24 * d).toInt())
        })
        caja.addView(Button(this).apply {
            text = "Desbloquear"; isAllCaps = false; textSize = 16f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.marino))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.boton_borde)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.blanco))
            minHeight = (52 * d).toInt()
            setOnClickListener { pedirDesbloqueo(onOk = seguir, onNo = {}) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (52 * d).toInt()))
        setContentView(caja)
    }

    private fun pintarBloqueo() {
        val sw = findViewById<SwitchCompat>(R.id.swBloqueo); val gr = findViewById<Button>(R.id.btnGracia); val tx = findViewById<TextView>(R.id.txtBloqueo)
        val posible = puedeBloquear()
        val activo = bloqueoActivo()
        sw.setOnCheckedChangeListener(null); sw.isChecked = activo; sw.isEnabled = posible
        gr.visibility = if (activo) View.VISIBLE else View.GONE
        gr.text = "Volver a pedir después de: " + when (graciaMin()) { 1 -> "1 minuto"; else -> "${graciaMin()} minutos" }
        tx.text = when {
            !posible -> "Para usarlo, configure un bloqueo de pantalla en el teléfono (huella, PIN, patrón o contraseña)."
            activo -> "Se pide al abrir la app y al volver a ella si estuvo cerrada o en segundo plano más tiempo del elegido."
            else -> "Sin bloqueo: cualquiera que tenga el teléfono desbloqueado puede abrir Expedientes."
        }
        sw.setOnCheckedChangeListener { _, on ->
            if (on) { prefs.edit().putBoolean("bloqueo", true).apply(); pintarBloqueo() }
            // Para quitarlo, primero se confirma que es el dueño del teléfono
            else pedirDesbloqueo("Quitar el bloqueo", onOk = { prefs.edit().putBoolean("bloqueo", false).apply(); pintarBloqueo() }, onNo = { pintarBloqueo() })
        }
        gr.setOnClickListener {
            val sig = when (graciaMin()) { 1 -> 5; 5 -> 15; else -> 1 }
            prefs.edit().putInt("gracia", sig).apply(); pintarBloqueo()
        }
    }

    private fun cargarMenu() {
        setTheme(R.style.Theme_Expedientes)
        setContentView(R.layout.activity_main)

        cajaEnlace = findViewById(R.id.cajaEnlace)
        cajaMenu = findViewById(R.id.cajaMenu)
        cajaActualizar = findViewById(R.id.cajaActualizar)
        campoEnlace = findViewById(R.id.campoEnlace)
        txtErrorEnlace = findViewById(R.id.txtErrorEnlace)
        txtActualizar = findViewById(R.id.txtActualizar)
        btnActualizar = findViewById(R.id.btnActualizar)

        findViewById<TextView>(R.id.txtVersion).text = "Versión ${BuildConfig.VERSION_NAME}"
        findViewById<Button>(R.id.btnAbrir).setOnClickListener { abrirWeb(null) }
        findViewById<Button>(R.id.btnHoy).setOnClickListener { abrirWeb("hoy") }
        findViewById<Button>(R.id.btnBuscar).setOnClickListener { abrirWeb("buscar") }
        findViewById<Button>(R.id.btnNuevo).setOnClickListener { abrirWeb("nuevo") }
        findViewById<Button>(R.id.btnVac).setOnClickListener { abrirWeb("vac") }
        findViewById<Button>(R.id.btnGuardar).setOnClickListener { guardarEnlace() }
        findViewById<Button>(R.id.btnPegar).setOnClickListener { pegar() }
        findViewById<TextView>(R.id.btnCambiarEnlace).setOnClickListener {
            campoEnlace.setText(prefs.getString("url", "") ?: "")
            mostrarEnlace(true)
        }
        btnActualizar.setOnClickListener { descargarActualizacion() }
        pintarBloqueo()

        mostrarEnlace(urlWeb().isEmpty())
        mostrarActualizacionGuardada()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.data?.scheme == "expedientes") { entrar(intent); return }
        val ir = intent.getStringExtra("ir")
        if (ir == "menu") { if (!::cajaMenu.isInitialized) cargarMenu(); return }
        if (ir != null && urlWeb().isNotEmpty()) abrirWeb(ir)
    }

    override fun onResume() {
        super.onResume()
        // Volvió de dar permiso para instalar apps: sigue con la actualización
        apkPendiente?.let { if (packageManager.canRequestPackageInstalls()) { apkPendiente = null; instalarApk(it) } }
    }

    override fun onDestroy() {
        super.onDestroy()
        lanzador?.destroy()
        hilo.shutdown()
    }

    /* ---------------- enlace de la web ---------------- */

    private fun urlWeb(): String {
        val guardada = prefs.getString("url", "")?.trim().orEmpty()
        return if (guardada.isNotEmpty()) guardada else BuildConfig.WEB_URL.trim()
    }

    private fun mostrarEnlace(si: Boolean) {
        cajaEnlace.visibility = if (si) View.VISIBLE else View.GONE
        cajaMenu.visibility = if (si) View.GONE else View.VISIBLE
        txtErrorEnlace.visibility = View.GONE
    }

    /** Deja solo .../exec (quita parámetros y espacios). Devuelve "" si no es un enlace de Apps Script válido. */
    private fun limpiarEnlace(texto: String): String {
        val t = texto.trim().substringBefore('?').substringBefore('#').trimEnd('/')
        val ok = Regex("^https://script\\.google\\.com/(a/macros/[^/]+|macros)/s/[A-Za-z0-9_-]{20,}/exec$")
        return if (ok.matches(t)) t else ""
    }

    private fun guardarEnlace() {
        val u = limpiarEnlace(campoEnlace.text.toString())
        if (u.isEmpty()) {
            txtErrorEnlace.text = "Ese enlace no sirve. Debe empezar con https://script.google.com y terminar en /exec (no /dev)."
            txtErrorEnlace.visibility = View.VISIBLE
            return
        }
        prefs.edit().putString("url", u).apply()
        mostrarEnlace(false)
        abrirWeb(null)
    }

    private fun pegar() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val txt = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (txt.isBlank()) Toast.makeText(this, "No hay nada copiado", Toast.LENGTH_SHORT).show()
        else campoEnlace.setText(txt.trim())
    }

    /* ---------------- abrir la web ---------------- */

    private fun abrirWeb(ir: String?) {
        val base = urlWeb()
        if (base.isEmpty()) { mostrarEnlace(true); return }
        // La web se muestra dentro de la página de la app (kevinporsv.github.io/expedientes), que va a pantalla
        // completa como Trusted Web Activity. Si el teléfono no lo permite, se abre igual en pestaña integrada.
        val b = Uri.parse(PAGINA).buildUpon().appendQueryParameter("w", base)
        if (!ir.isNullOrBlank()) b.appendQueryParameter("ir", ir)
        // Modo oscuro del teléfono: la web lo usa cuando su tema está en «Automático»
        val oscuro = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        b.appendQueryParameter("osc", if (oscuro) "1" else "0")
        // Bloqueo: la página tapa la web al volver después del tiempo elegido y pide desbloquear con la app
        if (bloqueoActivo()) { b.appendQueryParameter("lk", "1"); b.appendQueryParameter("lkm", graciaMin().toString()) }
        val uri = b.build()
        // Barra de estado y de navegación del mismo color que el fondo de la web (claro u oscuro)
        val colores = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(0xFFF3F5F6.toInt())
            .setNavigationBarColor(0xFFF3F5F6.toInt())
            .build()
        try {
            val oscuros = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(0xFF0F1A21.toInt())
                .setNavigationBarColor(0xFF0F1A21.toInt())
                .build()
            val pedido = TrustedWebActivityIntentBuilder(uri)
                .setDefaultColorSchemeParams(colores)
                .setColorSchemeParams(CustomTabsIntent.COLOR_SCHEME_DARK, oscuros)
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
            lanzador?.destroy()
            lanzador = TwaLauncher(this).also { it.launch(pedido, null as androidx.browser.customtabs.CustomTabsCallback?, null as com.google.androidbrowserhelper.trusted.splashscreens.SplashScreenStrategy?, Runnable { if (directo) finish() }) }
        } catch (e: Exception) {
            abrirPestana(uri, colores)
            if (directo) finish()
        }
    }

    /** Respaldo: pestaña integrada de Chrome (con barra) o el navegador. */
    private fun abrirPestana(uri: Uri, colores: CustomTabColorSchemeParams) {
        val pestana = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(colores)
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .build()
        try {
            val paquete = CustomTabsClient.getPackageName(this, null)
            if (paquete != null) {
                pestana.intent.setPackage(paquete)
                pestana.launchUrl(this, uri)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Instale Google Chrome para abrir Expedientes", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val PAGINA = "https://kevinporsv.github.io/expedientes/"
    }

    /* ---------------- actualizaciones ---------------- */

    /** Busca versión nueva en segundo plano y la guarda: se avisa en el menú (o al abrir la app la próxima vez). */
    private fun revisarActualizacion() {
        hilo.execute {
            try {
                val c = URL("https://raw.githubusercontent.com/${BuildConfig.REPO}/main/version.json").openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("Cache-Control", "no-cache")
                val txt = c.inputStream.bufferedReader().use { it.readText() }
                val j = JSONObject(txt)
                if (j.optInt("versionCode", 0) > BuildConfig.VERSION_CODE && j.optString("url", "").startsWith("https://")) {
                    prefs.edit().putString("nueva", txt).apply()
                    runOnUiThread { if (::cajaActualizar.isInitialized) mostrarActualizacionGuardada() }
                } else prefs.edit().remove("nueva").apply()
            } catch (e: Exception) { /* sin internet o sin versión publicada: no pasa nada */ }
        }
    }

    private fun actualizacionGuardada(): JSONObject? = try {
        prefs.getString("nueva", null)?.let { JSONObject(it) }
            ?.takeIf { it.optInt("versionCode", 0) > BuildConfig.VERSION_CODE && it.optString("url", "").startsWith("https://") }
    } catch (e: Exception) { null }

    private fun hayActualizacionGuardada() = actualizacionGuardada() != null

    private fun mostrarActualizacionGuardada() {
        val j = actualizacionGuardada() ?: return
        urlActualizacion = j.optString("url", "")
        val notas = j.optString("notas", "")
        txtActualizar.text = "Hay una versión nueva de la app (${j.optString("versionName", "")})." + if (notas.isNotBlank()) "\n$notas" else ""
        cajaActualizar.visibility = View.VISIBLE
    }

    private fun archivoActualizacion() = File(cacheDir, "actualizacion.apk")

    private fun descargarActualizacion() {
        if (urlActualizacion.isEmpty()) return
        btnActualizar.isEnabled = false
        btnActualizar.text = "Descargando…"
        val url = urlActualizacion
        hilo.execute {
            try {
                val tmp = File(cacheDir, "actualizacion.tmp")
                val c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = true
                c.connectTimeout = 15000; c.readTimeout = 60000
                c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                val f = archivoActualizacion()
                if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
                runOnUiThread { btnActualizar.text = "Instalando…"; instalarApk(f) }
            } catch (e: Exception) {
                runOnUiThread {
                    btnActualizar.isEnabled = true
                    btnActualizar.text = "Actualizar"
                    Toast.makeText(this, "No se pudo descargar: ${e.message ?: "sin conexión"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Instala con PackageInstaller. En Android 12+, después de la primera vez, se actualiza sin preguntar. */
    private fun instalarApk(f: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            apkPendiente = f
            Toast.makeText(this, "Permita instalar apps de esta fuente y vuelva atrás", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        try {
            val pi = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            pi.openSession(id).use { sesion ->
                f.inputStream().use { entrada ->
                    sesion.openWrite("expedientes.apk", 0, f.length()).use { salida ->
                        entrada.copyTo(salida)
                        sesion.fsync(salida)
                    }
                }
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                            else PendingIntent.FLAG_UPDATE_CURRENT
                val aviso = PendingIntent.getBroadcast(this, id, Intent(this, Instalacion::class.java), flags)
                sesion.commit(aviso.intentSender)
            }
        } catch (e: Exception) {
            // Si PackageInstaller falla, se usa el instalador de siempre
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
