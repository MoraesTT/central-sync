package br.central.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** A tela inteira é a página da Central, guardada dentro do app. O que é do celular (alarme, freio, agenda) chega nela pela [Ponte]. */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var topo: View
    private lateinit var base: View
    private var escolha: ValueCallback<Array<Uri>>? = null

    private val arquivos = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        escolha?.onReceiveValue(if (r.resultCode == Activity.RESULT_OK) WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) ?: varios(r.data) else null); escolha = null
    }
    private fun varios(i: Intent?) = i?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } }

    /** Se a pessoa já negou duas vezes, o Android não pergunta mais: aí só pelos ajustes. */
    private val pedir = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.isNotEmpty() && r.values.any { !it }) abrir(this, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        avisarPagina()
    }
    fun pedirPermissao(vararg p: String) = pedir.launch(arrayOf(*p))

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        val fundo = getColor(R.color.fundo)
        topo = View(this).apply { setBackgroundColor(fundo) }
        base = View(this).apply { setBackgroundColor(fundo) }
        web = WebView(this).apply {
            setBackgroundColor(fundo); overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false
            settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; mediaPlaybackRequiresUserGesture = false; textZoom = 100; setSupportMultipleWindows(false) }
            addJavascriptInterface(Ponte(this@MainActivity), "CentralNativo")
            webViewClient = Cliente()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(v: WebView, f: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    escolha?.onReceiveValue(null); escolha = f
                    return try { arquivos.launch(p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)); true } catch (e: Exception) { escolha = null; false }
                }
                /** O texto de um erro pode citar dado pessoal: no log vai só o lugar. */
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) { android.util.Log.w("Central", "erro na página, linha ${m.lineNumber()}"); Diario.anotar("página: erro na linha ${m.lineNumber()}") }; return true }
            }
        }
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(fundo)
            addView(topo, LinearLayout.LayoutParams(-1, 0)); addView(web, LinearLayout.LayoutParams(-1, 0, 1f)); addView(base, LinearLayout.LayoutParams(-1, 0))
        }
        setContentView(caixa)
        ViewCompat.setOnApplyWindowInsetsListener(caixa) { v, i ->
            val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(s.left, 0, s.right, 0)
            topo.layoutParams = topo.layoutParams.apply { height = s.top }; base.layoutParams = base.layoutParams.apply { height = s.bottom }
            WindowInsetsCompat.CONSUMED
        }
        onBackPressedDispatcher.addCallback(this) { web.evaluateJavascript("!!(window.centralVoltar&&window.centralVoltar())") { if (it != "true") moveTaskToBack(true) } }
        val restaurou = b != null && web.restoreState(b) != null
        if (!restaurou) web.loadUrl(INICIO + aba(intent))
    }

    private fun aba(i: Intent) = i.getStringExtra("aba")?.takeIf { it.matches(Regex("[a-z]{2,20}")) }?.let { i.removeExtra("aba"); "#$it" }.orEmpty()

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        aba(i).takeIf { it.isNotEmpty() }?.let { web.evaluateJavascript("window.centralAba&&window.centralAba('${it.drop(1)}')", null) }
    }

    private fun avisarPagina() = web.evaluateJavascript("window.centralVolta&&window.centralVolta()", null)
    override fun onResume() { super.onResume(); FreioService.ajustar(this); Gastos.aoAbrir(this); web.onResume() }
    override fun onPause() { web.onPause(); super.onPause() }
    /** Também depois de baixar a cortina de avisos, onde dá para tocar em "Feito". */
    override fun onWindowFocusChanged(tem: Boolean) { super.onWindowFocusChanged(tem); if (tem) avisarPagina() }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    /** As faixas atrás do relógio e dos botões do sistema acompanham a página. */
    fun cores(cor: Int, baixo: Int) {
        topo.setBackgroundColor(cor); base.setBackgroundColor(baixo)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = Color.luminance(cor) > 0.35f
    }
    fun telaLigada(sim: Boolean) = if (sim) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    /** Só os arquivos do próprio app abrem aqui dentro. A internet fica de fora: a ponte dá acesso aos dados. */
    private inner class Cliente : WebViewClient() {
        private val tipos = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css", "woff2" to "font/woff2")

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
            val nada = { WebResourceResponse("text/plain", "utf-8", 404, "Nada", emptyMap(), "".byteInputStream()) }
            val u = r.url
            if (u.host != CASA || u.scheme != "https") return nada()
            val nome = u.path.orEmpty().trim('/').ifEmpty { "index.html" }
            val tipo = tipos[nome.substringAfterLast('.')] ?: return nada()
            return try { WebResourceResponse(tipo, "utf-8", assets.open("web/$nome")) } catch (e: java.io.IOException) { nada() }
        }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            if (r.url.host == CASA) return false
            if (r.hasGesture() && r.url.scheme == "https") abrir(this@MainActivity, Intent(Intent.ACTION_VIEW, r.url))
            return true
        }

        /** O Android pode derrubar o processo da página com a memória cheia: recomeça em vez de fechar o app. */
        override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { Diario.anotar("página: o sistema derrubou"); recreate(); return true }
    }

    companion object { const val CASA = "central.invalid"; private const val INICIO = "https://$CASA/" }
}

class Pendencia(val id: String, val nome: String, val porque: String, val ok: Boolean, val confirmar: String? = null, val abrir: () -> Unit)

/** Quando o aparelho não deixa ler a chave, vale a palavra da pessoa. */
private fun doXiaomi(c: Context, id: String, nome: String, porque: String, op: Int, abrir: () -> Unit): Pendencia {
    val v = Xiaomi.ligada(c, op); val chave = "xiaomi:$op"
    return Pendencia(id, nome, porque, v ?: Dados.confirmado(chave), if (v == null) chave else null, abrir)
}

fun abrir(c: Context, i: Intent) = try { c.startActivity(i) } catch (e: Exception) { Toast.makeText(c, "Não consegui abrir essa tela neste celular.", Toast.LENGTH_LONG).show() }

@SuppressLint("BatteryLife")
fun pendencias(c: MainActivity): List<Pendencia> {
    val nm = c.getSystemService(NotificationManager::class.java)
    val pacote = Uri.parse("package:${c.packageName}")
    return buildList {
        add(Pendencia("avisos", "Notificações", "Avisos e metas.", nm.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33) c.pedirPermissao(Manifest.permission.POST_NOTIFICATIONS) else abrir(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
        })
        add(Pendencia("agenda", "Agenda do celular", "Mostrar e marcar compromissos.", Calendario.pode(c)) { c.pedirPermissao(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR) })
        if (Build.VERSION.SDK_INT in 31..32) add(Pendencia("exato", "Alarmes exatos", "Tocar na hora certa.", Agenda.podeExato(c)) { abrir(c, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pacote)) })
        if (Build.VERSION.SDK_INT >= 34) add(Pendencia("cheia", "Alarme em tela cheia", "Aparecer com o celular bloqueado.", nm.canUseFullScreenIntent()) { abrir(c, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pacote)) })
        add(Pendencia("bateria", "Sem economia de bateria", "O sistema não derruba o app.", c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) { abrir(c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pacote)) })
        if (Xiaomi.eh) {
            add(doXiaomi(c, "bloqueada", "Mostrar na tela de bloqueio", "Para o alarme aparecer com o celular bloqueado.", Xiaomi.BLOQUEADA) { abrir(c, Xiaomi.permissoes(c)) })
            add(doXiaomi(c, "inicio", "Início automático", "Para o app voltar sozinho. O celular pode desligar isto a cada atualização.", Xiaomi.INICIO) { abrir(c, Xiaomi.inicio()) })
        }
        if (Dados.config.freio.ligado) {
            add(Pendencia("uso", "Acesso ao uso", "Saber quando o Instagram abre.", Permissoes.uso(c)) { abrir(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
            if (Xiaomi.eh) add(doXiaomi(c, "janelas", "Janelas em segundo plano", "Sem isto o bloqueio não aparece. A chave se chama \"Abrir novas janelas enquanto executa em segundo plano\".", Xiaomi.JANELAS) { abrir(c, Xiaomi.permissoes(c)) })
            add(Pendencia("sobrepor", "Aparecer sobre outros apps", "Cobrir o app bloqueado.", Permissoes.sobrepor(c)) { abrir(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote)) })
            if (BuildConfig.TEM_BARREIRA && Dados.config.freio.barrarReels) add(Pendencia("reels", "Acessibilidade", "Reconhecer a tela do Reels. O app lê só Instagram e YouTube.", Barreira.ligada(c)) { abrir(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        }
    }
}
