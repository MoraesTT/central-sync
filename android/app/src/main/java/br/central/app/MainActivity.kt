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
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import org.json.JSONObject

/** A tela inteira é a página da Central, guardada dentro do app. O que é do celular (alarme, freio, agenda) chega nela pela [Ponte]. */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    /** Quanto a página deixa livre no alto e embaixo, em px de CSS. */
    @Volatile var margens = 0 to 0; private set
    private var camera: PermissionRequest? = null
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

    private val pedirCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { sim -> camera?.let { if (sim) it.grant(it.resources) else it.deny() }; camera = null }
    /** Arquivo que a Central do Claude gera para ligar o banco neste celular. */
    private var codigo = ""
    private val arquivoBanco = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) Gastos.importar(this, u, codigo) { ok, msg -> js("window.centralBanco&&window.centralBanco($ok,${JSONObject.quote(msg)})") }
        codigo = ""
    }
    fun ligarBanco(c: String) { codigo = c; try { arquivoBanco.launch(arrayOf("*/*")) } catch (e: Exception) { codigo = "" } }

    private val arquivoSom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) Thread {
            val r = try { val (id, nome) = Sons.importar(this, u); JSONObject().put("id", id).put("nome", nome) } catch (e: Exception) { Diario.anotar("música: ${e.javaClass.simpleName}"); JSONObject().put("erro", if (e.message == "grande") "Essa música é grande demais. O limite é 60 MB." else "O celular não consegue tocar esse arquivo.") }
            runOnUiThread { js("window.centralSom&&window.centralSom($r)") }
        }.start()
    }
    fun escolherSom() = try { arquivoSom.launch(arrayOf("audio/*")) } catch (e: Exception) { js("window.centralSom&&window.centralSom({\"erro\":\"Este celular não abriu a lista de músicas.\"})") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        web = Pagina.nova(this).apply {
            addJavascriptInterface(Ponte(this@MainActivity), "CentralNativo")
            webViewClient = Pagina.Cliente(this@MainActivity) { recreate() }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(r: PermissionRequest) = when {
                    !Pagina.soCamera(r) -> r.deny()
                    Pagina.podeCamera(this@MainActivity) -> r.grant(r.resources)
                    else -> { camera?.deny(); camera = r; pedirCamera.launch(Manifest.permission.CAMERA) }
                }
                override fun onShowFileChooser(v: WebView, f: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    escolha?.onReceiveValue(null); escolha = f
                    return try { arquivos.launch(p.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == FileChooserParams.MODE_OPEN_MULTIPLE)); true } catch (e: Exception) { escolha = null; false }
                }
                /** O texto de um erro pode citar dado pessoal: no log vai só o lugar. */
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) { android.util.Log.w("Central", "erro na página, linha ${m.lineNumber()}"); Diario.anotar("página: erro na linha ${m.lineNumber()}") }; return true }
            }
        }
        setContentView(FrameLayout(this).apply { setBackgroundColor(getColor(R.color.fundo)); addView(web, FrameLayout.LayoutParams(-1, -1)) })
        Pagina.margens(web) { t, k -> margens = t to k; js("window.centralMargens&&window.centralMargens($t,$k)") }
        Gastos.aoMudar = { runOnUiThread { js("window.centralBanco&&window.centralBanco()") } }
        onBackPressedDispatcher.addCallback(this) { web.evaluateJavascript("!!(window.centralVoltar&&window.centralVoltar())") { if (it != "true") moveTaskToBack(true) } }
        val restaurou = b != null && web.restoreState(b) != null
        if (!restaurou) web.loadUrl(Pagina.INICIO + aba(intent))
    }

    private fun aba(i: Intent) = i.getStringExtra("aba")?.takeIf { it.matches(Regex("[a-z]{2,20}")) }?.let { i.removeExtra("aba"); "#$it" }.orEmpty()

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        aba(i).takeIf { it.isNotEmpty() }?.let { web.evaluateJavascript("window.centralAba&&window.centralAba('${it.drop(1)}')", null) }
    }

    private fun js(s: String) = web.evaluateJavascript(s, null)
    private fun avisarPagina() = js("window.centralVolta&&window.centralVolta()")
    override fun onResume() { super.onResume(); FreioService.ajustar(this); Gastos.aoAbrir(this); Eventos.aoAbrir(applicationContext) { runOnUiThread { if (!isDestroyed) js("window.centralEventos&&window.centralEventos()") } }; web.onResume() }
    override fun onPause() { Sons.parar(); web.onPause(); super.onPause() }
    /** Também depois de baixar a cortina de avisos, onde dá para tocar em "Feito". */
    override fun onWindowFocusChanged(tem: Boolean) { super.onWindowFocusChanged(tem); if (tem) avisarPagina() }
    override fun onDestroy() { Gastos.aoMudar = null; web.destroy(); super.onDestroy() }

    /** Relógio e bateria escuros quando o alto da página é claro. */
    fun barra(claro: Boolean, baseClara: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = claro; isAppearanceLightNavigationBars = baseClara }
    fun telaLigada(sim: Boolean) = if (sim) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

}

class Pendencia(val id: String, val nome: String, val porque: String, val ok: Boolean, val confirmar: String? = null, val abrir: () -> Unit)

/** Quando o aparelho não deixa ler a chave, vale a palavra da pessoa. */
private fun doXiaomi(c: Context, id: String, nome: String, porque: String, op: Int, abrir: () -> Unit): Pendencia {
    val v = Xiaomi.ligada(c, op); val chave = "xiaomi:$op"
    return Pendencia(id, nome, porque, v ?: Dados.confirmado(chave), if (v == null) chave else null, abrir)
}

/** Direto na chave deste app; onde o aparelho não aceita, a lista de apps. */
private fun abrirUso(c: Context) = try { c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${c.packageName}"))) } catch (e: Exception) { abrir(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }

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
        if (Dados.config.itens.any { it.ativo && it.camera }) add(Pendencia("camera", "Câmera", "Ler o código que desliga o alarme.", Pagina.podeCamera(c)) { c.pedirPermissao(Manifest.permission.CAMERA) })
        if (Dados.config.freio.run { ligado || puxao > 0 }) {
            add(Pendencia("uso", "Acesso ao uso", "Saber que app está na tela. Sem isto nada é bloqueado.", Permissoes.uso(c)) { abrirUso(c) })
            if (Xiaomi.eh) add(doXiaomi(c, "janelas", "Janelas em segundo plano", "Sem isto o bloqueio não aparece. A chave se chama \"Abrir novas janelas enquanto executa em segundo plano\".", Xiaomi.JANELAS) { abrir(c, Xiaomi.permissoes(c)) })
            add(Pendencia("sobrepor", "Aparecer sobre outros apps", "Cobrir o app bloqueado.", Permissoes.sobrepor(c)) { abrir(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote)) })
            if (BuildConfig.TEM_BARREIRA && Dados.config.freio.barrarReels) add(Pendencia("reels", "Acessibilidade", "Reconhecer a tela do Reels. O app lê só Instagram e YouTube.", Barreira.ligada(c)) { abrir(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        }
    }
}
