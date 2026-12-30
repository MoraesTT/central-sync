package br.central.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/** Arquivos cifrados com uma chave que nunca sai do Android Keystore. Ficam fora do backup do Google. */
private class Cofre(c: Context) {
    private val pasta = File(c.noBackupFilesDir, "gastos").apply { mkdirs() }

    private fun chave(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("gastos", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("gastos", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun tem(nome: String) = File(pasta, nome).exists()

    fun ler(nome: String): String? {
        if (!tem(nome)) return null
        val b = AtomicFile(File(pasta, nome)).readFully()
        return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, chave(), GCMParameterSpec(128, b, 0, 12)); String(doFinal(b, 12, b.size - 12)) }
    }

    fun gravar(nome: String, s: String) {
        val cifra = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, chave()) }
        val dados = cifra.iv + cifra.doFinal(s.toByteArray())
        val f = AtomicFile(File(pasta, nome)); val o = f.startWrite()
        try { o.write(dados); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o); throw e }
    }

    fun apagar() { pasta.listFiles()?.forEach { it.delete() }; KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("gastos") }
}

data class Gasto(val dia: String, val nome: String, val valor: String)
data class ResumoGastos(val mes: String, val livre: String, val estourou: Boolean, val gasto: String, val limite: String, val parte: Float, val porDia: String, val dadosDe: Instant?, val ultimas: List<Gasto>)

/** Open Finance: baixa a busca cifrada do GitHub, decifra no aparelho e calcula com o mesmo código da Central. */
object Gastos {
    private const val TAREFA = 71
    private const val PEM = "chave"; private const val CORE = "core"; private const val DOCS = "docs"; private const val RESUMO = "resumo"
    private val trava = Any()

    var ligado by mutableStateOf(false); private set
    var ocupado by mutableStateOf(false); private set
    var resumo by mutableStateOf<ResumoGastos?>(null); private set
    var erro by mutableStateOf<String?>(null); private set
    @Volatile private var ultimaVez = 0L

    fun iniciar(c: Context) {
        ligado = Cofre(c).tem(DOCS)
        if (!ligado) return
        agendar(c)
        thread { synchronized(trava) { try { Cofre(c).ler(RESUMO)?.let { mostrar(JSONObject(it)) } } catch (e: Exception) { falhou(e) } } }
    }

    private fun agendar(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(TAREFA) != null) return
        js.schedule(JobInfo.Builder(TAREFA, ComponentName(c, GastosJob::class.java)).setPeriodic(4 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }

    /** Volta uma mensagem para a tela. O arquivo só é apagado depois de guardado no cofre. */
    fun importar(c: Context, uri: Uri, codigo: String, fim: (Boolean, String) -> Unit) {
        val app = c.applicationContext; ocupado = true
        thread {
            val r = synchronized(trava) {
                try {
                    val texto = app.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                    val p = Cifra.pacote(texto, codigo); val cofre = Cofre(app)
                    cofre.gravar(PEM, p.getString("pem")); cofre.gravar(CORE, p.getString("core")); cofre.gravar(DOCS, p.getJSONObject("docs").toString())
                    val apagou = try { DocumentsContract.deleteDocument(app.contentResolver, uri) } catch (e: Exception) { false }
                    true to if (apagou) "Pronto. O arquivo foi apagado do celular." else "Pronto. Agora apague o arquivo da pasta Downloads."
                } catch (e: AEADBadTagException) { false to "O código não confere com este arquivo."
                } catch (e: Exception) { Log.w("Central", "importar", e); false to "Este não é o arquivo que a Central gera para o celular." }
            }
            if (r.first) { ligado = true; agendar(app) }
            ocupado = false
            Handler(Looper.getMainLooper()).post { fim(r.first, r.second) }
            if (r.first) atualizar(app, true)
        }
    }

    /** Avisa a página que chegou conta nova. */
    @Volatile var aoMudar: (() -> Unit)? = null

    /** Só o que a página usa: contas, parcelas e compras. */
    fun docs(c: Context): JSONObject? = synchronized(trava) {
        val d = Cofre(c).ler(DOCS)?.let(::JSONObject) ?: return null
        JSONObject().apply { for (k in d.keys()) if (k == "contas" || k == "inbox" || k.startsWith("tx_")) put(k, d.get(k)) }
    }

    fun desligar(c: Context) = thread {
        synchronized(trava) { c.getSystemService(JobScheduler::class.java).cancel(TAREFA); Cofre(c).apagar(); ligado = false; resumo = null; erro = null }
    }

    /** Ao abrir o app: no máximo uma busca a cada meia hora. */
    fun aoAbrir(c: Context) { if (ligado && System.currentTimeMillis() - ultimaVez > 30 * 60_000) { val app = c.applicationContext; thread { atualizar(app) } } }

    /** Chamar fora da tela (bloqueia). [soCalcular] refaz a conta sem baixar nada. */
    fun atualizar(c: Context, forcar: Boolean = false): Boolean = synchronized(trava) {
        val cofre = Cofre(c)
        if (!cofre.tem(DOCS)) return false
        if (!forcar && System.currentTimeMillis() - ultimaVez < 60_000) return true
        ultimaVez = System.currentTimeMillis(); ocupado = true
        try {
            val docs = JSONObject(cofre.ler(DOCS)!!)
            // Sem internet, a conta ainda precisa virar o mês e envelhecer os dados.
            val baixado = try { baixar(BuildConfig.DADOS_URL) } catch (e: java.io.IOException) { erro = "Sem conexão com a busca. Tento de novo sozinho."; null }
            val nova = baixado?.takeIf { it.getString("at") > docs.optString("_at") }
            val ib = nova?.let { Cifra.busca(it, cofre.ler(PEM)!!) }
            val bancos = baixado?.optJSONArray("st") ?: docs.optJSONArray("_bancos") ?: JSONArray()
            val zona = ZoneId.of("America/Sao_Paulo")
            // De madrugada só atualiza; o aviso sai na primeira rodada depois das 7h.
            val avisar = LocalTime.now(zona).hour in 7..21
            val s = Motor.rodar(c, cofre.ler(CORE)!!, docs, ib, bancos, LocalDate.now(zona).toString(), Instant.now().toString(), avisar)
            val mudou = s.getJSONObject("mudou"); for (k in mudou.keys()) docs.put(k, mudou.get(k))
            nova?.let { docs.put("_at", it.getString("at")) }; docs.put("_bancos", bancos)
            cofre.gravar(DOCS, docs.toString()); cofre.gravar(RESUMO, s.getJSONObject("resumo").toString())
            mostrar(s.getJSONObject("resumo")); if (baixado != null) erro = null
            val av = s.getJSONArray("avisos"); for (k in 0 until av.length()) avisar(c, av.getJSONObject(k))
            Log.i("Central", "gastos ok nova=${nova != null} avisos=${av.length()}")
            aoMudar?.invoke()
            baixado != null
        } catch (e: Exception) { falhou(e); false } finally { ocupado = false }
    }

    /** Só o tipo do erro vai para o log: a mensagem pode citar dado bancário. */
    private fun falhou(e: Exception) {
        Log.w("Central", "gastos falhou ${e.javaClass.simpleName}")
        erro = if (e is java.security.GeneralSecurityException) "Não consegui abrir os dados. Ligue de novo em Ajustes." else "Não consegui calcular os gastos agora."
    }

    fun baixar(url: String): JSONObject {
        val h = URL(url).openConnection() as HttpURLConnection
        try {
            h.connectTimeout = 15_000; h.readTimeout = 30_000
            if (h.responseCode != 200) throw java.io.IOException("http ${h.responseCode}")
            return JSONObject(h.inputStream.bufferedReader().use { it.readText() })
        } finally { h.disconnect() }
    }

    private fun mostrar(o: JSONObject) {
        val u = o.getJSONArray("ultimas")
        resumo = ResumoGastos(
            o.getString("mes"), o.getString("livre"), o.getBoolean("estourou"), o.getString("gasto"), o.getString("limite"), o.getDouble("parte").toFloat(), o.optString("porDia"),
            o.optString("dadosDe").takeIf { it.length > 10 }?.let { Instant.parse(it) },
            (0 until u.length()).map { u.getJSONObject(it).run { Gasto(getString("d"), getString("nome"), getString("valor")) } },
        )
    }

    /** Com a tela bloqueada aparece só o título genérico, sem valores. */
    private fun avisar(c: Context, a: JSONObject) {
        fun base(t: String) = Notification.Builder(c, Agenda.AVISOS).setSmallIcon(R.drawable.ic_aviso).setContentTitle(t)
        val texto = a.getString("texto")
        c.getSystemService(NotificationManager::class.java).notify("gastos:" + a.getString("id"), 1, base(a.getString("titulo")).setContentText(texto).setStyle(Notification.BigTextStyle().bigText(texto))
            .setContentIntent(Agenda.abrirApp(c)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(base("Aviso de gasto").build()).build())
    }
}

/** Roda o cálculo num WebView sem tela, sem rede e sem acesso a arquivos. */
private object Motor {
    @SuppressLint("SetJavaScriptEnabled")
    fun rodar(c: Context, core: String, docs: JSONObject, ib: String?, bancos: JSONArray, hoje: String, agora: String, avisar: Boolean): JSONObject {
        val cola = c.assets.open("gastos.js").bufferedReader().use { it.readText() }
        fun q(s: String) = JSONObject.quote(s)
        val js = "(function(){try{const CORE=new Function(${q("$core\n;return CORE;")})();const D=JSON.parse(${q(docs.toString())});const IB=JSON.parse(${q(ib ?: "null")});const BANCOS=JSON.parse(${q(bancos.toString())});\n" +
            "$cola\nreturn rodar(${q(hoje)},${q(agora)},$avisar);}catch(e){return 'erro:'+(e&&e.name);}})()"
        val fim = CountDownLatch(1); var saida: String? = null; val tela = Handler(Looper.getMainLooper())
        var w: WebView? = null
        tela.post {
            try {
                w = WebView(c).apply {
                    settings.javaScriptEnabled = true; settings.blockNetworkLoads = true; settings.allowFileAccess = false; settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        private var foi = false
                        override fun onPageFinished(v: WebView, url: String?) { if (!foi) { foi = true; v.evaluateJavascript(js) { saida = it; fim.countDown() } } }
                    }
                    loadData("<html></html>", "text/html", "utf-8")
                }
            } catch (e: Exception) { fim.countDown() }
        }
        try {
            fim.await(60, TimeUnit.SECONDS)
            // evaluateJavascript devolve o texto como literal JSON.
            val s = saida?.let { JSONArray("[$it]").optString(0) }.orEmpty()
            check(s.startsWith("{")) { "cálculo $s" }
            return JSONObject(s)
        } finally { tela.post { w?.destroy() } }
    }
}

class GastosJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        thread { val ok = Gastos.atualizar(applicationContext, true); jobFinished(p, !ok && Gastos.ligado) }
        return true
    }
    override fun onStopJob(p: JobParameters) = true
}
